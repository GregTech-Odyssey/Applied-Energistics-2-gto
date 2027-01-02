package appeng.me.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.function.ObjLongConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;

import appeng.api.config.IncludeExclude;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.hooks.ticking.TickHandler;
import appeng.me.storage.DelegatingMEInventory;
import appeng.me.storage.MEInventoryHandler;
import appeng.me.storage.NetworkStorage;
import appeng.util.prioritylist.IPartitionList;

class StorageServiceJournalTest {
    private static final AEKey[] KEYS = new AEKey[1024];

    private final long savedTick = TickHandler.INSTANCE.tickCounter;
    private final StorageService service = new StorageService();
    private final NetworkStorage network = (NetworkStorage) service.getInventory();
    private final Cell cell = new Cell();
    private final AEKey key = KEYS[0];

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (int i = 0; i < KEYS.length; i++) {
            KEYS[i] = mock(AEKey.class, withSettings().useConstructor());
        }
    }

    @AfterEach
    void restoreTick() {
        TickHandler.INSTANCE.tickCounter = savedTick;
    }

    private void mount(int size) {
        for (int i = 0; i < size; i++) {
            cell.contents.set(KEYS[i], 1);
        }
        network.mount(0, cell);
    }

    private KeyCounter refresh() {
        TickHandler.INSTANCE.tickCounter++;
        service.onServerEndTick(null);
        return service.getCachedInventory();
    }

    @Test
    void filteredMountsSharingAJournalCannotConsumeEachOthersChanges() {
        var filter = IPartitionList.builder();
        for (var material : KEYS) {
            filter.add(material);
            cell.contents.set(material, 1);
            cell.contents.set(mock(AEKey.class, withSettings().useConstructor()), 1);
        }
        var partition = filter.build();
        var excluded = new MEInventoryHandler(cell);
        excluded.setPartitionList(partition);
        excluded.setWhitelist(IncludeExclude.BLACKLIST);
        excluded.setExtractFiltering(true, true);
        var included = new MEInventoryHandler(cell);
        included.setPartitionList(partition);
        included.setExtractFiltering(true, true);
        network.mount(1, excluded);
        network.mount(0, included);

        assertEquals(2048, refresh().size());
        cell.set(key, 7);
        assertEquals(7, refresh().get(key));
        cell.contents.remove(key);
        cell.cache.markAsDirty(key);
        assertFalse(refresh().contains(key));
    }

    @Test
    void continuousWritesUseDeltasAfterColdReadAndFullInvalidation() {
        mount(1024);
        assertEquals(1024, refresh().size());
        int reads = cell.reads;
        for (int i = 2; i <= 5; i++) {
            cell.set(key, i);
            assertEquals(i, refresh().get(key));
        }
        assertEquals(reads, cell.reads);

        cell.cache.markAsDirty();
        cell.set(key, 6);
        assertEquals(6, refresh().get(key));
        assertTrue(cell.reads > reads);
        reads = cell.reads;
        cell.contents.remove(key);
        cell.cache.markAsDirty(key);
        assertFalse(refresh().contains(key));
        assertEquals(reads, cell.reads);
    }

    @Test
    void wrappersPreserveValidVersionsAndUseDeltasAfterInvalidation() {
        for (var material : KEYS) {
            cell.contents.set(material, 1);
        }
        var delegate = new DelegatingMEInventory(cell);
        var handler = new MEInventoryHandler(delegate);
        assertEquals(-1, handler.getChangeVersion());
        network.mount(0, handler);
        assertEquals(1024, refresh().size());
        for (int i = 0; i < 8; i++) {
            delegate.setDelegate(cell);
            assertTrue(delegate.getChangeVersion() >= 0);
            assertTrue(handler.getChangeVersion() >= 0);
        }
        for (int i = 0; i < 8; i++) {
            handler.setAllowExtraction(true);
            assertTrue(handler.getChangeVersion() >= 0);
        }
        cell.cache.invalidateCache();
        assertEquals(-1, handler.getChangeVersion());
        assertEquals(1024, refresh().size());
        int reads = cell.reads;
        cell.set(key, 7);
        assertEquals(7, refresh().get(key));
        assertEquals(reads, cell.reads);
    }

    @Test
    void watcherReceivesOnlyTheFinalAmountAcrossFallbackAndDelta() {
        mount(1024);
        var node = mock(IGridNode.class);
        var watcher = mock(IStorageWatcherNode.class);
        when(node.getService(IStorageWatcherNode.class)).thenReturn(watcher);
        doAnswer(call -> {
            call.getArgument(0, IStackWatcher.class).add(key);
            return null;
        }).when(watcher).updateWatcher(any());
        service.addNode(node, null);
        // Start both changes just after the service's ten-tick notification boundary.
        TickHandler.INSTANCE.tickCounter = 9 - service.hashCode() % 10;
        refresh();
        verify(watcher).onStackChange(key, 1);

        cell.cache.markAsDirty();
        cell.set(key, 8);
        refresh();
        cell.contents.remove(key);
        cell.cache.markAsDirty(key);
        for (int i = 0; i < 10; i++) {
            refresh();
        }
        verify(watcher, never()).onStackChange(key, 8);
        verify(watcher).onStackChange(key, 0);
        service.removeNode(node);
    }

    @Test
    void staleSameTickSnapshotDoesNotHideEarlierWrite() {
        mount(1024);
        cell.cache.getAvailableStacksCache();
        cell.set(key, 7);
        assertEquals(1, service.getCachedInventory().get(key));
        cell.set(KEYS[1], 2);
        assertEquals(7, refresh().get(key));
        int reads = cell.reads;
        cell.set(key, 8);
        assertEquals(8, refresh().get(key));
        assertEquals(reads, cell.reads);
    }

    @Test
    void replacingSnapshotDuringReadCannotLoseAChange() {
        mount(1024);
        cell.afterCopy = () -> {
            cell.set(key, 9);
            cell.cache.updateCache();
        };
        refresh();
        cell.set(KEYS[1], 2);
        assertEquals(9, refresh().get(key));
    }

    @Test
    void invalidatingTheConfirmationReadDoesNotDiscardTheChange() {
        mount(1024);
        cell.afterCopy = () -> cell.afterCopy = () -> cell.set(key, 9);
        assertEquals(1, refresh().get(key));
        assertEquals(2, cell.reads);
        assertEquals(0, cell.drains);
        cell.set(KEYS[1], 3);
        assertEquals(9, refresh().get(key));
    }

    @Test
    void unversionedMountKeepsOneFullReadPerRefresh() {
        mount(1024);
        cell.cache.setTickUpdate(true);
        refresh();
        cell.set(key, 5);
        assertEquals(5, refresh().get(key));
        assertEquals(2, cell.reads);
        assertEquals(0, cell.drains);
    }

    @Test
    void anotherReaderForcesResyncBeforeApplyingMoreDeltas() {
        mount(1024);
        refresh();
        cell.set(key, 12);
        cell.drainChanges(new Object(), MEStorage.IGNORE_CHANGES);
        cell.set(KEYS[1], 3);
        assertEquals(12, refresh().get(key));
        int reads = cell.reads;
        cell.set(key, 13);
        assertEquals(13, refresh().get(key));
        assertEquals(reads, cell.reads);
    }

    @Test
    void overflowRebuildsOnceAndResumesDeltas() {
        mount(1024);
        refresh();
        for (int i = 0; i < 129; i++) {
            cell.set(KEYS[i], i + 2);
        }
        var result = refresh();
        for (int i = 0; i < 129; i++) {
            assertEquals(i + 2, result.get(KEYS[i]));
        }
        int reads = cell.reads;
        cell.set(key, 11);
        assertEquals(11, refresh().get(key));
        assertEquals(reads, cell.reads);
    }

    @Test
    void unmountDuringReadDoesNotAcquireJournal() {
        mount(1024);
        cell.afterCopy = () -> network.unmount(cell);
        refresh();
        assertEquals(0, cell.drains);
        assertTrue(refresh().isEmpty());
    }

    @Test
    void smallMountsDoNotArmTheJournal() {
        mount(1023);
        refresh();
        cell.set(key, 2);
        assertEquals(2, refresh().get(key));
        assertEquals(2, cell.reads);
        assertEquals(0, cell.drains);
    }

    private static final class Cell implements MEStorage {
        final KeyCounter contents = new KeyCounter();
        final AvailableStacksCache cache = new AvailableStacksCache(out -> out.addAll(contents));
        Runnable afterCopy;
        int reads;
        int drains;

        Cell() {
            cache.setTickUpdate(false);
        }

        void set(AEKey what, long amount) {
            contents.set(what, amount);
            cache.markAsDirty(what);
        }

        @Override
        public long getChangeVersion() {
            return cache.getVersion();
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            reads++;
            out.addAll(cache.getAvailableStacksCache());
            if (afterCopy != null) {
                var action = afterCopy;
                afterCopy = null;
                action.run();
            }
        }

        @Override
        public boolean drainChanges(Object reader, ObjLongConsumer<AEKey> changed) {
            drains++;
            return cache.drainChanges(reader, k -> changed.accept(k, contents.get(k)));
        }

        @Override
        public boolean supportsKeyType(AEKeyType<?> type) {
            return true;
        }

        @Override
        public int operationTime() {
            return 1;
        }

        @Override
        public Component getDescription() {
            return Component.empty();
        }
    }
}

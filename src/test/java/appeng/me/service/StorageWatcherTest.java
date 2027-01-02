package appeng.me.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.material.Fluid;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.hooks.IUnique;
import appeng.hooks.ticking.TickHandler;

class StorageWatcherTest {
    private final long originalTick = TickHandler.INSTANCE.tickCounter;
    private final AEItemKey a;
    private final AEFluidKey b;
    private final KeyCounter content = new KeyCounter();
    private final StorageService storage = new StorageService();

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    StorageWatcherTest() {
        var item = mock(Item.class, withSettings().extraInterfaces(IUnique.class));
        var fluid = mock(Fluid.class, withSettings().extraInterfaces(IUnique.class));
        when(((IUnique) item).ae2$getUid()).thenReturn(1);
        when(((IUnique) fluid).ae2$getUid()).thenReturn(2);
        a = new AEItemKey(item, null);
        b = new AEFluidKey(fluid, null);
        var mount = mock(MEStorage.class);
        when(mount.getChangeVersion()).thenReturn(-1L);
        doAnswer(call -> {
            call.<KeyCounter>getArgument(0).addAll(content);
            return null;
        }).when(mount).getAvailableStacks(any(KeyCounter.class));
        storage.addGlobalStorageProvider(mounts -> mounts.mount(mount, 0));
    }

    @AfterEach
    void restoreClock() {
        TickHandler.INSTANCE.tickCounter = originalTick;
    }

    private void publish() {
        for (int i = 0; i < 10; i++) {
            TickHandler.INSTANCE.tickCounter++;
            storage.onServerEndTick(null);
        }
    }

    private IStackWatcher attach(IGridNode node, IStorageWatcherNode host) {
        when(node.getService(IStorageWatcherNode.class)).thenReturn(host);
        storage.addNode(node, null);
        var captor = ArgumentCaptor.forClass(IStackWatcher.class);
        verify(host).updateWatcher(captor.capture());
        return captor.getValue();
    }

    @Test
    void onlyOptedInWatchAllReceivesOneChangePerSnapshot() {
        var snapshot = mock(IStorageWatcherNode.class);
        when(snapshot.enableStorageBatching()).thenReturn(true);
        var node = mock(IGridNode.class);
        var watcher = attach(node, snapshot);
        watcher.setWatchAll(true);
        watcher.setWatchAll(true);
        var ordinary = mock(IStorageWatcherNode.class);
        var all = attach(mock(IGridNode.class), ordinary);
        all.setWatchAll(true);
        var exact = mock(IStorageWatcherNode.class);
        attach(mock(IGridNode.class), exact).add(b);

        content.set(a, 1);
        content.set(b, 2);
        publish();
        publish();
        verify(snapshot).onStackChange(any(), anyLong());
        verify(ordinary).onStackChange(a, 1);
        verify(ordinary).onStackChange(b, 2);
        verify(exact).onStackChange(b, 2);
        verify(exact, never()).onStackChange(eq(a), anyLong());

        content.remove(a);
        content.set(b, 3);
        publish();
        verify(snapshot, times(2)).onStackChange(any(), anyLong());
        verify(ordinary).onStackChange(a, 0);
        verify(ordinary).onStackChange(b, 3);
        verify(exact).onStackChange(b, 3);

        content.remove(b);
        content.set(a, 4);
        storage.invalidateCache();
        publish();
        verify(snapshot, times(3)).onStackChange(any(), anyLong());
        verify(ordinary).onStackChange(b, 0);
        verify(ordinary).onStackChange(a, 4);

        all.reset();
        storage.removeNode(node);
        watcher.setWatchAll(true);
        watcher.add(b);
        content.set(a, 5);
        content.set(b, 6);
        publish();
        verify(snapshot, times(3)).onStackChange(any(), anyLong());
        verify(ordinary, times(6)).onStackChange(any(), anyLong());
        verify(exact).onStackChange(b, 6);
    }

    @Test
    void fuzzyAmountMatchesExistingIteratorAcrossVariantChanges() {
        var other = new AEFluidKey(b.fluid, null);
        var ungrouped = mock(AEKey.class, withSettings().useConstructor());
        content.set(ungrouped, 23);
        assertEquals(23, content.getFuzzyAmountUntilAbove(ungrouped, FuzzyMode.IGNORE_ALL, 0));
        content.set(b, 7);
        assertEquals(7, content.getFuzzyAmountUntilAbove(other, FuzzyMode.IGNORE_ALL, 7));
        content.set(other, 7);
        assertEquals(7, content.getFuzzyAmountUntilAbove(b, FuzzyMode.IGNORE_ALL, 6));
        assertEquals(14, content.getFuzzyAmountUntilAbove(b, FuzzyMode.IGNORE_ALL, 7));
        content.remove(b);
        content.set(other, 42);
        assertEquals(42, content.getFuzzyAmountUntilAbove(b, FuzzyMode.IGNORE_ALL, 7));
        content.remove(other);
        assertEquals(0, content.getFuzzyAmountUntilAbove(b, FuzzyMode.IGNORE_ALL, 7));
    }

    @Test
    void recursiveMountReadCannotCacheAnIncompleteSum() {
        var recursive = mock(MEStorage.class);
        doAnswer(call -> {
            storage.getCachedAmountUntilAbove(100);
            call.<KeyCounter>getArgument(0).set(a, 42);
            return null;
        }).when(recursive).getAvailableStacks(any(KeyCounter.class));
        storage.addGlobalStorageProvider(mounts -> mounts.mount(recursive, 0));
        storage.getCachedInventory();
        assertEquals(42, storage.getCachedAmountUntilAbove(100));
    }

    @Test
    void recursiveMountsSeeTheInventoryAtTheirOwnRead() {
        var reads = new ArrayList<Long>();
        for (int i = 0; i < 2; i++) {
            var recursive = mock(MEStorage.class);
            doAnswer(call -> {
                reads.add(storage.getCachedAmountUntilAbove(500));
                call.<KeyCounter>getArgument(0).set(a, 100);
                return null;
            }).when(recursive).getAvailableStacks(any(KeyCounter.class));
            storage.addGlobalStorageProvider(mounts -> mounts.mount(recursive, 1));
        }

        assertEquals(200, storage.getCachedAmountUntilAbove(500));
        assertEquals(List.of(0L, 100L), reads);
    }

    @Test
    void distinctPublicationsInOneTickAreDeliveredSeparately() {
        var snapshot = mock(IStorageWatcherNode.class);
        when(snapshot.enableStorageBatching()).thenReturn(true);
        attach(mock(IGridNode.class), snapshot).setWatchAll(true);
        var amounts = new ArrayList<Long>();
        doAnswer(call -> {
            amounts.add(storage.getCachedAmountUntilAbove(1050));
            return null;
        }).when(snapshot).onStackChange(any(), anyLong());

        content.set(a, 1100);
        for (int i = 0; i < 10 && amounts.isEmpty(); i++) {
            TickHandler.INSTANCE.tickCounter++;
            storage.onServerEndTick(null);
        }
        content.set(a, 1000);
        storage.onServerEndTick(null);
        storage.onServerEndTick(null);
        assertEquals(List.of(1100L, 1000L), amounts);
    }

    @Test
    void refreshDuringFullPublicationReachesBatchedWatchers() {
        refreshDuringPublication(false);
    }

    @Test
    void refreshDuringIncrementalPublicationReachesBatchedWatchers() {
        refreshDuringPublication(true);
    }

    private void refreshDuringPublication(boolean incremental) {
        var snapshot = mock(IStorageWatcherNode.class);
        when(snapshot.enableStorageBatching()).thenReturn(true);
        var amounts = new ArrayList<Long>();
        doAnswer(call -> {
            amounts.add(storage.getCachedAmountUntilAbove(Long.MAX_VALUE));
            return null;
        }).when(snapshot).onStackChange(any(), anyLong());
        attach(mock(IGridNode.class), snapshot).setWatchAll(true);
        if (incremental) {
            publish();
        }

        var unseen = new ArrayList<AEKey>(List.of(a, b, new AEFluidKey(b.fluid, null)));
        for (var key : unseen) {
            content.set(key, 1);
        }
        var exact = mock(IStorageWatcherNode.class);
        var watcher = attach(mock(IGridNode.class), exact);
        unseen.forEach(watcher::add);
        doAnswer(call -> {
            unseen.remove(call.<AEKey>getArgument(0));
            if (unseen.size() == 1 && content.get(unseen.get(0)) == 1) {
                // The last key is published from the refreshed snapshot, so no later diff can report it again.
                content.set(unseen.get(0), 1000);
                storage.invalidateCache();
                storage.getCachedInventory();
            }
            return null;
        }).when(exact).onStackChange(any(), anyLong());
        publish();
        publish();
        assertEquals(1002, amounts.get(amounts.size() - 1));
    }

    @Test
    void partialSumKeepsStrictStopAndInvalidatesOnRefresh() {
        attach(mock(IGridNode.class), mock(IStorageWatcherNode.class)).setWatchAll(true);
        content.set(a, 7);
        content.set(b, 7);
        publish();
        assertEquals(7, storage.getCachedAmountUntilAbove(6));
        assertEquals(14, storage.getCachedAmountUntilAbove(7));
        assertEquals(14, storage.getCachedAmountUntilAbove(7));
        assertEquals(0, new StorageService().getCachedAmountUntilAbove(7));
        content.remove(a);
        publish();
        assertEquals(7, storage.getCachedAmountUntilAbove(7));
        content.clear();
        storage.invalidateCache();
        assertEquals(0, storage.getCachedAmountUntilAbove(7));
    }
}

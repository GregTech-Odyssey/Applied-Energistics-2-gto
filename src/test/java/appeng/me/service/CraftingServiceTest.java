package appeng.me.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingWatcherNode;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeySet;
import appeng.api.stacks.GenericStack;
import appeng.hooks.ticking.TickHandler;

class CraftingServiceTest {
    private final long initialTick = TickHandler.INSTANCE.tickCounter;
    private final CraftingService service = new CraftingService(null, mock(IStorageService.class), null);
    private final AEKey key = mock(AEKey.class, withSettings().useConstructor());
    private final AEKey other = mock(AEKey.class, withSettings().useConstructor());
    private final ICraftingWatcherNode watcher = mock(ICraftingWatcherNode.class);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void nextTick() {
        TickHandler.INSTANCE.tickCounter++;
    }

    @AfterEach
    void restoreTick() {
        TickHandler.INSTANCE.tickCounter = initialTick;
    }

    @Test
    void onlyFirstAndLastSourceChangeAvailability() {
        watch(watcher, key);
        var first = provider(key, key);
        var second = provider(key);
        var emitter = emitter(key);
        service.addNode(first, null);
        service.addNode(second, null);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);
        clearInvocations(watcher);

        nextTick();
        service.addNode(emitter, null);
        service.removeNode(first);
        service.onServerEndTick(null);
        nextTick();
        service.removeNode(second);
        service.onServerEndTick(null);
        nextTick();
        var anotherEmitter = emitter(key);
        service.addNode(anotherEmitter, null);
        service.removeNode(emitter);
        service.onServerEndTick(null);
        verifyNoInteractions(watcher);

        nextTick();
        service.removeNode(anotherEmitter);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);
    }

    @Test
    void coalescesRefreshesAndSourceChangesBetweenProcessedTicks() {
        watch(watcher, key, other);
        var emitting = emitter(key);
        service.addNode(emitting, null);
        service.onServerEndTick(null);
        clearInvocations(watcher);

        nextTick();
        var node = provider(key);
        service.addNode(node, null);
        service.removeNode(emitting);
        nextTick();
        service.refreshNodeCraftingProvider(node);
        assertEquals(TickHandler.INSTANCE.tickCounter, service.getCraftingProviders().getLastModifiedOnTick());
        service.onServerEndTick(null);
        verifyNoInteractions(watcher);

        nextTick();
        var replacement = pattern(other);
        when(node.getService(ICraftingProvider.class).getAvailablePatterns()).thenReturn(List.of(replacement));
        service.refreshNodeCraftingProvider(node);
        service.onServerEndTick(null);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);
        verify(watcher).onCraftableChange(other);
        verifyNoMoreInteractions(watcher);
    }

    @Test
    void changesProcessedWithoutWatchersAreNotReplayed() {
        var node = provider(key);
        service.addNode(node, null);
        service.onServerEndTick(null);
        var observer = watch(watcher, key);
        nextTick();
        service.refreshNodeCraftingProvider(node);
        service.onServerEndTick(null);
        service.removeNode(observer);
        nextTick();
        service.removeNode(node);
        service.onServerEndTick(null);
        verifyNoInteractions(watcher);
    }

    @Test
    void callbackChangesWaitForTheNextProviderUpdate() {
        watch(watcher, key, other);
        var node = provider(key);
        var added = provider(other);
        doAnswer(call -> {
            service.addNode(added, null);
            return null;
        }).when(watcher).onCraftableChange(key);

        service.addNode(node, null);
        service.onServerEndTick(null);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);
        verify(watcher, never()).onCraftableChange(other);
        nextTick();
        service.refreshNodeCraftingProvider(node);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(other);
        verifyNoMoreInteractions(watcher);
    }

    @Test
    void sameKeyRemovedByCallbackRemainsPendingAcrossIdleTicks() {
        watch(watcher, key);
        var node = provider(key);
        doAnswer(call -> {
            service.removeNode(node);
            return null;
        }).doNothing().when(watcher).onCraftableChange(key);
        service.addNode(node, null);
        service.onServerEndTick(null);
        nextTick();
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);

        nextTick();
        service.addNode(provider(other), null);
        service.onServerEndTick(null);
        verify(watcher, times(2)).onCraftableChange(key);
        verifyNoMoreInteractions(watcher);
    }

    @Test
    void creationTickChangesStayWithTheirOwnNetworkUntilItsNextUpdate() {
        var second = new CraftingService(null, mock(IStorageService.class), null);
        var observer = watch(watcher, key);
        service.removeNode(observer);
        second.addNode(observer, null);
        second.addNode(provider(key), null);
        second.onServerEndTick(null);
        nextTick();
        service.addNode(provider(key), null);
        service.onServerEndTick(null);
        second.onServerEndTick(null);
        verify(watcher, never()).onCraftableChange(key);

        second.addNode(provider(other), null);
        second.onServerEndTick(null);
        verify(watcher).onCraftableChange(key);
    }

    @Test
    void retainsTheKeySpecificGateForWatchAll() {
        watch(watcher);
        var node = provider(other);
        service.addNode(node, null);
        service.onServerEndTick(null);
        verifyNoInteractions(watcher);
        var specific = mock(ICraftingWatcherNode.class);
        watch(specific, key);
        nextTick();
        service.removeNode(node);
        service.onServerEndTick(null);
        verify(watcher).onCraftableChange(other);
        verifyNoInteractions(specific);
    }

    private IGridNode watch(ICraftingWatcherNode host, AEKey... keys) {
        var node = mock(IGridNode.class);
        when(node.getService(ICraftingWatcherNode.class)).thenReturn(host);
        doAnswer(call -> {
            IStackWatcher stackWatcher = call.getArgument(0);
            if (keys.length == 0) {
                stackWatcher.setWatchAll(true);
            }
            for (var watched : keys) {
                stackWatcher.add(watched);
            }
            return null;
        }).when(host).updateWatcher(any());
        service.addNode(node, null);
        clearInvocations(host);
        return node;
    }

    private static IPatternDetails pattern(AEKey key) {
        var pattern = mock(IPatternDetails.class);
        when(pattern.getPrimaryOutput()).thenReturn(new GenericStack(key, 1));
        return pattern;
    }

    private static IGridNode provider(AEKey... keys) {
        var node = mock(IGridNode.class);
        var provider = mock(ICraftingProvider.class);
        when(node.getService(ICraftingProvider.class)).thenReturn(provider);
        var patterns = new IPatternDetails[keys.length];
        for (int i = 0; i < keys.length; i++) {
            patterns[i] = pattern(keys[i]);
        }
        when(provider.getAvailablePatterns()).thenReturn(List.of(patterns));
        return node;
    }

    private static IGridNode emitter(AEKey key) {
        var node = provider();
        var emitted = new AEKeySet<AEKey>();
        emitted.add(key);
        when(node.getService(ICraftingProvider.class).getEmitableItems()).thenReturn(emitted);
        return node;
    }
}

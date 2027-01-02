package com.almostreliable.merequester.requester;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.status.RequestStatus;
import com.google.common.collect.ImmutableSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;

import it.unimi.dsi.fastutil.objects.Object2LongMaps;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.crafting.*;
import appeng.api.networking.storage.IStorageService;
import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.networking.ticking.ITickManager;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.crafting.CraftingPlan;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.hooks.ticking.TickHandler;
import appeng.me.service.StorageService;
import appeng.me.service.helpers.NetworkCraftingProviders;
import appeng.util.SettingsFrom;

class RequesterTest {
    private final IGrid grid = mock(IGrid.class);
    private final ICraftingService crafting = mock(ICraftingService.class);
    private final NetworkCraftingProviders providers = mock(NetworkCraftingProviders.class);
    private final ITickManager ticks = mock(ITickManager.class);
    private final MEStorage inventory = mock(MEStorage.class);
    private final KeyCounter stock = new KeyCounter();
    private final RequesterService service = new RequesterService();
    private final AEKey key = mock(AEKey.class, withSettings().useConstructor());
    private final ICraftingLink link = mock(ICraftingLink.class);
    private final long savedTick = TickHandler.INSTANCE.tickCounter;
    private MockedStatic<Platform> platform;
    private int calculations;
    private CompletableFuture<ICraftingPlan> future;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setup() {
        // 避开样板时间戳的默认值 0，否则每次规划都像是在样板变更的同一 Tick 启动。
        TickHandler.INSTANCE.tickCounter = 1000;
        platform = mockStatic(Platform.class);
        platform.when(Platform::getRequestLimit).thenReturn(5);
        var storage = mock(IStorageService.class);
        when(grid.getStorageService()).thenReturn(storage);
        when(grid.getCraftingService()).thenReturn(crafting);
        when(grid.getTickManager()).thenReturn(ticks);
        when(storage.getCachedInventory()).thenReturn(stock);
        when(storage.getWatcherAmount(any())).thenCallRealMethod();
        when(storage.getInventory()).thenReturn(inventory);
        when(crafting.getCraftingProviders()).thenReturn(providers);
        when(key.getAmountPerUnit()).thenReturn(1);
        when(crafting.isCraftable(key)).thenReturn(true);
        when(crafting.beginCraftingCalculation(any(), any(), any(), anyLong(), eq(CalculationStrategy.CRAFT_LESS)))
                .thenAnswer(call -> {
                    calculations++;
                    return future = new CompletableFuture<>();
                });
        when(crafting.submitJob(any(), any(), isNull(), eq(false), any()))
                .thenReturn(CraftingSubmitResult.successful(link));
    }

    @AfterEach
    void restore() {
        platform.close();
        TickHandler.INSTANCE.tickCounter = savedTick;
    }

    private final class Host extends RequesterBlockEntity {
        final IGridNode node = mock(IGridNode.class);

        Host() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
            setLevel(mock(Level.class));
            when(node.getOwner()).thenReturn(this);
            when(getMainNode().getNode()).thenReturn(node);
            when(getMainNode().isReady()).thenReturn(true);
            when(getMainNode().isActive()).thenReturn(true);
            when(getMainNode().hasGridBooted()).thenReturn(true);
            when(getMainNode().getGrid()).thenReturn(grid);
            when(node.getGrid()).thenReturn(grid);
            when(getMainNode().ifPresent(org.mockito.ArgumentMatchers.<BiConsumer<IGrid, IGridNode>>any()))
                    .thenCallRealMethod();
            getStorageManager().updateWatcher(mock(IStackWatcher.class));
            service.addNode(node, null);
            getRequests().setStack(0, new GenericStack(key, 1));
        }

        @Override
        protected IManagedGridNode createMainNode() {
            return mock(IManagedGridNode.class, RETURNS_SELF);
        }

        @Override
        public void saveChanges() {
        }

        @Override
        public void setChanged() {
        }

        @Override
        public void markForUpdate() {
        }

        TickRateModulation tick() {
            return tickingRequest(node, 100);
        }
    }

    private void finish(long amount, AEKey missing) {
        var ingredients = new KeyCounter();
        if (missing != null)
            ingredients.set(missing, 1);
        assertTrue(future.complete(new CraftingPlan(new GenericStack(key, amount), 1, missing != null, false,
                KeyCounter.EMPTY, KeyCounter.EMPTY, ingredients, Object2LongMaps.emptyMap())));
    }

    @Test
    void sleepAndThresholdWake() {
        stock.set(key, 2);
        var host = new Host();
        assertSame(TickRateModulation.SLEEP, host.tick());
        clearInvocations(ticks);
        stock.set(key, 1);
        host.getStorageManager().onStackChange(key, 1);
        verifyNoInteractions(ticks);
        stock.remove(key);
        host.getStorageManager().onStackChange(key, 0);
        verify(ticks).alertDevice(host.node);
        host.tick();
        assertEquals(1, calculations);
    }

    @Test
    void absentPatternRetriesCheaplyAndEmitterCanSupplyIt() {
        when(crafting.isCraftable(key)).thenReturn(false);
        var host = new Host();
        host.tick();
        long revision = host.getRequests().revision();
        for (int i = 0; i < 5; i++)
            host.tick();
        assertEquals(0, calculations);
        assertEquals(revision, host.getRequests().revision());
        assertEquals(RequestStatus.MISSING, host.getRequests().get(0).getClientStatus());
        when(crafting.canEmitFor(key)).thenReturn(true);
        host.tick();
        assertEquals(1, calculations);
    }

    @Test
    void missingMaterialRecoveryAndAlternativePathFallback() {
        var host = new Host();
        var ingredient = mock(AEKey.class, withSettings().useConstructor());
        host.tick();
        finish(1, ingredient);
        host.tick();
        host.tick();
        assertEquals(1, calculations);
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());
        stock.set(ingredient, 1);
        host.tick();
        assertEquals(2, calculations);
        stock.remove(ingredient);
        finish(1, ingredient);
        host.tick();
        when(providers.getLastModifiedOnTick()).thenReturn(3L);
        host.tick();
        assertEquals(3, calculations);
        finish(1, ingredient);
        host.tick();
        TickHandler.INSTANCE.tickCounter += 600;
        host.tick();
        assertEquals(4, calculations);
    }

    @Test
    void partialIngredientStockOnlyRetriesOnGrowthOrTimeout() {
        var host = new Host();
        var ingredient = mock(AEKey.class, withSettings().useConstructor());
        stock.set(ingredient, 3);
        var used = new KeyCounter();
        used.set(ingredient, 3);
        var missing = new KeyCounter();
        missing.set(ingredient, 13);
        var plan = new CraftingPlan(new GenericStack(key, 1), 1, true, false,
                used, KeyCounter.EMPTY, missing, Object2LongMaps.emptyMap());
        host.tick();
        assertTrue(future.complete(plan));
        host.tick();
        host.tick();
        assertEquals(1, calculations);
        stock.set(ingredient, 2);
        TickHandler.INSTANCE.tickCounter += 599;
        host.tick();
        assertEquals(1, calculations);
        stock.set(ingredient, 4);
        host.tick();
        assertEquals(2, calculations);
        stock.set(ingredient, 3);
        assertTrue(future.complete(plan));
        host.tick();
        TickHandler.INSTANCE.tickCounter += 600;
        host.tick();
        assertEquals(3, calculations);
    }

    @Test
    void stockBeforeWatcherNotificationSparesBudgetAndCanBeConsumedAgain() {
        var host = new Host();
        stock.set(key, 1);
        assertNotSame(TickRateModulation.SLEEP, host.tick());
        assertEquals(0, calculations);
        for (int i = 0; i < 32; i++)
            assertTrue(host.tryStart(0));

        // A net zero change between watcher updates sends no notification.
        service.onServerStartTick();
        stock.remove(key);
        host.tick();
        assertEquals(1, calculations);
    }

    @Test
    void collidingSlotsReserveThroughExportAndReleaseAfterNetZeroChange() {
        var host = new Host();
        var peer = new Host();
        host.tick();
        peer.tick();
        assertEquals(1, calculations);
        finish(1, null);
        host.tick();
        peer.tick();
        assertEquals(1, calculations);
        host.insertCraftedItems(link, key, 1, Actionable.MODULATE);
        when(link.isDone()).thenReturn(true);
        when(inventory.insert(eq(key), eq(1L), eq(Actionable.MODULATE), any())).thenReturn(1L);
        clearInvocations(ticks);
        host.jobStateChange(link);
        verify(ticks).alertDevice(host.node);
        host.tick();
        peer.tick();
        assertEquals(1, calculations);
        service.onServerStartTick();
        stock.set(key, 1);
        peer.tick();
        assertNotSame(TickRateModulation.SLEEP, host.tick());
        assertEquals(1, calculations);
        stock.remove(key);
        service.onServerStartTick();
        host.tick();
        assertEquals(2, calculations);
        peer.tick();
        assertEquals(2, calculations);
    }

    private StorageService mountStock() {
        var storage = new StorageService();
        when(grid.getStorageService()).thenReturn(storage);
        when(key.getType()).thenReturn(mock(AEKeyType.class));
        when(inventory.supportsKeyType(any())).thenReturn(true);
        when(inventory.getChangeVersion()).thenReturn(-1L);
        doAnswer(call -> {
            call.getArgument(0, KeyCounter.class).addAll(stock);
            return null;
        }).when(inventory).getAvailableStacks(any());
        storage.addGlobalStorageProvider(mounts -> mounts.mount(inventory));
        return storage;
    }

    @Test
    void transientStockAtRegistrationCannotLeaveRequesterAsleep() {
        var storage = mountStock();
        stock.set(key, 1);
        var host = new Host();
        when(host.node.getService(IStorageWatcherNode.class)).thenReturn(host.getStorageManager());
        storage.addNode(host.node, null);
        when(crafting.isCraftable(key)).thenReturn(false);
        var rate = host.tick();
        assertEquals(RequestStatus.IDLE, host.getRequests().get(0).getClientStatus());
        assertEquals(0, calculations);
        clearInvocations(ticks);
        stock.remove(key);
        for (int i = 0; i < 10; i++) {
            TickHandler.INSTANCE.tickCounter++;
            storage.onServerEndTick(null);
        }
        verifyNoInteractions(ticks);
        assertNotSame(TickRateModulation.SLEEP, rate);
        when(crafting.isCraftable(key)).thenReturn(true);
        host.tick();
        assertEquals(1, calculations);
    }

    @Test
    void requesterJoiningDuringPublicationUsesTheNewAmount() {
        joinDuringPublication(false);
    }

    @Test
    void requesterJoiningDuringFullPublicationUsesTheNewAmount() {
        joinDuringPublication(true);
    }

    private void joinDuringPublication(boolean full) {
        var storage = mountStock();
        // 发信器在库存回调中同步触发反相触发总线，把请求器所在子网并入当前网络。
        var emitter = mock(IStorageWatcherNode.class);
        var emitterNode = mock(IGridNode.class);
        when(emitterNode.getService(IStorageWatcherNode.class)).thenReturn(emitter);
        doAnswer(call -> {
            call.getArgument(0, IStackWatcher.class).setWatchAll(true);
            return null;
        }).when(emitter).updateWatcher(any());
        storage.addNode(emitterNode, null);
        stock.set(key, 2);
        publish(storage);
        var joined = new Host[1];
        doAnswer(call -> {
            var host = joined[0] = new Host();
            when(host.node.getService(IStorageWatcherNode.class)).thenReturn(host.getStorageManager());
            storage.addNode(host.node, null);
            return null;
        }).when(emitter).onStackChange(key, 0);
        stock.remove(key);
        if (full)
            storage.invalidateCache();
        publish(storage);
        assertNotSame(TickRateModulation.SLEEP, joined[0].tick());
        assertEquals(1, calculations);
    }

    private static void publish(StorageService storage) {
        for (int i = 0; i < 10; i++) {
            TickHandler.INSTANCE.tickCounter++;
            storage.onServerEndTick(null);
        }
    }

    @Test
    void firstExportBeforeLazyInventoryRefreshCountsOnlyOnce() {
        var storage = mountStock();
        when(inventory.insert(eq(key), eq(1L), eq(Actionable.MODULATE), any())).thenAnswer(call -> {
            stock.add(key, 1);
            return 1L;
        });
        var host = new Host();
        host.getRequests().get(0).updateAmount(2);
        host.getStorageManager().get(0).update(key, 1);
        storage.onServerEndTick(null);
        service.onServerStartTick();
        host.tick();
        assertEquals(1, stock.get(key));
        assertEquals(1, calculations);
        assertTrue(service.covered(key, 2));
        assertFalse(service.covered(key, 3));
    }

    @Test
    void channelLossReleasesLinksAndBufferedExportsWithoutUnlockingThem() {
        var host = new Host();
        var peer = new Host();
        host.tick();
        host.onMainNodeStateChanged(IGridNodeListener.State.CHANNEL);
        assertTrue(service.covered(key, 1));
        finish(1, null);
        host.tick();
        when(host.getMainNode().isActive()).thenReturn(false);
        host.onMainNodeStateChanged(IGridNodeListener.State.CHANNEL);
        assertTrue(host.isRequestLocked(0));
        assertFalse(service.covered(key, 1));
        peer.tick();
        assertEquals(2, calculations);
        service.removeNode(peer.node);

        host.insertCraftedItems(link, key, 1, Actionable.MODULATE);
        when(link.isDone()).thenReturn(true);
        assertFalse(service.covered(key, 1));
        when(host.getMainNode().isActive()).thenReturn(true);
        host.onMainNodeStateChanged(IGridNodeListener.State.CHANNEL);
        assertTrue(service.covered(key, 1));
        assertFalse(service.covered(key, 2));
        host.tick();
        assertEquals(RequestStatus.EXPORT, host.getRequests().get(0).getClientStatus());
        when(host.getMainNode().isActive()).thenReturn(false);
        host.onMainNodeStateChanged(IGridNodeListener.State.CHANNEL);
        assertTrue(host.isRequestLocked(0));
        assertFalse(service.covered(key, 1));
        when(host.getMainNode().isActive()).thenReturn(true);
        host.onMainNodeStateChanged(IGridNodeListener.State.CHANNEL);
        assertTrue(service.covered(key, 1));
    }

    private void repath(Host host, boolean activeAfterwards) {
        // PathingService 在同一次服务端 Tick 末尾先后发出启动中和启动完成两次通知。
        when(host.getMainNode().hasGridBooted()).thenReturn(false);
        when(host.getMainNode().isActive()).thenReturn(false);
        host.onMainNodeStateChanged(IGridNodeListener.State.GRID_BOOT);
        when(host.getMainNode().hasGridBooted()).thenReturn(true);
        when(host.getMainNode().isActive()).thenReturn(activeAfterwards);
        host.onMainNodeStateChanged(IGridNodeListener.State.GRID_BOOT);
    }

    @Test
    void repathKeepsCalculationsAndMissingHints() {
        var host = new Host();
        var ingredient = mock(AEKey.class, withSettings().useConstructor());
        host.tick();
        clearInvocations(ticks);
        repath(host, true);
        assertFalse(future.isCancelled());
        assertTrue(service.covered(key, 1));
        verifyNoInteractions(ticks);
        finish(1, ingredient);
        host.tick();
        long revision = host.getRequests().revision();
        repath(host, true);
        host.tick();
        assertEquals(1, calculations);
        assertEquals(RequestStatus.MISSING, host.getRequests().get(0).getClientStatus());
        assertEquals(revision, host.getRequests().revision());
    }

    @Test
    void repathWithoutChannelCancelsCalculationUntilChannelReturns() {
        var host = new Host();
        host.tick();
        repath(host, false);
        assertTrue(future.isCancelled());
        assertFalse(service.covered(key, 1));
        clearInvocations(ticks);
        repath(host, true);
        verify(ticks).alertDevice(host.node);
        host.tick();
        assertEquals(2, calculations);
    }

    @Test
    void deferredMissingRetryKeepsMissingStatus() {
        var host = new Host();
        var peer = new Host();
        var ingredient = mock(AEKey.class, withSettings().useConstructor());
        host.tick();
        finish(1, ingredient);
        host.tick();
        TickHandler.INSTANCE.tickCounter += 600;
        service.onServerStartTick();
        for (int i = 0; i < 32; i++)
            assertTrue(peer.tryStart(0));
        long revision = host.getRequests().revision();
        host.tick();
        assertEquals(1, calculations);
        assertEquals(RequestStatus.MISSING, host.getRequests().get(0).getClientStatus());
        TickHandler.INSTANCE.tickCounter++;
        service.onServerStartTick();
        host.tick();
        assertEquals(2, calculations);
        assertEquals(revision, host.getRequests().revision());
    }

    @Test
    void patternAddedLaterInStartTickRetriesMissingPlanWithoutTimeout() {
        var host = new Host();
        var ingredient = mock(AEKey.class, withSettings().useConstructor());
        when(providers.getLastModifiedOnTick()).thenReturn(TickHandler.INSTANCE.getCurrentTick());
        host.tick();
        // 规划启动后同一 Tick 内新增的样板不会改变时间戳。
        TickHandler.INSTANCE.tickCounter++;
        finish(1, ingredient);
        host.tick();
        host.tick();
        assertEquals(2, calculations);
        finish(1, ingredient);
        host.tick();
        host.tick();
        assertEquals(2, calculations);
    }

    @Test
    void changedSettingsClearOldMissingStatusDuringCalculation() {
        var host = new Host();
        when(crafting.isCraftable(key)).thenReturn(false);
        host.tick();
        var request = host.getRequests().get(0);
        assertEquals(RequestStatus.MISSING, request.getClientStatus());
        request.updateAmount(2);
        when(crafting.isCraftable(key)).thenReturn(true);
        host.tick();
        assertEquals(1, calculations);
        assertEquals(RequestStatus.IDLE, request.getClientStatus());
    }

    @Test
    void partialCraftAndCanceledLinkRetainOnlyBufferedItems() {
        var host = new Host();
        host.getRequests().get(0).updateAmount(10);
        host.getRequests().get(0).updateBatch(10);
        host.tick();
        finish(4, null);
        host.tick();
        assertTrue(service.covered(key, 4));
        assertFalse(service.covered(key, 5));
        host.insertCraftedItems(link, key, 2, Actionable.MODULATE);
        when(link.isCanceled()).thenReturn(true);
        // Even when the ME storage cannot accept any items, the canceled remainder must be released.
        host.tick();
        assertTrue(service.covered(key, 2));
        assertFalse(service.covered(key, 3));
        assertEquals(2, host.getStorageManager().get(0).getBufferAmount());
        when(inventory.insert(eq(key), anyLong(), eq(Actionable.MODULATE), any())).thenReturn(1L);
        host.tick();
        service.onServerStartTick();
        assertTrue(service.covered(key, 1));
        assertFalse(service.covered(key, 2));
        assertEquals(1, host.getStorageManager().get(0).getBufferAmount());
        host.tick();
        assertEquals(0, host.getStorageManager().get(0).getBufferAmount());
        assertEquals(2, calculations);
    }

    @Test
    void liveStockAndChangedSettingsInvalidateUnsubmittedWork() {
        var host = new Host();
        host.tick();
        host.getRequests().get(0).updateBatch(5);
        assertTrue(future.isCancelled());
        assertFalse(service.covered(key, 1));
        host.tick();
        finish(5, null);
        stock.set(key, 1);
        host.tick();
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());
        assertFalse(service.covered(key, 1));
    }

    @Test
    void powerLossAndMigrationCancelPlansButTransferRunningLinks() {
        var host = new Host();
        host.tick();
        when(host.getMainNode().isActive()).thenReturn(false);
        host.onMainNodeStateChanged(IGridNodeListener.State.POWER);
        assertTrue(future.isCancelled());
        assertFalse(service.covered(key, 1));
        when(host.getMainNode().isActive()).thenReturn(true);
        clearInvocations(ticks);
        host.onMainNodeStateChanged(IGridNodeListener.State.POWER);
        verify(ticks).alertDevice(host.node);
        host.tick();
        service.removeNode(host.node);
        assertTrue(future.isCancelled());
        var other = new RequesterService();
        other.addNode(host.node, null);
        host.tick();
        finish(1, null);
        host.tick();
        assertTrue(other.covered(key, 1));
        other.removeNode(host.node);
        assertFalse(other.covered(key, 1));
        service.addNode(host.node, null);
        assertTrue(service.covered(key, 1));
        assertTrue(host.getRequestedJobs().contains(link));
        when(link.isCanceled()).thenReturn(true);
        host.tick();
        assertFalse(service.covered(key, 1));
    }

    @Test
    void failedAndCanceledPlansDoNotLeakClaims() {
        var host = new Host();
        host.tick();
        future.cancel(false);
        host.tick();
        assertFalse(service.covered(key, 1));
        host.tick();
        future.completeExceptionally(new IllegalStateException("test failure"));
        host.tick();
        assertFalse(service.covered(key, 1));
        host.tick();
        assertEquals(3, calculations);
    }

    @Test
    void busyCheckIsSharedAndRecoversOnNextProbe() {
        var cpu = mock(ICraftingCPU.class);
        when(cpu.isBusy()).thenReturn(true);
        when(crafting.getCpus()).thenReturn(ImmutableSet.of(cpu));
        when(crafting.submitJob(any(), any(), isNull(), eq(false), any()))
                .thenReturn(CraftingSubmitResult.noSuitableCpu(new UnsuitableCpus(0, 1, 0, 0)));
        var host = new Host();
        host.tick();
        finish(1, null);
        host.tick();
        host.tick();
        assertTrue(service.noFreeCpu(crafting));
        verify(crafting).getCpus();
        assertEquals(1, calculations);
        service.onServerStartTick();
        when(cpu.isBusy()).thenReturn(false);
        host.tick();
        assertEquals(2, calculations);
    }

    @Test
    void reStockAndPatternRemovalCannotSubmitStalePlan() {
        var host = new Host();
        host.tick();
        host.getStorageManager().onStackChange(key, 1);
        host.tick();
        assertTrue(future.isCancelled());
        host.getStorageManager().onStackChange(key, 0);
        host.tick();
        finish(1, null);
        when(providers.getLastModifiedOnTick()).thenReturn(4L);
        when(crafting.isCraftable(key)).thenReturn(false);
        host.tick();
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());
        assertFalse(service.covered(key, 1));
    }

    @Test
    void sameTickPatternRemovalCannotSubmitStalePlan() {
        var host = new Host();
        // Multiple changes in the tick the calculation started share the same provider timestamp.
        when(providers.getLastModifiedOnTick()).thenReturn(TickHandler.INSTANCE.getCurrentTick());
        host.tick();
        when(crafting.isCraftable(key)).thenReturn(false);
        TickHandler.INSTANCE.tickCounter++;
        finish(1, null);
        host.tick();
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());
        assertFalse(service.covered(key, 1));
    }

    @Test
    void changedProvidersRecheckRegisteredAndTemporaryPatterns() {
        var host = new Host();
        var registry = new NetworkCraftingProviders();
        when(crafting.getCraftingProviders()).thenReturn(registry);
        var pattern = mock(IPatternDetails.class);
        var intermediate = mock(AEKey.class, withSettings().useConstructor());
        when(pattern.getPrimaryOutput()).thenReturn(new GenericStack(intermediate, 1));
        var provider = mock(ICraftingProvider.class);
        var node = mock(IGridNode.class);
        when(node.getService(ICraftingProvider.class)).thenReturn(provider);
        when(provider.getAvailablePatterns()).thenReturn(List.of(pattern));
        var plan = new CraftingPlan(new GenericStack(key, 1), 1, false, false, KeyCounter.EMPTY, KeyCounter.EMPTY,
                KeyCounter.EMPTY, Object2LongMaps.singleton(pattern, 1L));

        registry.addProvider(node);
        host.tick();
        registry.removeProvider(node);
        assertTrue(future.complete(plan));
        host.tick();
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());

        // GTO can offer a temporary pattern through the service alone.
        when(crafting.getCraftingFor(intermediate)).thenReturn(List.of(pattern));
        host.tick();
        assertTrue(future.complete(plan));
        host.tick();
        assertTrue(host.getRequestedJobs().contains(link));
        when(link.isCanceled()).thenReturn(true);
        host.tick();

        registry.addProvider(node);
        when(link.isCanceled()).thenReturn(false);
        clearInvocations(crafting);
        host.tick();
        assertTrue(future.complete(plan));
        host.tick();
        verify(crafting, never()).getCraftingFor(intermediate);
        verify(crafting).submitJob(eq(plan), eq(host), isNull(), eq(false), any());
    }

    @Test
    void removedEmitterCannotLeaveCpuWaitingForAnUnavailableInput() {
        var host = new Host();
        var input = mock(AEKey.class, withSettings().useConstructor());
        var emitted = new KeyCounter();
        emitted.set(input, 1);
        when(crafting.canEmitFor(input)).thenReturn(true);
        host.tick();
        var plan = new CraftingPlan(new GenericStack(key, 1), 1, false, false,
                KeyCounter.EMPTY, emitted, KeyCounter.EMPTY, Object2LongMaps.emptyMap());
        assertTrue(future.complete(plan));
        when(providers.getLastModifiedOnTick()).thenReturn(2L);
        when(crafting.canEmitFor(input)).thenReturn(false);
        host.tick();
        verify(crafting, never()).submitJob(any(), any(), any(), anyBoolean(), any());
        assertFalse(service.covered(key, 1));
        host.tick();
        assertEquals(2, calculations);
        when(providers.getLastModifiedOnTick()).thenReturn(3L);
        when(crafting.canEmitFor(input)).thenReturn(true);
        assertTrue(future.complete(plan));
        host.tick();
        assertEquals(RequestStatus.LINK, host.getRequests().get(0).getClientStatus());
    }

    @Test
    void lateEditsCannotReassignRunningJobOrBlockedExport() {
        var host = new Host();
        var requests = host.getRequests();
        var other = mock(AEKey.class, withSettings().useConstructor());
        host.tick();
        finish(1, null);
        host.tick();
        var request = requests.get(0);
        request.updateState(false);
        assertFalse(request.getState());
        assertEquals(0, requests.insert(0, other, 2, Actionable.SIMULATE));
        assertEquals(0, requests.insert(0, other, 2, Actionable.MODULATE));
        requests.setStack(0, new GenericStack(other, 2));
        request.updateAmount(3);
        request.updateBatch(4);
        assertSame(key, request.getKey());
        assertEquals(1, request.getAmount());
        assertEquals(1, request.getBatch());
        service.removeNode(host.node);
        service.addNode(host.node, null);
        assertTrue(service.covered(key, 1));
        assertFalse(service.covered(other, 1));
        host.insertCraftedItems(link, key, 1, Actionable.MODULATE);
        when(link.isDone()).thenReturn(true);
        host.tick();
        assertEquals(RequestStatus.EXPORT, request.getClientStatus());
        requests.setStack(0, null);
        assertSame(key, request.getKey());
        when(inventory.insert(eq(key), eq(1L), eq(Actionable.MODULATE), any())).thenReturn(1L);
        host.tick();
        requests.setStack(0, null);
        assertNull(request.getKey());
    }

    @Test
    void deferredSlotGetsNextTurnEvenWhenOtherDevicesExhaustTheBudget() {
        var first = new Host();
        var second = new Host();
        var removed = new Host();
        for (int i = 0; i < 32; i++)
            assertTrue(first.tryStart(0));
        assertFalse(second.tryStart(1));
        assertFalse(removed.tryStart(2));
        service.removeNode(removed.node);
        clearInvocations(ticks);
        service.onServerStartTick();
        verify(ticks).alertDevice(second.node);
        verify(ticks, never()).alertDevice(removed.node);
        for (int i = 0; i < 31; i++)
            assertTrue(first.tryStart(0));
        assertFalse(first.tryStart(0));
        second.getRequests().setStack(1, new GenericStack(key, 1));
        second.tick();
        assertEquals(1, calculations);
        finish(1, null);
        second.tick();
        assertEquals(RequestStatus.LINK, second.getRequests().get(1).getClientStatus());
        assertEquals(RequestStatus.IDLE, second.getRequests().get(0).getClientStatus());
    }

    @Test
    void reservationsAboveLongMaxReleaseExactlyAndStayGridLocal() {
        var other = new RequesterService();
        service.reserve(key, Long.MAX_VALUE);
        service.reserve(key, 100);
        assertTrue(service.covered(key, Long.MAX_VALUE));
        assertFalse(other.covered(key, 1));
        service.release(key, Long.MAX_VALUE);
        assertTrue(service.covered(key, 100));
        assertFalse(service.covered(key, 101));
        service.release(key, 100);
        assertFalse(service.covered(key, 1));
    }

    @Test
    void reloadedExportIsLockedBeforePowerAndFirstTick() {
        var source = new Host();
        source.getRequests().get(0).updateBatch(4);
        source.getStorageManager().get(0).update(key, 2);
        source.tick();
        var tag = snapshot(source);
        service.removeNode(source.node);

        var restored = new Host();
        service.removeNode(restored.node);
        when(restored.getMainNode().isActive()).thenReturn(false);
        load(restored, tag);
        assertTrue(restored.isRequestLocked(0));
        var request = restored.getRequests().get(0);
        request.updateBatch(7);
        var card = new CompoundTag();
        card.put("requests", new CompoundTag());
        restored.importSettings(SettingsFrom.MEMORY_CARD, card, null);
        assertSame(key, request.getKey());
        assertEquals(4, request.getBatch());
        assertEquals(RequestStatus.EXPORT, request.getClientStatus());
        assertTrue(restored.isActive());
        service.addNode(restored.node, null);
        assertFalse(service.covered(key, 1));
        when(restored.getMainNode().isActive()).thenReturn(true);
        restored.onMainNodeStateChanged(IGridNodeListener.State.POWER);
        assertTrue(service.covered(key, 2));
        assertFalse(service.covered(key, 3));
    }

    @Test
    void reloadingConnectedRequesterReplacesPlanAndBufferReservations() {
        var host = new Host();
        var empty = snapshot(host);
        host.getStorageManager().get(0).update(key, 2);
        var buffered = snapshot(host);
        load(host, empty);
        host.tick();
        assertEquals(1, calculations);
        load(host, buffered);
        assertTrue(future.isCancelled());
        assertEquals(RequestStatus.EXPORT, host.getRequests().get(0).getClientStatus());
        load(host, buffered);
        assertTrue(service.covered(key, 2));
        assertFalse(service.covered(key, 3));
        load(host, empty);
        assertFalse(service.covered(key, 1));
        assertFalse(host.isRequestLocked(0));
    }

    @Test
    void partiallyDeliveredLinkTakesPrecedenceOverBufferOnReload() {
        var host = new Host();
        service.removeNode(host.node);
        var storage = host.getStorageManager().get(0);
        storage.update(key, 1);
        storage.setTotalAmount(4);
        var tag = snapshot(host);
        var job = new CompoundTag();
        job.putUUID("craftId", UUID.randomUUID());
        job.putBoolean("req", true);
        tag.getCompound("request_status").put("0", job);
        load(host, tag);
        service.addNode(host.node, null);
        var running = host.getRequestedJobs().iterator().next();
        load(host, tag);
        assertSame(running, host.getRequestedJobs().iterator().next());
        assertEquals(RequestStatus.LINK, host.getRequests().get(0).getClientStatus());
        assertTrue(service.covered(key, 4));
        assertFalse(service.covered(key, 5));
    }

    private CompoundTag snapshot(Host host) {
        when(key.toTagGeneric()).thenReturn(new CompoundTag());
        var tag = new CompoundTag();
        host.saveAdditional(tag);
        return tag;
    }

    private void load(Host host, CompoundTag tag) {
        try (var keys = mockStatic(AEKey.class)) {
            keys.when(() -> AEKey.fromTagGeneric(any())).thenReturn(key);
            host.loadTag(tag);
        }
    }

    @Test
    void legacySaveWithoutActualBatchAndNewSaveWithPartialCraft() {
        var host = new Host();
        host.getRequests().get(0).updateBatch(8);
        host.tick();
        finish(3, null);
        host.tick();
        var snapshot = host.getStorageManager().serialize();
        service.removeNode(host.node);
        host.getStorageManager().deserialize(snapshot);
        service.addNode(host.node, null);
        assertTrue(service.covered(key, 3));
        assertFalse(service.covered(key, 4));
        service.removeNode(host.node);
        snapshot.getCompound("0").remove("total_amount");
        host.getStorageManager().deserialize(snapshot);
        service.addNode(host.node, null);
        assertTrue(service.covered(key, 8));
        when(link.isCanceled()).thenReturn(true);
        host.tick();
        assertFalse(service.covered(key, 1));
    }
}

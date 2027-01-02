package com.almostreliable.merequester.requester;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import com.almostreliable.merequester.MERequester;
import com.almostreliable.merequester.Utils;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.abstraction.RequestHost;
import com.almostreliable.merequester.requester.status.LinkState;
import com.almostreliable.merequester.requester.status.PlanState;
import com.almostreliable.merequester.requester.status.RequestStatus;
import com.almostreliable.merequester.requester.status.StatusState;
import com.google.common.collect.ImmutableSet;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import appeng.api.config.Actionable;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.orientation.BlockOrientation;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageHelper;
import appeng.blockentity.grid.AENetworkBlockEntity;
import appeng.crafting.CraftingLink;
import appeng.hooks.ticking.TickHandler;
import appeng.me.helpers.MachineSource;
import appeng.me.service.CraftingService;
import appeng.util.SettingsFrom;

public class RequesterBlockEntity extends AENetworkBlockEntity
        implements RequestHost, IGridTickable, ICraftingRequester {

    // serialization IDs
    private static final String REQUESTS_ID = "requests";
    private static final String REQUEST_STATUS_ID = "request_status";
    private static final String STORAGE_MANAGER_ID = "storage_manager";

    private final Requests requests;
    private final StatusState[] requestStatus;
    private final StorageManager storageManager;
    private final IActionSource actionSource;

    private RequesterService requesterService;
    private boolean online;
    private long grantedTick = -1;
    private int deferredSlot = -1;
    private TickRateModulation currentTickRate = TickRateModulation.IDLE;

    public RequesterBlockEntity(BlockEntityType<?> blockEntityType, BlockPos pos, BlockState blockState) {
        super(blockEntityType, pos, blockState);
        requests = new Requests(this);
        requestStatus = new StatusState[Platform.getRequestLimit()];
        Arrays.fill(requestStatus, StatusState.IDLE);
        storageManager = new StorageManager(this);
        actionSource = new MachineSource(this);
        getMainNode().setExposedOnSides(getExposedSides())
                .addService(IGridTickable.class, this)
                .addService(ICraftingRequester.class, this)
                .addService(IStorageWatcherNode.class, storageManager)
                .setIdlePowerUsage(Platform.getIdleEnergy());
        if (Platform.requireChannel()) {
            getMainNode().setFlags(GridFlags.REQUIRE_CHANNEL);
        }
    }

    @Override
    public void loadTag(CompoundTag tag) {
        super.loadTag(tag);
        if (tag.contains(REQUESTS_ID))
            requests.deserialize(tag.getCompound(REQUESTS_ID));
        if (tag.contains(STORAGE_MANAGER_ID))
            storageManager.deserialize(tag.getCompound(STORAGE_MANAGER_ID));
        if (tag.contains(REQUEST_STATUS_ID) || tag.contains(STORAGE_MANAGER_ID)) {
            deserializeStatus(tag.getCompound(REQUEST_STATUS_ID));
            if (requesterService != null) {
                restoreReservations();
                storageManager.refresh();
                markForUpdate();
            }
        }
    }

    @Override
    public void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put(REQUESTS_ID, requests.serialize());
        tag.put(REQUEST_STATUS_ID, serializeStatus());
        tag.put(STORAGE_MANAGER_ID, storageManager.serialize());
    }

    @Override
    public void importSettings(SettingsFrom mode, CompoundTag input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        if (mode != SettingsFrom.MEMORY_CARD || !input.contains(REQUESTS_ID))
            return;
        var settings = input.getCompound(REQUESTS_ID);
        for (int i = 0; i < requestStatus.length; i++) {
            // 旧卡也保存了显示状态，目标槽的锁定与进度只取决于本机任务。
            var status = requestStatus[i].type().translateToClient();
            var request = requests.get(i);
            if (!status.locksRequest()) {
                resetCalculation(i);
                status = RequestStatus.IDLE;
                request.readSettings(settings.getCompound(String.valueOf(i)));
            }
            if (request.getClientStatus() != status)
                request.setClientStatus(status);
        }
        storageManager.refresh();
        markForUpdate();
        saveChanges();
    }

    @Override
    public void exportSettings(SettingsFrom mode, CompoundTag output, @Nullable Player player) {
        super.exportSettings(mode, output, player);
        if (mode == SettingsFrom.MEMORY_CARD) {
            output.put(REQUESTS_ID, requests.serialize(false));
        }
    }

    @Override
    public void onReady() {
        getMainNode().setExposedOnSides(getExposedSides());
        super.onReady();
    }

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(100, 200, false, true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        if (level == null || level.isClientSide || !getMainNode().isActive())
            return TickRateModulation.IDLE;
        if (handleRequests())
            setChanged();
        return currentTickRate;
    }

    @Override
    public void requestChanged(int index) {
        storageManager.clear(index);
        settingsChanged(index);
    }

    void settingsChanged(int index) {
        if (!isRequestLocked(index) && resetCalculation(index))
            markForUpdate();
        wake();
        saveChanges();
    }

    boolean isRequestLocked(int slot) {
        return requestStatus[slot].type().locksRequest();
    }

    private boolean resetCalculation(int slot) {
        if (requestStatus[slot] instanceof PlanState plan)
            plan.cancel();
        storageManager.release(slot);
        return updateRequestStatus(slot, StatusState.IDLE);
    }

    public RequesterService getRequesterService() {
        return requesterService;
    }

    void joinGrid(RequesterService service) {
        requesterService = service;
        online = getMainNode().isActive();
        restoreReservations();
    }

    private void restoreReservations() {
        if (!online)
            return;
        for (int i = 0; i < requestStatus.length; i++) {
            var storage = storageManager.get(i);
            var request = requests.get(i);
            if (requestStatus[i] instanceof LinkState && request.getKey() != null) {
                // Older saves omitted the actual CRAFT_LESS output. Use the requested batch until completion.
                long amount = storage.getTotalAmount();
                storageManager.reserve(i, request.getKey(), amount > 0 ? amount : request.getBatch());
            } else {
                storageManager.reserve(i, storage.getKey(), storage.getBufferAmount());
            }
        }
    }

    private void suspendRequests() {
        // Offline machines keep their links and buffers locked, but cannot supply the grid.
        boolean displayChanged = false;
        for (int i = 0; i < requestStatus.length; i++) {
            if (isRequestLocked(i))
                storageManager.release(i);
            else
                displayChanged |= resetCalculation(i);
        }
        if (displayChanged)
            markForUpdate();
    }

    void leaveGrid() {
        suspendRequests();
        storageManager.detach();
        requesterService = null;
        online = false;
        grantedTick = -1;
        deferredSlot = -1;
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.State reason) {
        // Every repath reports all nodes as inactive, then notifies again in the same tick once booting is done.
        if (!getMainNode().hasGridBooted())
            return;
        boolean active = getMainNode().isActive();
        if (active == online || requesterService == null)
            return;
        online = active;
        if (active) {
            restoreReservations();
            wake();
        } else {
            suspendRequests();
        }
    }

    void grantStart() {
        grantedTick = TickHandler.INSTANCE.getCurrentTick();
        wake();
    }

    public boolean tryStart(int slot) {
        if (grantedTick == TickHandler.INSTANCE.getCurrentTick()) {
            grantedTick = -1;
            return true;
        }
        if (requesterService.tryStart(this))
            return true;
        if (deferredSlot < 0)
            deferredSlot = slot;
        return false;
    }

    void wake() {
        getMainNode().ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
    }

    @Override
    public Requests getRequests() {
        return requests;
    }

    @Override
    public Component getTerminalName() {
        return hasCustomName() ? Objects.requireNonNull(getCustomName())
                : Utils.translate("block", MERequester.REQUESTER_ID);
    }

    @Override
    public void onOrientationChanged(BlockOrientation orientation) {
        super.onOrientationChanged(orientation);
        getMainNode().setExposedOnSides(getExposedSides());
    }

    @Override
    public void addAdditionalDrops(Level level, BlockPos pos, List<ItemStack> drops) {
        super.addAdditionalDrops(level, pos, drops);
        storageManager.addDrops(drops);
    }

    private void deserializeStatus(CompoundTag tag) {
        for (var i = 0; i < requestStatus.length; i++) {
            var slot = String.valueOf(i);
            var link = tag.contains(slot) ? StorageHelper.loadCraftingLink(tag.getCompound(slot), this) : null;
            if (requestStatus[i] instanceof PlanState plan)
                plan.cancel();
            if (requestStatus[i] instanceof LinkState running) {
                // Reloading NBT on a live node must keep the link that receives the CPU's callbacks.
                if (link != null && link.getCraftingID().equals(running.link().getCraftingID())) {
                    updateRequestStatus(i, running);
                    continue;
                }
                running.link().cancel();
            }
            if (link != null) {
                if (requesterService != null && link instanceof CraftingLink loaded
                        && getMainNodeGrid().getCraftingService() instanceof CraftingService crafting)
                    crafting.addLink(loaded);
                updateRequestStatus(i, new LinkState(link));
            } else {
                // A finished job may still have output buffered while the grid is offline.
                updateRequestStatus(i,
                        storageManager.get(i).getBufferAmount() > 0 ? StatusState.EXPORT : StatusState.IDLE);
            }
        }
    }

    private CompoundTag serializeStatus() {
        var tag = new CompoundTag();
        for (var i = 0; i < requestStatus.length; i++) {
            var state = requestStatus[i];
            if (state instanceof LinkState cls) {
                var stateTag = new CompoundTag();
                cls.link().writeToNBT(stateTag);
                tag.put(String.valueOf(i), stateTag);
            }
        }
        return tag;
    }

    private boolean handleRequests() {
        var changed = false;
        boolean displayChanged = false;

        var tickRateModulation = TickRateModulation.SLEEP;
        // Resume at the first deferred slot so a full machine cannot starve its later slots.
        int first = Math.max(0, deferredSlot);
        deferredSlot = -1;
        for (int j = 0; j < requestStatus.length; j++) {
            int i = first + j;
            if (i >= requestStatus.length)
                i -= requestStatus.length;
            storageManager.reconcileExport(i);
            var initial = requestStatus[i];
            var state = initial;
            var result = state.handle(this, i);
            // 仅在库存监听或配置变更能唤醒时休眠。失败、缺料、待导出和在途任务仍需重试。
            if (initial == StatusState.IDLE && result == initial) {
                displayChanged |= updateRequestStatus(i, result);
                continue;
            }
            while (result != StatusState.IDLE && result != state
                    && (result == StatusState.REQUEST || result == StatusState.EXPORT
                            || result instanceof PlanState || result instanceof LinkState)) {
                requestStatus[i] = result;
                state = result;
                result = state.handle(this, i);
            }
            displayChanged |= updateRequestStatus(i, result);
            changed |= initial != result && (initial instanceof LinkState || result instanceof LinkState);
            var rate = result.getTickRateModulation();
            if (rate.ordinal() > tickRateModulation.ordinal())
                tickRateModulation = rate;
        }
        if (displayChanged)
            markForUpdate();
        currentTickRate = tickRateModulation;
        return changed || displayChanged;
    }

    private boolean updateRequestStatus(int slot, StatusState state) {
        requestStatus[slot] = state;
        var status = state.type().translateToClient();
        if (status == requests.get(slot).getClientStatus())
            return false;
        requests.get(slot).setClientStatus(status);
        return true;
    }

    private EnumSet<Direction> getExposedSides() {
        var exposedSides = EnumSet.allOf(Direction.class);
        exposedSides.remove(getFront());
        return exposedSides;
    }

    boolean isActive() {
        for (var state : requestStatus) {
            if (state.type().translateToClient() != RequestStatus.IDLE)
                return true;
        }
        return false;
    }

    public IGrid getMainNodeGrid() {
        var grid = getMainNode().getGrid();
        Objects.requireNonNull(grid, "RequesterBlockEntity was not fully initialized - Grid is null");
        return grid;
    }

    public StorageManager getStorageManager() {
        return storageManager;
    }

    public IActionSource getActionSource() {
        return actionSource;
    }

    @Override
    public ImmutableSet<ICraftingLink> getRequestedJobs() {
        var jobs = ImmutableSet.<ICraftingLink>builder();
        for (var state : requestStatus) {
            if (state instanceof LinkState link)
                jobs.add(link.link());
        }
        return jobs.build();
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        for (var i = 0; i < requestStatus.length; i++) {
            var state = requestStatus[i];
            if (state instanceof LinkState cls && cls.link().equals(link)) {
                if (mode == Actionable.MODULATE) {
                    storageManager.get(i).update(what, amount);
                    saveChanges();
                }
                return amount;
            }
        }
        throw new IllegalStateException("No CraftingLinkState found");
    }

    @Override
    public void jobStateChange(ICraftingLink link) {
        // Link completion and cancellation are reported by CraftingLinkNexus. Polling remains a fallback.
        wake();
    }

    public long getSortValue() {
        return (long) worldPosition.getZ() << 24 ^ (long) worldPosition.getX() << 8 ^ worldPosition.getY();
    }
}

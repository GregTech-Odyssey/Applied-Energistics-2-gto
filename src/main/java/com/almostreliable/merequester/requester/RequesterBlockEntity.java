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
import appeng.me.helpers.MachineSource;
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
        if (tag.contains(REQUEST_STATUS_ID))
            deserializeStatus(tag.getCompound(REQUEST_STATUS_ID));
        if (tag.contains(STORAGE_MANAGER_ID))
            storageManager.deserialize(tag.getCompound(STORAGE_MANAGER_ID));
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
            if (!status.locksRequest())
                request.readSettings(settings.getCompound(String.valueOf(i)));
            if (request.getClientStatus() != status)
                request.setClientStatus(status);
        }
        storageManager.refresh();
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
        wake();
        saveChanges();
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
            if (tag.contains(String.valueOf(i))) {
                var stateTag = tag.getCompound(String.valueOf(i));
                var link = StorageHelper.loadCraftingLink(stateTag, this);
                requestStatus[i] = new LinkState(link);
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

        var tickRateModulation = TickRateModulation.SLEEP;
        for (var i = 0; i < requestStatus.length; i++) {
            storageManager.reconcileExport(i);
            var initial = requestStatus[i];
            var state = initial;
            var result = state.handle(this, i);
            // 仅在库存监听或配置变更能唤醒时休眠。失败、缺料、待导出和在途任务仍需重试。
            if (initial == StatusState.IDLE && result == initial) {
                updateRequestStatus(i, result);
                continue;
            }
            while (result != StatusState.IDLE && !Objects.equals(state, result)) {
                updateRequestStatus(i, result);
                state = result;
                result = state.handle(this, i);
            }
            updateRequestStatus(i, result);
            changed |= !Objects.equals(initial, result);
            var rate = result.getTickRateModulation();
            if (rate.ordinal() > tickRateModulation.ordinal())
                tickRateModulation = rate;
        }
        currentTickRate = tickRateModulation;
        return changed;
    }

    private void updateRequestStatus(int slot, StatusState state) {
        requestStatus[slot] = state;
        if (state.type().translateToClient() != requests.get(slot).getClientStatus()) {
            requests.get(slot).setClientStatus(state.type().translateToClient());
            markForUpdate();
        }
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
        // tracked by request status
    }

    public long getSortValue() {
        return (long) worldPosition.getZ() << 24 ^ (long) worldPosition.getX() << 8 ^ worldPosition.getY();
    }
}

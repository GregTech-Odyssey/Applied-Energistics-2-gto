/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2021, TeamAppliedEnergistics, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.blockentity.spatial;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import com.google.common.collect.Multiset;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.world.ForgeChunkManager;

import appeng.api.config.Setting;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.events.statistics.GridChunkEvent.GridChunkAdded;
import appeng.api.networking.events.statistics.GridChunkEvent.GridChunkRemoved;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.util.AECableType;
import appeng.api.util.AEColor;
import appeng.api.util.DimensionalBlockPos;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.grid.AENetworkBlockEntity;
import appeng.client.render.overlay.IOverlayDataSource;
import appeng.client.render.overlay.OverlayManager;
import appeng.me.service.StatisticsService;
import appeng.server.services.ChunkLoadingService;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerListener;

public class SpatialAnchorBlockEntity extends AENetworkBlockEntity
        implements IGridTickable, IConfigManagerListener, IConfigurableObject, IOverlayDataSource {

    static {
        GridHelper.addNodeOwnerEventHandler(GridChunkAdded.class, SpatialAnchorBlockEntity.class,
                SpatialAnchorBlockEntity::chunkAdded);
        GridHelper.addNodeOwnerEventHandler(GridChunkRemoved.class, SpatialAnchorBlockEntity.class,
                SpatialAnchorBlockEntity::chunkRemoved);
    }

    /**
     * Loads this radius after being move via a spatial transfer. This accounts for the anchor not being placed in the
     * center of the SCS, but not as much as trying to fully load a 128 cubic cell with 8x8 chunks. This would need to
     * load a 17x17 square.
     */
    private static final int SPATIAL_TRANSFER_TEMPORARY_CHUNK_RANGE = 4;

    private final ConfigManager manager = new ConfigManager(this);
    private final Set<ChunkPos> chunks = new HashSet<>();
    private int powerlessTicks = 0;
    private boolean initialized = false;
    private boolean displayOverlay = false;
    private boolean isActive = false;

    public SpatialAnchorBlockEntity(BlockEntityType<?> blockEntityType, BlockPos pos, BlockState blockState) {
        super(blockEntityType, pos, blockState);
        getMainNode().setFlags(GridFlags.REQUIRE_CHANNEL)
                .addService(IGridTickable.class, this);
        this.manager.registerSetting(Settings.OVERLAY_MODE, YesNo.NO);
    }

    @Override
    public void saveAdditional(CompoundTag data) {
        super.saveAdditional(data);
        this.manager.writeToNBT(data);
    }

    @Override
    public void loadTag(CompoundTag data) {
        super.loadTag(data);
        this.manager.readFromNBT(data);
    }

    @Override
    protected void writeToStream(FriendlyByteBuf data) {
        super.writeToStream(data);
        data.writeBoolean(this.isActive());
        data.writeBoolean(displayOverlay);
        if (this.displayOverlay) {
            long[] packed = new long[chunks.size()];
            int i = 0;
            for (var chunk : chunks) {
                packed[i++] = chunk.toLong();
            }
            data.writeLongArray(packed);
        }
    }

    @Override
    protected boolean readFromStream(FriendlyByteBuf data) {
        boolean ret = super.readFromStream(data);

        final boolean isActive = data.readBoolean();
        ret = isActive != this.isActive || ret;
        this.isActive = isActive;

        boolean newDisplayOverlay = data.readBoolean();
        ret = newDisplayOverlay != this.displayOverlay || ret;
        this.displayOverlay = newDisplayOverlay;

        // Cleanup old data and remove it from the overlay manager as safeguard
        this.chunks.clear();
        OverlayManager.getInstance().removeHandlers(this);

        if (this.displayOverlay) {
            long[] packed = data.readLongArray(null);
            for (long pos : packed) {
                this.chunks.add(new ChunkPos(pos));
            }
            // Register it again to render the overlay
            OverlayManager.getInstance().showArea(this);
        }

        return ret;
    }

    @Override
    public AECableType getCableConnectionType(Direction dir) {
        return AECableType.SMART;
    }

    @Override
    public Set<ChunkPos> getOverlayChunks() {
        return this.chunks;
    }

    @Override
    public BlockEntity getOverlayBlockEntity() {
        return this;
    }

    @Override
    public DimensionalBlockPos getOverlaySourceLocation() {
        return new DimensionalBlockPos(this);
    }

    @Override
    public int getOverlayColor() {
        return 0x80000000 | AEColor.TRANSPARENT.mediumVariant;
    }

    public void chunkAdded(GridChunkAdded changed) {
        if (changed.getLevel() == this.getServerLevel()) {
            this.force(changed.getChunkPos());
        }
    }

    public void chunkRemoved(GridChunkRemoved changed) {
        if (changed.getLevel() == this.getServerLevel()) {
            this.release(changed.getChunkPos(), true);
            // Need to wake up the anchor to potentially perform another cleanup
            this.wakeUp();
        }
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.State reason) {
        if (reason != IGridNodeListener.State.GRID_BOOT) {
            this.markForUpdate();
        }

        this.wakeUp();
    }

    @Override
    public void onSettingChanged(IConfigManager manager, Setting<?> setting) {
        if (setting == Settings.OVERLAY_MODE) {
            boolean newDisplayOverlay = manager.getSetting(setting) == YesNo.YES;
            if (newDisplayOverlay != this.displayOverlay) {
                this.displayOverlay = newDisplayOverlay;
                this.markForUpdate();
            }
        }
        this.saveChanges();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (isClientSide()) {
            OverlayManager.getInstance().removeHandlers(this);
        } else {
            this.releaseAll();
        }
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.manager;
    }

    private void wakeUp() {
        // Wake the anchor to allow for unloading chunks some time after power loss
        getMainNode().ifPresent((grid, node) -> {
            grid.getTickManager().alertDevice(node);
        });
    }

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(20, 20, false, true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        // Initialize once the network is ready and there are no entries marked as loaded.
        if (!this.initialized) {
            if (!this.getMainNode().hasGridBooted()) {
                // Wait for the end of pathing to give time for the network to load the first time...
                return TickRateModulation.SAME;
            } else {
                this.initialized = true;
            }
        }

        this.cleanUp();

        // Be a bit lenient to not unload all chunks immediately upon power loss
        if (this.powerlessTicks > 200) {
            if (!this.getMainNode().isOnline()) {
                this.releaseAll();
            }
            this.powerlessTicks = 0;

            // Put anchor to sleep until another power change.
            return TickRateModulation.SLEEP;
        }

        // Count ticks without power
        if (!this.getMainNode().isOnline()) {
            this.powerlessTicks += ticksSinceLastCall;
            return TickRateModulation.SAME;
        }

        // Default to sleep
        return TickRateModulation.SLEEP;
    }

    public Set<ChunkPos> getLoadedChunks() {
        return this.chunks;
    }

    public int countLoadedChunks() {
        return this.chunks.size();
    }

    public boolean isActive() {
        if (level != null && !level.isClientSide) {
            return this.getMainNode().isOnline();
        } else {
            return this.isActive;
        }
    }

    /**
     * Used to restore loaded chunks from {@link ForgeChunkManager}
     */
    public void registerChunk(ChunkPos chunkPos) {
        if (this.chunks.add(chunkPos)) {
            this.updatePowerConsumption();
        }
    }

    private void updatePowerConsumption() {
        if (isRemoved()) {
            // Don't try to update the power usage if the node was already removed, or it will crash.
            return;
        }
        int energy = 80 + this.chunks.size() * (this.chunks.size() + 1) / 2;
        this.getMainNode().setIdlePowerUsage(energy);
    }

    /**
     * Performs a cleanup of the loaded chunks and adds missing ones as well as removes any chunk no longer part of the
     * network.
     */
    private void cleanUp() {
        var grid = getMainNode().getGrid();
        if (grid == null) {
            return;
        }

        Multiset<ChunkPos> requiredChunks = grid.getService(StatisticsService.class).getChunks()
                .get(this.getServerLevel());
        boolean changed = false;

        // Release all chunks, which are no longer part of the network.
        for (Iterator<ChunkPos> iterator = chunks.iterator(); iterator.hasNext();) {
            ChunkPos chunkPos = iterator.next();

            if (!requiredChunks.contains(chunkPos)) {
                this.releaseInternal(chunkPos, false);
                iterator.remove();
                changed = true;
            }
        }

        // Force missing chunks
        for (ChunkPos chunkPos : requiredChunks) {
            if (!this.chunks.contains(chunkPos)) {
                changed |= this.forceInternal(chunkPos);
            }
        }

        if (changed) {
            this.onChunksChanged();
        }
    }

    /**
     * Adds the chunk to the current loaded list.
     */
    private boolean force(ChunkPos chunkPos) {
        boolean forced = forceInternal(chunkPos);
        if (forced) {
            this.onChunksChanged();
        }
        return forced;
    }

    private boolean forceInternal(ChunkPos chunkPos) {
        // Avoid loading chunks after the anchor is destroyed
        if (this.isRemoved()) {
            return false;
        }

        ServerLevel level = this.getServerLevel();
        boolean forced = ChunkLoadingService.getInstance().forceChunk(level, this.getBlockPos(), chunkPos, true);

        return forced && this.chunks.add(chunkPos);
    }

    private boolean release(ChunkPos chunkPos, boolean remove) {
        boolean removed = releaseInternal(chunkPos, remove);
        if (removed) {
            this.onChunksChanged();
        }
        return removed;
    }

    private boolean releaseInternal(ChunkPos chunkPos, boolean remove) {
        ServerLevel level = this.getServerLevel();
        boolean removed = ChunkLoadingService.getInstance().releaseChunk(level, this.getBlockPos(), chunkPos, true);

        if (removed && remove) {
            this.chunks.remove(chunkPos);
        }

        return removed;
    }

    private void onChunksChanged() {
        this.updatePowerConsumption();
        if (this.displayOverlay) {
            this.markForUpdate();
        }
    }

    void releaseAll() {
        if (this.chunks.isEmpty()) {
            return;
        }
        for (ChunkPos chunk : this.chunks) {
            this.releaseInternal(chunk, false);
        }
        this.chunks.clear();
        if (!isRemoved()) {
            this.onChunksChanged();
        }
    }

    private ServerLevel getServerLevel() {
        if (this.getLevel() instanceof ServerLevel) {
            return (ServerLevel) this.getLevel();
        }
        throw new IllegalStateException("Cannot be called on a client");
    }

    void doneMoving() {
        // reset the init state to keep the temporary loaded area until the network is ready.
        this.initialized = false;

        // Temporarily load an area after a spatial transfer until the network is constructed and cleanup is performed.
        int d = SPATIAL_TRANSFER_TEMPORARY_CHUNK_RANGE;
        ChunkPos center = new ChunkPos(this.getBlockPos());
        boolean changed = false;
        for (int x = center.x - d; x <= center.x + d; x++) {
            for (int z = center.z - d; z <= center.z + d; z++) {
                changed |= this.forceInternal(new ChunkPos(x, z));
            }
        }
        if (changed) {
            this.onChunksChanged();
        }
    }
}

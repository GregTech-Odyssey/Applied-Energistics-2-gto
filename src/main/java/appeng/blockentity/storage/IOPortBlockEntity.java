/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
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

package appeng.blockentity.storage;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import appeng.api.config.Actionable;
import appeng.api.config.FullnessMode;
import appeng.api.config.OperationMode;
import appeng.api.config.RedstoneMode;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.inventories.ISegmentedInventory;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCells;
import appeng.api.storage.StorageHelper;
import appeng.api.storage.cells.CellState;
import appeng.api.storage.cells.StorageCell;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.upgrades.UpgradeInventories;
import appeng.api.util.AECableType;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.grid.AENetworkInvBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.settings.TickRates;
import appeng.me.cells.BasicCellInventory;
import appeng.me.helpers.CellTransferSource;
import appeng.util.ConfigManager;
import appeng.util.SettingsFrom;
import appeng.util.inv.AppEngInternalInventory;
import appeng.util.inv.CombinedInternalInventory;
import appeng.util.inv.FilteredInternalInventory;
import appeng.util.inv.filter.AEItemFilters;

public class IOPortBlockEntity extends AENetworkInvBlockEntity
        implements IUpgradeableObject, IConfigurableObject, IGridTickable {
    private static final int NUMBER_OF_CELL_SLOTS = 6;
    private static final int NUMBER_OF_UPGRADE_SLOTS = 3;
    private static final String PENDING_TRANSFER = "pendingTransfer";

    private final ConfigManager manager;

    private final AppEngInternalInventory inputCells = new AppEngInternalInventory(this, NUMBER_OF_CELL_SLOTS);
    private final AppEngInternalInventory outputCells = new AppEngInternalInventory(this, NUMBER_OF_CELL_SLOTS);
    private final InternalInventory combinedInventory = new CombinedInternalInventory(this.inputCells,
            this.outputCells);

    private final InternalInventory inputCellsExt = new FilteredInternalInventory(this.inputCells,
            AEItemFilters.INSERT_ONLY);
    private final InternalInventory outputCellsExt = new FilteredInternalInventory(this.outputCells,
            AEItemFilters.EXTRACT_ONLY);

    private final IUpgradeInventory upgrades;
    private final IActionSource mySrc;
    @Nullable
    private GenericStack pendingTransfer;
    private YesNo lastRedstoneState;

    private boolean isActive = false;

    public IOPortBlockEntity(BlockEntityType<?> blockEntityType, BlockPos pos, BlockState blockState) {
        super(blockEntityType, pos, blockState);
        this.getMainNode()
                .setFlags(GridFlags.REQUIRE_CHANNEL)
                .addService(IGridTickable.class, this);
        this.manager = new ConfigManager(this::updateTask);
        this.manager.registerSetting(Settings.REDSTONE_CONTROLLED, RedstoneMode.IGNORE);
        this.manager.registerSetting(Settings.FULLNESS_MODE, FullnessMode.EMPTY);
        this.manager.registerSetting(Settings.OPERATION_MODE, OperationMode.EMPTY);
        this.mySrc = new CellTransferSource(this);
        this.lastRedstoneState = YesNo.UNDECIDED;

        this.upgrades = UpgradeInventories.forMachine(AEBlocks.IO_PORT, NUMBER_OF_UPGRADE_SLOTS, this::saveChanges);
    }

    @Override
    public void saveAdditional(CompoundTag data) {
        super.saveAdditional(data);
        this.manager.writeToNBT(data);
        this.upgrades.writeToNBT(data, "upgrades");
        data.putInt("lastRedstoneState", this.lastRedstoneState.ordinal());
        savePendingTransfer(data);
    }

    @Override
    public void loadTag(CompoundTag data) {
        super.loadTag(data);
        this.manager.readFromNBT(data);
        this.upgrades.readFromNBT(data, "upgrades");
        pendingTransfer = readPendingTransfer(data);
        if (data.contains("lastRedstoneState")) {
            this.lastRedstoneState = YesNo.values()[data.getInt("lastRedstoneState")];
        }
    }

    @Nullable
    private static GenericStack readPendingTransfer(CompoundTag data) {
        var stack = GenericStack.readTag(data.getCompound(PENDING_TRANSFER));
        return stack != null && stack.amount() > 0 ? stack : null;
    }

    private void savePendingTransfer(CompoundTag data) {
        if (pendingTransfer != null) {
            data.put(PENDING_TRANSFER, GenericStack.writeTag(pendingTransfer));
        }
    }

    @Override
    public void exportSettings(SettingsFrom mode, CompoundTag output, @Nullable Player player) {
        super.exportSettings(mode, output, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM) {
            savePendingTransfer(output);
        }
    }

    @Override
    public void importSettings(SettingsFrom mode, CompoundTag input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM && input.contains(PENDING_TRANSFER)) {
            pendingTransfer = readPendingTransfer(input);
            saveChanges();
            updateTask();
        }
    }

    @Override
    protected void writeToStream(FriendlyByteBuf data) {
        super.writeToStream(data);
        data.writeBoolean(this.isActive());
    }

    @Override
    protected boolean readFromStream(FriendlyByteBuf data) {
        boolean ret = super.readFromStream(data);

        final boolean isActive = data.readBoolean();
        ret = isActive != this.isActive || ret;
        this.isActive = isActive;

        return ret;
    }

    @Override
    public AECableType getCableConnectionType(Direction dir) {
        return AECableType.SMART;
    }

    private void updateTask() {
        getMainNode().ifPresent((grid, node) -> {
            if (this.hasWork()) {
                grid.getTickManager().wakeDevice(node);
            } else {
                grid.getTickManager().sleepDevice(node);
            }
        });
    }

    public void updateRedstoneState() {
        final YesNo currentState = this.level.getBestNeighborSignal(this.worldPosition) != 0 ? YesNo.YES : YesNo.NO;
        if (this.lastRedstoneState != currentState) {
            this.lastRedstoneState = currentState;
            this.updateTask();
        }
    }

    private boolean getRedstoneState() {
        if (this.lastRedstoneState == YesNo.UNDECIDED) {
            this.updateRedstoneState();
        }

        return this.lastRedstoneState == YesNo.YES;
    }

    private boolean isEnabled() {
        if (!upgrades.isInstalled(AEItems.REDSTONE_CARD)) {
            return true;
        }

        final RedstoneMode rs = this.manager.getSetting(Settings.REDSTONE_CONTROLLED);
        if (rs == RedstoneMode.HIGH_SIGNAL) {
            return this.getRedstoneState();
        }
        return !this.getRedstoneState();
    }

    public boolean isActive() {
        if (level != null && !level.isClientSide) {
            return this.getMainNode().isOnline();
        } else {
            return this.isActive;
        }
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.State reason) {
        if (reason != IGridNodeListener.State.GRID_BOOT) {
            this.markForUpdate();
        }
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.manager;
    }

    @Override
    public IUpgradeInventory getUpgrades() {
        return this.upgrades;
    }

    @Nullable
    @Override
    public InternalInventory getSubInventory(ResourceLocation id) {
        if (id.equals(ISegmentedInventory.UPGRADES)) {
            return this.upgrades;
        } else if (id.equals(ISegmentedInventory.CELLS)) {
            return this.combinedInventory;
        } else {
            return super.getSubInventory(id);
        }
    }

    private boolean hasWork() {
        return isEnabled() && (pendingTransfer != null || !inputCells.isEmpty());
    }

    @Override
    public InternalInventory getInternalInventory() {
        return this.combinedInventory;
    }

    @Override
    public void onChangeInventory(InternalInventory inv, int slot) {
        if (this.inputCells == inv) {
            this.updateTask();
        }
    }

    @Override
    protected InternalInventory getExposedInventoryForSide(Direction facing) {
        if (facing == this.getTop() || facing == this.getTop().getOpposite()) {
            return this.inputCellsExt;
        } else {
            return this.outputCellsExt;
        }
    }

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(TickRates.IOPort, !this.hasWork(), false);
    }

    public static long getOperationsForSpeedCards(int speedCards) {
        return 256L * switch (speedCards) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 8;
            default -> 1;
        };
    }

    protected long getOperationsPerTick() {
        return getOperationsForSpeedCards(upgrades.getInstalledUpgrades(AEItems.SPEED_CARD));
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        if (!this.getMainNode().isActive()) {
            return TickRateModulation.IDLE;
        }

        var grid = getMainNode().getGrid();
        if (grid == null) {
            return TickRateModulation.IDLE;
        }

        if (pendingTransfer != null) {
            return retryTransfer(grid) ? TickRateModulation.URGENT : TickRateModulation.IDLE;
        }

        TickRateModulation ret = TickRateModulation.SLEEP;
        long budget = getOperationsPerTick();
        long itemsToMove = budget;
        for (int x = 0; x < NUMBER_OF_CELL_SLOTS; x++) {
            var cell = this.inputCells.getStackInSlot(x);
            if (cell.isEmpty()) {
                continue;
            }

            var cellInv = StorageCells.getCellInventory(cell, null);

            if (cellInv == null) {
                // This item is not a valid storage cell, try to move it to the output
                if (moveSlot(x)) {
                    ret = TickRateModulation.URGENT;
                } else if (ret == TickRateModulation.SLEEP) {
                    // Freeing an output slot does not wake a sleeping port.
                    ret = TickRateModulation.IDLE;
                }
                continue;
            }

            if (itemsToMove > 0) {
                itemsToMove = transferContents(grid, cellInv, itemsToMove);
                if (pendingTransfer != null) {
                    // The transfer has already been saved. Neither this nor later cells are ready to eject.
                    return itemsToMove != budget ? TickRateModulation.URGENT : TickRateModulation.IDLE;
                }

                if (itemsToMove > 0) {
                    ret = TickRateModulation.IDLE;
                } else {
                    ret = TickRateModulation.URGENT;
                }
            }

            if (itemsToMove > 0 && matchesFullnessMode(cellInv) && this.moveSlot(x)) {
                ret = TickRateModulation.URGENT;
            }
        }

        if (itemsToMove != budget) {
            saveChanges();
        }
        return ret;
    }

    /**
     * Work is complete when the inventory has reached the desired end-state.
     */
    public boolean matchesFullnessMode(StorageCell inv) {
        // Older extended ports call transferContents and this method directly.
        if (pendingTransfer != null) {
            return false;
        }
        return switch (manager.getSetting(Settings.FULLNESS_MODE)) {
            // In this mode, work completes as soon as no more items are moved within one operation,
            // independent of the actual inventory state
            case HALF -> true;
            case EMPTY -> inv.getStatus() == CellState.EMPTY;
            case FULL -> inv.getStatus() == CellState.FULL;
        };
    }

    private boolean isEmptying() {
        return manager.getSetting(Settings.OPERATION_MODE) == OperationMode.EMPTY;
    }

    private boolean retryTransfer(IGrid grid) {
        if (!isEmptying()) {
            for (int slot = 0; slot < NUMBER_OF_CELL_SLOTS; slot++) {
                var cell = StorageCells.getCellInventory(inputCells.getStackInSlot(slot), null);
                if (cell != null && !cell.isInfinite() && retryTransfer(grid, cell)) {
                    return true;
                }
            }
        }
        // Also try the network if the original fill destination has been removed or no longer accepts the key.
        return retryTransfer(grid, grid.getStorageService().getInventory());
    }

    private boolean retryTransfer(IGrid grid, MEStorage destination) {
        var pending = pendingTransfer;
        long inserted = StorageHelper.poweredInsert(grid.getEnergyService(), destination, pending.what(),
                pending.amount(), mySrc);
        if (inserted <= 0) {
            return false;
        }
        pendingTransfer = inserted >= pending.amount() ? null
                : new GenericStack(pending.what(), pending.amount() - inserted);
        saveChanges();
        return true;
    }

    private long transferContents(IGrid grid, StorageCell cellInv, long itemsToMove) {
        if (pendingTransfer != null) {
            // Compatibility with older extended ports that bypass tickingRequest.
            retryTransfer(grid);
            return 0;
        }
        if (cellInv.isInfinite()) {
            return itemsToMove;
        }

        var networkInv = grid.getStorageService().getInventory();
        boolean emptying = isEmptying();
        MEStorage src = emptying ? cellInv : networkInv;
        MEStorage destination = emptying ? networkInv : cellInv;
        var srcList = emptying ? cellInv.getAvailableStacks() : grid.getStorageService().getCachedInventory();
        for (var it = srcList.iterator(); it.hasNext();) {
            var entry = it.next();
            var what = entry.getKey();
            long amount = entry.getLongValue();
            while (amount > 0) {
                long inserted = transferStack(grid, src, destination, what, amount);
                if (inserted > 0) {
                    itemsToMove -= Math.max(1, inserted / what.getAmountPerOperation());
                }
                if (itemsToMove <= 0 || pendingTransfer != null) {
                    return itemsToMove;
                }
                if (inserted <= 0) {
                    break;
                }
                // Emptying may mutate the cell's live key list. The grid snapshot stays stable during a fill,
                // so finish this key in place instead of rescanning every preceding infinite key.
                if (emptying) {
                    it = srcList.iterator();
                    break;
                }
                amount -= inserted;
            }
        }
        return itemsToMove;
    }

    private long transferStack(IGrid grid, MEStorage src, MEStorage destination, AEKey what, long amount) {
        if (src instanceof BasicCellInventory cell) {
            // Multiple paths can advertise the same free space. The local cell may reject its own contents
            // after repartitioning, so debit it only for what the network actually accepted.
            long available = cell.extract(what, amount, Actionable.SIMULATE, mySrc);
            if (available == 0) {
                return 0;
            }
            long inserted = StorageHelper.poweredInsert(grid.getEnergyService(), destination, what, available, mySrc);
            if (inserted > 0) {
                cell.extract(what, inserted, Actionable.MODULATE, mySrc);
            }
            return inserted;
        }

        long possible = destination.insert(what, amount, Actionable.SIMULATE, mySrc);
        if (possible == 0) {
            return 0;
        }
        long extracted = src.extract(what, possible, Actionable.MODULATE, mySrc);
        if (extracted == 0) {
            return 0;
        }
        long inserted = StorageHelper.poweredInsert(grid.getEnergyService(), destination, what, extracted, mySrc);
        if (inserted < extracted) {
            long remaining = extracted - inserted;
            remaining -= src.insert(what, remaining, Actionable.MODULATE, mySrc);
            if (remaining > 0) {
                // A read-only source cannot take back a short insertion. Finish this transfer before starting another.
                pendingTransfer = new GenericStack(what, remaining);
                saveChanges();
            }
        }
        return inserted;
    }

    private boolean moveSlot(int x) {
        var input = this.inputCells.getStackInSlot(x);
        var remainder = this.outputCells.addItems(input);
        if (remainder.getCount() < input.getCount()) {
            this.inputCells.setItemDirect(x, remainder);
            return true;
        }
        return false;
    }

    /**
     * Adds the items in the upgrade slots to the drop list.
     *
     * @param level level
     * @param pos   pos of block entity
     * @param drops drops of block entity
     */
    @Override
    public void addAdditionalDrops(Level level, BlockPos pos, List<ItemStack> drops) {
        super.addAdditionalDrops(level, pos, drops);

        for (var upgrade : upgrades) {
            drops.add(upgrade);
        }
    }

    @Override
    public void clearContent() {
        super.clearContent();
        pendingTransfer = null;
        upgrades.clear();
    }
}

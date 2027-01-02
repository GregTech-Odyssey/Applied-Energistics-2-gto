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

package appeng.blockentity.misc;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidTank;
import net.minecraftforge.fluids.capability.IFluidHandler;

import appeng.api.config.CondenserOutput;
import appeng.api.config.Settings;
import appeng.api.inventories.BaseInternalInventory;
import appeng.api.inventories.InternalInventory;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.storage.MEStorage;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.blockentity.AEBaseInvBlockEntity;
import appeng.capabilities.Capabilities;
import appeng.core.definitions.AEItems;
import appeng.items.materials.StorageComponentItem;
import appeng.util.ConfigManager;
import appeng.util.inv.AppEngInternalInventory;
import appeng.util.inv.CombinedInternalInventory;
import appeng.util.inv.FilteredInternalInventory;
import appeng.util.inv.filter.AEItemFilters;

public class CondenserBlockEntity extends AEBaseInvBlockEntity implements IConfigurableObject {

    public static final int BYTE_MULTIPLIER = 8;

    private final ConfigManager cm = new ConfigManager(this::onOutputChanged);
    private ItemStack output = ItemStack.EMPTY;

    private void onOutputChanged() {
        output = switch (cm.getSetting(Settings.CONDENSER_OUTPUT)) {
            case MATTER_BALLS -> AEItems.MATTER_BALL.stack();
            case SINGULARITY -> AEItems.SINGULARITY.stack();
            case TRASH -> ItemStack.EMPTY;
        };
        fillOutput(storedPower);
        saveChanges();
    }

    private final AppEngInternalInventory outputSlot = new AppEngInternalInventory(this, 1);
    private final AppEngInternalInventory storageSlot = new AppEngInternalInventory(this, 1);
    private final InternalInventory inputSlot = new CondenseItemHandler();
    private final IFluidHandler fluidHandler = new FluidHandler();

    /**
     * This is used to expose a fake ME subnetwork that is only composed of this condenser. The purpose of this is to
     * enable the condenser to override the {@link appeng.api.storage.MEStorage#isPreferredStorageFor} method to make
     * sure a condenser is only ever used if an item can't go anywhere else.
     */
    private final CondenserMEStorage meStorage = new CondenserMEStorage(this);

    private final InternalInventory externalInv = new CombinedInternalInventory(this.inputSlot,
            new FilteredInternalInventory(this.outputSlot, AEItemFilters.EXTRACT_ONLY));
    private final InternalInventory combinedInv = new CombinedInternalInventory(this.inputSlot, this.outputSlot,
            this.storageSlot);

    private double storedPower = 0;

    public CondenserBlockEntity(BlockEntityType<?> blockEntityType, BlockPos pos, BlockState blockState) {
        super(blockEntityType, pos, blockState);
        this.cm.registerSetting(Settings.CONDENSER_OUTPUT, CondenserOutput.TRASH);
    }

    @Override
    public void saveAdditional(CompoundTag data) {
        super.saveAdditional(data);
        this.cm.writeToNBT(data);
        data.putDouble("storedPower", this.getStoredPower());
    }

    @Override
    public void loadTag(CompoundTag data) {
        // Restoring the output slot can trigger onChangeInventory before the new mode is read.
        this.storedPower = 0;
        super.loadTag(data);
        this.storedPower = data.getDouble("storedPower");
        if (!this.cm.readFromNBT(data) && !output.isEmpty()) {
            // A partial load keeps the current mode without invoking onOutputChanged.
            fillOutput(storedPower);
        }
    }

    public double getStorage() {
        final ItemStack is = this.storageSlot.getStackInSlot(0);
        if (!is.isEmpty() && is.getItem() instanceof StorageComponentItem sc) {
            return sc.getBytes() * BYTE_MULTIPLIER;
        }
        return 0;
    }

    long getSharedItemCapacity() {
        if (output.isEmpty()) {
            return Long.MAX_VALUE;
        }
        // Once the last output slot fills, subsequent inserts are rejected even with spare power capacity.
        int room = outputSpace();
        if (room == 0) {
            return 0;
        }
        double cost = getRequiredPower();
        double capacity = getStorage();
        if (cost <= 0) {
            return Math.max(0, (long) Math.ceil(capacity - storedPower));
        }
        if (capacity < cost) {
            return Math.max(0, (long) (capacity - storedPower));
        }
        return Math.max(0, (long) Math.ceil(Math.min(capacity, cost * room) - storedPower));
    }

    long insertPower(long amount, int unitsPerPower, boolean simulate) {
        if (output.isEmpty()) {
            return amount;
        }
        if (outputSpace() == 0) {
            return 0;
        }
        double capacity = getStorage();
        double free = (capacity - storedPower) * unitsPerPower;
        if (free <= 0) {
            return 0;
        }
        // A fractional last unit can cross the threshold and immediately produce an item.
        long accepted = Math.min(amount, (long) (capacity >= getRequiredPower() ? Math.ceil(free) : free));
        if (!simulate && accepted > 0) {
            fillOutput(storedPower + (double) accepted / unitsPerPower);
        }
        return accepted;
    }

    public void addPower(double rawPower) {
        if (!output.isEmpty()) {
            fillOutput(Math.max(0, Math.min(getStorage(), storedPower + rawPower)));
        }
    }

    private int outputSpace() {
        var stack = outputSlot.getStackInSlot(0);
        int room = Math.min(outputSlot.getSlotLimit(0), output.getMaxStackSize()) - stack.getCount();
        return room > 0 && (stack.isEmpty() || ItemStack.isSameItemSameTags(stack, output)) ? room : 0;
    }

    private void fillOutput(double power) {
        double cost = getRequiredPower();
        int produced = cost > 0 && power >= cost && !output.isEmpty() ? Math.min((int) (power / cost), outputSpace())
                : 0;
        // Changing the output slot synchronously calls onChangeInventory.
        setStoredPower(power - produced * cost);
        if (produced > 0) {
            outputSlot.setItemDirect(0, output.copyWithCount(outputSlot.getStackInSlot(0).getCount() + produced));
        }
    }

    InternalInventory getOutputSlot() {
        return this.outputSlot;
    }

    public double getRequiredPower() {
        return this.cm.getSetting(Settings.CONDENSER_OUTPUT).requiredPower;
    }

    @Override
    public InternalInventory getInternalInventory() {
        return this.combinedInv;
    }

    @Override
    public void onChangeInventory(InternalInventory inv, int slot) {
        if (inv == outputSlot) {
            fillOutput(storedPower);
            meStorage.cache.markAsDirty();
        }
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.cm;
    }

    public double getStoredPower() {
        return this.storedPower;
    }

    private void setStoredPower(double storedPower) {
        if (this.storedPower == storedPower) {
            return;
        }
        this.storedPower = storedPower;
        if (level != null) {
            level.blockEntityChanged(getBlockPos());
        }
    }

    public MEStorage getMEStorage() {
        return meStorage;
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> capability, @Nullable Direction facing) {
        // Automation may keep the same handler across output mode changes.
        if (capability == ForgeCapabilities.ITEM_HANDLER) {
            return LazyOptional.of(externalInv::toItemHandler).cast();
        } else if (capability == ForgeCapabilities.FLUID_HANDLER) {
            return LazyOptional.of(() -> fluidHandler).cast();
        } else if (capability == Capabilities.STORAGE) {
            return LazyOptional.of(() -> meStorage).cast();
        }
        return super.getCapability(capability, facing);
    }

    private class CondenseItemHandler extends BaseInternalInventory {
        @Override
        public int size() {
            // We only expose the void slot
            return 1;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            // The void slot never has any content
            return ItemStack.EMPTY;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return insertPower(1, 1, true) > 0;
        }

        @Override
        public int getSlotLimit(int slot) {
            return (int) insertPower(Integer.MAX_VALUE, 1, true);
        }

        @Override
        public void setItemDirect(int slotIndex, ItemStack stack) {
            if (!stack.isEmpty()) {
                insertPower(stack.getCount(), 1, false);
            }
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            int count = stack.getCount();
            int accepted = (int) insertPower(count, 1, simulate);
            if (accepted == 0) {
                return stack;
            }
            return accepted == count ? ItemStack.EMPTY : stack.copyWithCount(count - accepted);
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * A fluid handler that exposes a 1 bucket tank that can only be filled, and - when filled - will add power to this
     * condenser.
     */
    private class FluidHandler implements IFluidTank, IFluidHandler {

        @Override
        public FluidStack getFluid() {
            return FluidStack.EMPTY;
        }

        @Override
        public int getFluidAmount() {
            return 0;
        }

        @Override
        public int getCapacity() {
            return output.isEmpty() ? Integer.MAX_VALUE : AEFluidKey.AMOUNT_BUCKET;
        }

        @Override
        public boolean isFluidValid(FluidStack stack) {
            return !stack.isEmpty() && insertPower(1, AEKeyTypes.FLUIDS.getAmountPerOperation(), true) > 0;
        }

        @Override
        public int fill(FluidStack resource, FluidAction action) {
            int amount = Math.min(resource.getAmount(), getCapacity());
            return (int) insertPower(amount, AEKeyTypes.FLUIDS.getAmountPerOperation(), action.simulate());
        }

        @Override
        public FluidStack drain(int maxDrain, FluidAction action) {
            return FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(FluidStack resource, FluidAction action) {
            return FluidStack.EMPTY;
        }

        @Override
        public int getTanks() {
            return 1;
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return FluidStack.EMPTY;
        }

        @Override
        public int getTankCapacity(int tank) {
            return tank == 0 ? getCapacity() : 0;
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return tank == 0 && isFluidValid(stack);
        }
    }
}

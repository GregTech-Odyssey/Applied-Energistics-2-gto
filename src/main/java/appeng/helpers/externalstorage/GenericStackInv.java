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

package appeng.helpers.externalstorage;

import java.util.Objects;

import com.google.common.base.Preconditions;

import org.jetbrains.annotations.Nullable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.objects.Reference2LongArrayMap;
import it.unimi.dsi.fastutil.objects.Reference2LongMap;

import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.behaviors.GenericSlotCapacities;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.*;
import appeng.api.storage.AEKeyFilter;
import appeng.api.storage.MEStorage;
import appeng.core.AELog;
import appeng.util.ConfigMenuInventory;

public class GenericStackInv implements GenericInternalInventory {
    protected final GenericStack[] stacks;
    @Nullable
    protected CompoundTag[] unresolvedTags;
    protected final Runnable listener;
    protected boolean suppressOnChange;
    protected boolean onChangeSuppressed;
    protected final Reference2LongMap<AEKeyType> capacities = new Reference2LongArrayMap<>();
    @org.jetbrains.annotations.Nullable
    protected AEKeyFilter filter;
    protected final Mode mode;
    protected Component description = Component.empty();
    protected final AvailableStacksCache cache;

    public enum Mode {
        CONFIG_TYPES,
        CONFIG_STACKS,
        STORAGE
    }

    public GenericStackInv(@Nullable Runnable listener, int size) {
        this(listener, Mode.STORAGE, size);
    }

    public GenericStackInv(@Nullable Runnable listener, Mode mode, int size) {
        this.stacks = new GenericStack[size];
        this.listener = listener;
        this.mode = mode;
        this.cache = new AvailableStacksCache(out -> {
            for (var stack : stacks) {
                if (stack != null) {
                    out.add(stack.what(), stack.amount());
                }
            }
        });
        this.cache.setTickUpdate(false);
    }

    protected void setFilter(@Nullable AEKeyFilter filter) {
        this.filter = filter;
    }

    @Nullable
    public AEKeyFilter getFilter() {
        return filter;
    }

    @Override
    public boolean isAllowed(AEKey what) {
        return filter == null || filter.matches(what);
    }

    public boolean isAllowed(@Nullable GenericStack stack) {
        return stack == null || isAllowed(stack.what());
    }

    @Override
    public int size() {
        return stacks.length;
    }

    public boolean isEmpty() {
        for (var stack : stacks) {
            if (stack != null) {
                return false;
            }
        }
        return true;
    }

    @Override
    @Nullable
    public GenericStack getStack(int slot) {
        return stacks[slot];
    }

    @Override
    @Nullable
    public AEKey getKey(int slot) {
        var stack = stacks[slot];
        return stack != null ? stack.what() : null;
    }

    @Override
    public long getAmount(int slot) {
        return stacks[slot] != null ? stacks[slot].amount() : 0;
    }

    @Override
    public void setStack(int slot, @Nullable GenericStack stack) {
        // Clamp to capacity
        if (stack != null && getMaxAmount(stack.what()) < stack.amount()) {
            stack = new GenericStack(stack.what(), getMaxAmount(stack.what()));
        }
        boolean clearedUnresolved = false;
        if (unresolvedTags != null && unresolvedTags[slot] != null) {
            unresolvedTags[slot] = null;
            clearedUnresolved = true;
        }
        if (clearedUnresolved || !Objects.equals(stacks[slot], stack)) {
            stacks[slot] = stack;
            onChange();
        }
    }

    public boolean hasUnresolvedStacks() {
        if (unresolvedTags == null) {
            return false;
        }
        for (var tag : unresolvedTags) {
            if (tag != null) {
                return true;
            }
        }
        return false;
    }

    public boolean isSlotUnresolved(int slot) {
        return unresolvedTags != null && unresolvedTags[slot] != null;
    }

    public void copySlotFrom(int slot, GenericStackInv from) {
        if (from.unresolvedTags != null && from.unresolvedTags[slot] != null) {
            var copy = from.unresolvedTags[slot].copy();
            boolean changed = stacks[slot] != null
                    || unresolvedTags == null
                    || !Objects.equals(unresolvedTags[slot], copy);
            stacks[slot] = null;
            if (unresolvedTags == null) {
                unresolvedTags = new CompoundTag[stacks.length];
            }
            unresolvedTags[slot] = copy;
            if (changed) {
                onChange();
            }
        } else {
            setStack(slot, from.getStack(slot));
        }
    }

    @Override
    public long insert(int slot, AEKey what, long amount, Actionable mode) {
        if (!canInsert() || !isAllowed(what) || isSlotUnresolved(slot)) {
            return 0;
        }

        var currentWhat = getKey(slot);
        var currentAmount = getAmount(slot);
        if (currentWhat == null || currentWhat == what) {
            var toInsert = Math.min(amount, getMaxAmount(what) - currentAmount);
            if (toInsert > 0) {
                var newAmount = currentAmount + toInsert;
                if (mode == Actionable.MODULATE) {
                    setStack(slot, new GenericStack(what, newAmount));
                    // Ensure setStack didn't screw us over
                    newAmount = getAmount(slot);
                }
                return newAmount - currentAmount;
            }
        }
        return 0;
    }

    @Override
    public long extract(int slot, AEKey what, long amount, Actionable mode) {
        var currentWhat = getKey(slot);
        if (!canExtract() || currentWhat == null || currentWhat != what) {
            // Can't extract from empty slot or mismatched type
            return 0;
        }

        var currentAmount = getAmount(slot);
        var canExtract = Math.min(currentAmount, amount);

        if (canExtract > 0) {
            if (mode == Actionable.MODULATE) {
                var newAmount = currentAmount - canExtract;
                if (newAmount <= 0) {
                    setStack(slot, null);
                } else {
                    setStack(slot, new GenericStack(what, newAmount));
                }
                // Ensure setStack didn't screw us over
                var reallyExtracted = Math.max(0, currentAmount - getAmount(slot));
                if (reallyExtracted != canExtract) {
                    AELog.warn(
                            "GenericStackInv simulation/modulation extraction mismatch: canExtract=%d, reallyExtracted=%d",
                            canExtract, reallyExtracted);
                    canExtract = reallyExtracted;
                }
            }
        }
        return canExtract;
    }

    @Override
    public long getCapacity(AEKeyType space) {
        return capacities.getOrDefault(space, Long.MAX_VALUE);
    }

    @Override
    public boolean canInsert() {
        return true;
    }

    @Override
    public boolean canExtract() {
        return true;
    }

    public void setCapacity(AEKeyType space, long capacity) {
        this.capacities.put(space, capacity);
    }

    public void useRegisteredCapacities() {
        for (var entry : GenericSlotCapacities.getMap().entrySet()) {
            setCapacity(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public long getMaxAmount(AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            return Math.min(itemKey.getMaxStackSize(), getCapacity(key.getType()));
        }
        return getCapacity(key.getType());
    }

    @Override
    public final void onChange() {
        if (!suppressOnChange) {
            notifyListener();
        } else {
            onChangeSuppressed = true;
        }
        cache.markAsDirty();
    }

    protected void notifyListener() {
        if (listener != null) {
            listener.run();
        }
    }

    public ListTag writeToTag() {
        ListTag tag = new ListTag();

        for (int i = 0; i < stacks.length; i++) {
            var stack = stacks[i];
            if (stack != null) {
                tag.add(GenericStack.writeTag(stack));
            } else if (unresolvedTags != null && unresolvedTags[i] != null) {
                tag.add(unresolvedTags[i].copy());
            } else {
                tag.add(new CompoundTag());
            }
        }

        // Strip out trailing nulls
        for (int i = tag.size() - 1; i >= 0; i--) {
            if (tag.getCompound(i).isEmpty()) {
                tag.remove(i);
            } else {
                break;
            }
        }

        return tag;
    }

    public void writeToChildTag(CompoundTag tag, String name) {
        boolean isEmpty = true;
        for (int i = 0; i < stacks.length; i++) {
            if (stacks[i] != null || (unresolvedTags != null && unresolvedTags[i] != null)) {
                isEmpty = false;
                break;
            }
        }

        if (!isEmpty) {
            tag.put(name, writeToTag());
        } else {
            tag.remove(name);
        }
    }

    public void readFromTag(ListTag tag) {
        boolean changed = false;
        for (int i = 0; i < Math.min(size(), tag.size()); ++i) {
            var entry = tag.getCompound(i);
            if (entry.isEmpty()) {
                if (stacks[i] != null) {
                    stacks[i] = null;
                    changed = true;
                }
                if (unresolvedTags != null && unresolvedTags[i] != null) {
                    unresolvedTags[i] = null;
                    changed = true;
                }
                continue;
            }
            var stack = GenericStack.readTag(entry);
            if (stack != null) {
                if (!Objects.equals(stack, stacks[i])) {
                    stacks[i] = stack;
                    changed = true;
                }
                if (unresolvedTags != null && unresolvedTags[i] != null) {
                    unresolvedTags[i] = null;
                    changed = true;
                }
            } else {
                if (stacks[i] != null) {
                    stacks[i] = null;
                    changed = true;
                }
                if (unresolvedTags == null) {
                    unresolvedTags = new CompoundTag[stacks.length];
                }
                if (!Objects.equals(unresolvedTags[i], entry)) {
                    unresolvedTags[i] = entry.copy();
                    changed = true;
                }
            }
        }
        // Ensure any of the remaining slots are cleared
        for (int i = tag.size(); i < size(); i++) {
            if (stacks[i] != null) {
                stacks[i] = null;
                changed = true;
            }
            if (unresolvedTags != null && unresolvedTags[i] != null) {
                unresolvedTags[i] = null;
                changed = true;
            }
        }

        if (changed) {
            onChange();
        }
    }

    /**
     * Convenience method to clear the inventory, by setting all slots to null. Triggers only a single change
     * notification at the end.
     */
    public void clear() {
        boolean changed = false;
        for (int i = 0; i < stacks.length; i++) {
            changed |= stacks[i] != null;
            stacks[i] = null;
            if (unresolvedTags != null && unresolvedTags[i] != null) {
                unresolvedTags[i] = null;
                changed = true;
            }
        }
        unresolvedTags = null;
        if (changed) {
            onChange();
        }
    }

    public void readFromChildTag(CompoundTag tag, String name) {
        if (tag.contains(name, Tag.TAG_LIST)) {
            readFromTag(tag.getList(name, Tag.TAG_COMPOUND));
        } else {
            clear();
        }
    }

    /**
     * Begin a section where change notifications are supressed until {@link #endBatch()} is called. If a change after
     * calling this method would cause a notification to occur, a <strong>single</strong> change notification will occur
     * upon calling {@link #endBatch()} instead.
     */
    @Override
    public void beginBatch() {
        Preconditions.checkState(!suppressOnChange, "beginBatch was called without endBatch");
        suppressOnChange = true;
    }

    /**
     * Ends a batch that was begun by calling {@link #beginBatch()} and triggers a pending change notification.
     */
    @Override
    public void endBatch() {
        Preconditions.checkState(suppressOnChange, "endBatch was called without beginBatch");
        suppressOnChange = false;
        if (onChangeSuppressed) {
            onChangeSuppressed = false;
            onChange();
        }
    }

    /**
     * Ends a batch that was begun by calling {@link #beginBatch()} and drops the change notification.
     */
    @Override
    public void endBatchSuppressed() {
        Preconditions.checkState(suppressOnChange, "endBatch was called without beginBatch");
        suppressOnChange = false;
        onChangeSuppressed = false;
    }

    public Mode getMode() {
        return mode;
    }

    /**
     * Creates a wrapper around this config inventory for use with {@link appeng.menu.slot.FakeSlot} in menus.
     */
    public ConfigMenuInventory createMenuWrapper() {
        return new ConfigMenuInventory(this);
    }

    @Override
    public boolean supportsKeyType(AEKeyType<?> type) {
        return true;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (!isAllowed(what)) {
            return 0;
        }

        // For type configs it makes no sense to try and spread the insert across multiple slots, so we use specific
        // logic here to just shove it into the first potential slot
        if (this.mode == Mode.CONFIG_TYPES) {
            int freeSlot = -1;
            for (int i = 0, len = stacks.length; i < len; i++) {
                var key = getKey(i);
                if (key == what) {
                    return 0;
                } else if (key == null && freeSlot == -1 && !isSlotUnresolved(i)) {
                    freeSlot = i;
                }
            }
            if (freeSlot != -1 && mode == Actionable.MODULATE) {
                setStack(freeSlot, new GenericStack(what, 0));
            }
            return 0;
        }

        var inserted = 0L;
        for (int i = 0, len = stacks.length; i < len && inserted < amount; i++) {
            inserted += insert(i, what, amount - inserted, mode);
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        var extracted = 0L;
        for (int i = 0, len = stacks.length; i < len && extracted < amount; i++) {
            extracted += extract(i, what, amount - extracted, mode);
        }
        return extracted;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        out.addAll(cache.getAvailableStacksCache());
    }

    @Override
    public boolean forEachKey(KeyVisitor visitor) {
        return cache.getAvailableStacksCache().forEachKey(visitor);
    }

    @Override
    public KeyCounter getAvailableStacks() {
        return cache.getAvailableStacksCache();
    }

    @Override
    public Component getDescription() {
        return description;
    }

    /**
     * Changes how this generic stack inventory is reported to outside sources when used as an {@link MEStorage}.
     */
    public void setDescription(Component description) {
        this.description = description;
    }
}

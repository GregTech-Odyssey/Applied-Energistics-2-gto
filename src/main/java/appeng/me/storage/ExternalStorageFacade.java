package appeng.me.storage;

import java.util.Set;

import javax.annotation.Nullable;

import com.google.common.primitives.Ints;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;

import it.unimi.dsi.fastutil.ints.IntArrayList;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.*;
import appeng.api.storage.KeyTypedStorage;
import appeng.api.storage.MEStorage;
import appeng.core.AELog;
import appeng.core.localization.GuiText;
import appeng.hooks.IAEItem;

/**
 * Adapts external platform storage to behave like an {@link MEStorage}.
 */
public abstract class ExternalStorageFacade implements KeyTypedStorage {

    @Nullable
    private Runnable changeListener;
    protected boolean extractableOnly;

    public void setChangeListener(@Nullable Runnable listener) {
        this.changeListener = listener;
    }

    public void setBlockEntity(@Nullable BlockEntity blockEntity) {

    }

    public abstract int getSlots();

    @Nullable
    public abstract GenericStack getStackInSlot(int slot);

    public abstract AEKeyType getKeyType();

    void notifyChange() {
        if (this.changeListener != null) {
            this.changeListener.run();
        }
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        var inserted = insertExternal(what, Ints.saturatedCast(amount), mode);
        if (inserted > 0 && mode == Actionable.MODULATE) {
            if (this.changeListener != null) {
                this.changeListener.run();
            }
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        var extracted = extractExternal(what, Ints.saturatedCast(amount), mode);
        if (extracted > 0 && mode == Actionable.MODULATE) {
            if (this.changeListener != null) {
                this.changeListener.run();
            }
        }
        return extracted;
    }

    @Override
    public Component getDescription() {
        return GuiText.ExternalStorage.text(getKeyType().getDescription());
    }

    @Override
    public final boolean supportsKeyType(AEKeyType type) {
        return type == getKeyType();
    }

    @Nullable
    @Override
    public final MEStorage forKeyType(AEKeyType type) {
        return type == getKeyType() ? this : null;
    }

    @Override
    public final boolean containsAny(Set<AEKey> primaryKeys) {
        return containsAnyFuzzy(primaryKeys);
    }

    @Override
    public abstract boolean isEmpty();

    protected abstract int insertExternal(AEKey what, int amount, Actionable mode);

    protected abstract int extractExternal(AEKey what, int amount, Actionable mode);

    public abstract boolean containsAnyFuzzy(Set<AEKey> keys);

    public static ExternalStorageFacade of(IFluidHandler handler) {
        if (handler instanceof DirectKeyHandler directKeyHandler) {
            return new DirectKeyFacade(directKeyHandler, AEKeyTypes.FLUIDS);
        }
        return handler instanceof MEStorageFluidHandler meStorageFluidHandler
                ? new FluidHandlerMEFacade(meStorageFluidHandler)
                : new FluidHandlerFacade(handler);
    }

    public static ExternalStorageFacade of(IItemHandler handler) {
        if (handler instanceof DirectKeyHandler directKeyHandler) {
            return new DirectKeyFacade(directKeyHandler, AEKeyTypes.ITEMS);
        }
        return handler instanceof MEStorageItemHandler meStorageItemHandler
                ? new ItemHandlerMEFacade(meStorageItemHandler)
                : new ItemHandlerFacade(handler);
    }

    public void setExtractableOnly(boolean extractableOnly) {
        this.extractableOnly = extractableOnly;
    }

    public interface DirectKeyHandler {

        default int operationTime() {
            var time = 1;
            boolean isDirectKey = this.isDirectKey();
            for (int i = 0, s = this.getKeySlots(); i < s; i++) {
                if (this.getAmountInSlot(i) > 0) {
                    if (isDirectKey) {
                        time++;
                    } else {
                        var key = this.getKeyInSlot(i);
                        var tag = key == null ? null : key.getTag();
                        time += tag == null ? 2 : 3 + size(tag);
                    }
                }
            }
            return Math.max(time, getKeySlots() / 8);
        }

        private static int size(Tag tag) {
            var size = 1;
            if (tag instanceof CompoundTag compoundTag) {
                for (var t : compoundTag.tags.entrySet()) {
                    size += size(t.getValue()) + 1;
                }
                return Math.max(1, size / 2);
            } else if (tag instanceof ListTag listTag) {
                for (var t : listTag) {
                    size += size(t);
                }
                return Math.max(1, size / 2);
            }
            return 1;
        }

        int getKeySlots();

        boolean isDirectKey();

        @Nullable
        AEKey getKeyInSlot(int slot);

        long getAmountInSlot(int slot);

        long insertKey(AEKey what, long amount, Actionable mode);

        long extractKey(AEKey what, long amount, Actionable mode);
    }

    private static final class DirectKeyFacade extends ExternalStorageFacade {

        private final DirectKeyHandler handler;
        private final AEKeyType keyType;

        private DirectKeyFacade(DirectKeyHandler handler, AEKeyType keyType) {
            this.handler = handler;
            this.keyType = keyType;
        }

        @Override
        public int operationTime() {
            return handler.operationTime();
        }

        @Override
        public int getSlots() {
            return handler.getKeySlots();
        }

        @Nullable
        @Override
        public GenericStack getStackInSlot(int slot) {
            var handler = this.handler;
            var amount = handler.getAmountInSlot(slot);
            return amount > 0 ? new GenericStack(handler.getKeyInSlot(slot), amount) : null;
        }

        @Override
        public AEKeyType getKeyType() {
            return keyType;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
            if (amount <= 0) {
                return 0;
            }
            var inserted = handler.insertKey(what, amount, mode);
            if (inserted > 0 && mode == Actionable.MODULATE) {
                notifyChange();
            }
            return inserted;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
            if (amount <= 0) {
                return 0;
            }
            var extracted = handler.extractKey(what, amount, mode);
            if (extracted > 0 && mode == Actionable.MODULATE) {
                notifyChange();
            }
            return extracted;
        }

        @Override
        protected int insertExternal(AEKey what, int amount, Actionable mode) {
            return (int) insert(what, amount, mode, null);
        }

        @Override
        protected int extractExternal(AEKey what, int amount, Actionable mode) {
            return (int) extract(what, amount, mode, null);
        }

        @Override
        public boolean containsAnyFuzzy(Set<AEKey> keys) {
            var handler = this.handler;
            var slots = handler.getKeySlots();
            for (int i = 0; i < slots; i++) {
                if (handler.getAmountInSlot(i) > 0 && keys.contains(handler.getKeyInSlot(i).dropSecondary())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean isEmpty() {
            var handler = this.handler;
            var slots = handler.getKeySlots();
            for (int i = 0; i < slots; i++) {
                if (handler.getAmountInSlot(i) > 0) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            getAvailableStacks(out, extractableOnly);
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor) {
            return forEachKey(visitor, extractableOnly);
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor, boolean extractableOnly) {
            var handler = this.handler;
            var slots = handler.getKeySlots();
            for (int i = 0; i < slots; i++) {
                var amount = handler.getAmountInSlot(i);
                if (amount <= 0) {
                    continue;
                }
                var key = handler.getKeyInSlot(i);
                if (extractableOnly && handler.extractKey(key, 1, Actionable.SIMULATE) <= 0) {
                    continue;
                }
                if (visitor.visit(key, amount)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void getAvailableStacks(KeyCounter out, boolean extractableOnly) {
            var handler = this.handler;
            var slots = handler.getKeySlots();
            for (int i = 0; i < slots; i++) {
                var amount = handler.getAmountInSlot(i);
                if (amount <= 0) {
                    continue;
                }
                var key = handler.getKeyInSlot(i);
                if (extractableOnly && handler.extractKey(key, 1, Actionable.SIMULATE) <= 0) {
                    continue;
                }
                out.add(key, amount);
            }
        }
    }

    public interface MEStorageItemHandler {
        int insertExternal(AEItemKey what, int amount, Actionable mode);

        int extractExternal(AEItemKey what, int amount, Actionable mode);

    }

    public interface MEStorageFluidHandler {
        int insertExternal(AEFluidKey what, int amount, Actionable mode);

        int extractExternal(AEFluidKey what, int amount, Actionable mode);

    }

    private final static class ItemHandlerMEFacade extends ItemHandlerFacade {

        private final MEStorageItemHandler storageHandler;

        public ItemHandlerMEFacade(MEStorageItemHandler handler) {
            super((IItemHandler) handler);
            this.storageHandler = handler;
        }

        @Override
        public int insertExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEItemKey itemKey)) {
                return 0;
            }
            return storageHandler.insertExternal(itemKey, amount, mode);
        }

        @Override
        public int extractExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEItemKey itemKey)) {
                return 0;
            }
            return storageHandler.extractExternal(itemKey, amount, mode);
        }
    }

    private static class ItemHandlerFacade extends ExternalStorageFacade {
        private static final int INDEX_MIN_SLOTS = 9;

        private final IItemHandler handler;
        @Nullable
        private AEKeyObjectMap<AEItemKey, IntArrayList> activeSlots;
        @Nullable
        private AEKeyObjectMap<AEItemKey, IntArrayList> rebuildSlots;
        private boolean indexValid;
        private int lastObservedSlot = -1;

        public ItemHandlerFacade(IItemHandler handler) {
            this.handler = handler;
        }

        @Override
        public int operationTime() {
            var time = 0;
            for (int i = 0, s = handler.getSlots(); i < s; i++) {
                var stack = handler.getStackInSlot(i);
                if (!stack.isEmpty())
                    time += stack.hasTag() ? 8 : 2;
            }
            return time;
        }

        @Override
        public final int getSlots() {
            return handler.getSlots();
        }

        @Nullable
        @Override
        public final GenericStack getStackInSlot(int slot) {
            var stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                this.lastObservedSlot = slot;
            }
            return GenericStack.fromItemStack(stack);
        }

        @Override
        public final AEKeyType getKeyType() {
            return AEKeyTypes.ITEMS;
        }

        @Override
        public int insertExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEItemKey itemKey)) {
                return 0;
            }

            ItemStack orgInput = itemKey.toStack(amount);
            ItemStack remaining = orgInput;

            var handler = this.handler;
            int slotCount = handler.getSlots();
            boolean simulate = mode == Actionable.SIMULATE;

            // This uses a brute force approach and tries to jam it in every slot the inventory exposes.
            for (int i = 0; i < slotCount && !remaining.isEmpty(); i++) {
                remaining = handler.insertItem(i, remaining, simulate);
            }

            // At this point, we still have some items left...
            if (remaining == orgInput) {
                // The stack remained unmodified, target inventory is full
                return 0;
            }

            int inserted = amount - remaining.getCount();
            if (!simulate && inserted > 0) {
                this.indexValid = false;
            }
            return inserted;
        }

        @Override
        public int extractExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEItemKey itemKey) || amount <= 0) {
                return 0;
            }

            var handler = this.handler;
            int slotCount = handler.getSlots();
            if (slotCount <= 0) {
                return 0;
            }

            int totalExtracted = 0;
            int observed = this.lastObservedSlot;
            if (observed >= 0 && observed < slotCount) {
                int extracted = extractFromHandler(handler, observed, itemKey, amount, mode);
                totalExtracted += extracted;
                if (totalExtracted == amount) {
                    if (mode == Actionable.MODULATE) {
                        this.indexValid = false;
                    }
                    return totalExtracted;
                }
            }

            var index = this.indexValid ? this.activeSlots : null;
            if (index != null) {
                var candidates = index.get(itemKey);
                if (candidates != null) {
                    for (int i = 0, n = candidates.size(); i < n; i++) {
                        int slot = candidates.getInt(i);
                        if (slot == observed || slot < 0 || slot >= slotCount) {
                            continue;
                        }
                        int extracted = extractFromHandler(handler, slot, itemKey, amount - totalExtracted, mode);
                        totalExtracted += extracted;
                        if (totalExtracted == amount) {
                            if (mode == Actionable.MODULATE) {
                                this.indexValid = false;
                            }
                            return totalExtracted;
                        }
                    }
                }
                if (mode == Actionable.MODULATE) {
                    // MODULATE can safely scan remaining slots to top up anything inserted after last index rebuild.
                    for (int i = 0; i < slotCount; i++) {
                        int extracted = extractFromHandler(handler, i, itemKey, amount - totalExtracted, mode);
                        totalExtracted += extracted;
                        if (totalExtracted == amount) {
                            break;
                        }
                    }
                    if (totalExtracted > 0) {
                        this.indexValid = false;
                    }
                    return totalExtracted;
                }
                // SIMULATE must not add candidate totals to a full scan (would double-count candidate slots).
                totalExtracted = 0;
            } else if (mode == Actionable.SIMULATE && totalExtracted > 0) {
                // SIMULATE fallback: restart from 0 so observed slot is not counted twice.
                totalExtracted = 0;
            }

            for (int i = 0; i < slotCount; i++) {
                int extracted = extractFromHandler(handler, i, itemKey, amount - totalExtracted, mode);
                totalExtracted += extracted;

                // Done?
                if (amount == totalExtracted) {
                    break;
                }
            }

            if (mode == Actionable.MODULATE && totalExtracted > 0) {
                this.indexValid = false;
            }
            return totalExtracted;
        }

        /**
         * Extracts as much as possible from a single slot of an item handler, ignoring the usual max stack size
         * restriction.
         */
        private static int extractFromHandler(IItemHandler handler, int slot, AEItemKey itemKey, int maxExtract,
                Actionable actionable) {
            ItemStack stackInInventorySlot = handler.getStackInSlot(slot);
            if (!itemKey.matches(stackInInventorySlot)) {
                return 0;
            }

            return switch (actionable) {
                case SIMULATE -> {
                    // Query amount before the stack potentially gets modified
                    int amountInSlot = stackInInventorySlot.getCount();

                    int extracted = wrapHandlerExtract(handler, slot, maxExtract, true);
                    // Heuristic for simulation: looping in case of simulations is pointless, since the state of the
                    // underlying inventory does not change after a simulated extraction. To still support
                    // inventories that report stacks that are larger than maxStackSize, we use this heuristic
                    if (extracted == itemKey.getMaxStackSize() && maxExtract > itemKey.getMaxStackSize()
                            && amountInSlot > itemKey.getMaxStackSize()) {
                        yield Math.min(amountInSlot, maxExtract);
                    } else {
                        yield extracted;
                    }
                }
                case MODULATE -> {
                    // We have to loop here because according to the docs, the handler shouldn't return a stack with
                    // size > maxSize, even if we request more. So even if it returns a valid stack, it might have more
                    // stuff.
                    int totalExtracted = 0;
                    while (true) {
                        int extracted = wrapHandlerExtract(handler, slot, maxExtract - totalExtracted, false);
                        if (extracted > 0) {
                            totalExtracted += extracted;
                            if (!itemKey.matches(handler.getStackInSlot(slot))) {
                                break;
                            }
                        } else {
                            break;
                        }
                    }
                    yield totalExtracted;
                }
            };
        }

        /**
         * Guards {@link IItemHandler#extractItem(int, int, boolean)} to make sure that we don't extract more than
         * requested.
         */
        private static int wrapHandlerExtract(IItemHandler handler, int slot, int maxExtract, boolean simulate) {
            int extracted = handler.extractItem(slot, maxExtract, simulate).getCount();
            if (extracted > maxExtract) {
                // Something broke. It should never return more than we requested...
                // We're going to silently eat the remainder
                AELog.warn(
                        "Mod that provided item handler %s is broken. Returned %d items while only requesting %d.",
                        handler.getClass().getName(), extracted, maxExtract);
                return maxExtract;
            } else {
                return extracted;
            }
        }

        @Override
        public final boolean isEmpty() {
            var handler = this.handler;
            var slots = handler.getSlots();
            for (int i = 0; i < slots; i++) {
                if (!handler.getStackInSlot(i).isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public final boolean containsAnyFuzzy(Set<AEKey> keys) {
            var handler = this.handler;
            var slots = handler.getSlots();
            for (int i = 0; i < slots; i++) {
                var stack = handler.getStackInSlot(i);
                var item = stack.getItem();
                if (item == Items.AIR)
                    continue;
                if (keys.contains(((IAEItem) item).ae2$getAEKey()))
                    return true;
            }
            return false;
        }

        @Override
        public final void getAvailableStacks(KeyCounter out) {
            getAvailableStacks(out, this.extractableOnly);
        }

        @Override
        public void getAvailableStacks(KeyCounter out, boolean extractableOnly) {
            var handler = this.handler;
            var slots = handler.getSlots();
            boolean buildIndex = slots >= INDEX_MIN_SLOTS;
            AEKeyObjectMap<AEItemKey, IntArrayList> target = null;
            if (buildIndex) {
                target = this.rebuildSlots;
                if (target == null) {
                    target = this.rebuildSlots = new AEKeyObjectMap<>();
                } else {
                    for (var it = target.reference2ObjectEntrySet().fastIterator(); it.hasNext();) {
                        it.next().getValue().clear();
                    }
                }
            }
            for (int i = 0; i < slots; i++) {
                var stack = handler.getStackInSlot(i);
                var count = stack.getCount();
                if (count < 1)
                    continue;
                if (extractableOnly && handler.extractItem(i, 1, true).isEmpty())
                    continue;
                var key = AEItemKey.of(stack);
                out.add(key, count);
                if (target != null) {
                    var list = target.get(key);
                    if (list == null) {
                        list = new IntArrayList(2);
                        target.put(key, list);
                    }
                    list.add(i);
                }
            }
            if (target != null) {
                for (var it = target.reference2ObjectEntrySet().fastIterator(); it.hasNext();) {
                    if (it.next().getValue().isEmpty()) {
                        it.remove();
                    }
                }
                var previousActive = this.activeSlots;
                this.activeSlots = target;
                this.rebuildSlots = previousActive;
                this.indexValid = true;
            } else {
                this.indexValid = false;
            }
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor) {
            return forEachKey(visitor, this.extractableOnly);
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor, boolean extractableOnly) {
            var handler = this.handler;
            var slots = handler.getSlots();
            for (int i = 0; i < slots; i++) {
                var stack = handler.getStackInSlot(i);
                var count = stack.getCount();
                if (count < 1)
                    continue;
                if (extractableOnly && handler.extractItem(i, 1, true).isEmpty())
                    continue;
                if (visitor.visit(AEItemKey.of(stack), count)) {
                    return true;
                }
            }
            return false;
        }
    }

    private final static class FluidHandlerMEFacade extends FluidHandlerFacade {

        private final MEStorageFluidHandler storageHandler;

        public FluidHandlerMEFacade(MEStorageFluidHandler handler) {
            super((IFluidHandler) handler);
            this.storageHandler = handler;
        }

        @Override
        public int insertExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEFluidKey fluidKey)) {
                return 0;
            }
            return storageHandler.insertExternal(fluidKey, amount, mode);
        }

        @Override
        public int extractExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEFluidKey fluidKey)) {
                return 0;
            }
            return storageHandler.extractExternal(fluidKey, amount, mode);
        }
    }

    private static class FluidHandlerFacade extends ExternalStorageFacade {
        private final IFluidHandler handler;

        public FluidHandlerFacade(IFluidHandler handler) {
            this.handler = handler;
        }

        @Override
        public int operationTime() {
            var time = 0;
            for (int i = 0, s = handler.getTanks(); i < s; i++) {
                var stack = handler.getFluidInTank(i);
                if (!stack.isEmpty())
                    time += stack.hasTag() ? 8 : 2;
            }
            return time;
        }

        @Override
        public final int getSlots() {
            return handler.getTanks();
        }

        @Nullable
        @Override
        public final GenericStack getStackInSlot(int slot) {
            return GenericStack.fromFluidStack(handler.getFluidInTank(slot));
        }

        @Override
        public final AEKeyType getKeyType() {
            return AEKeyTypes.FLUIDS;
        }

        @Override
        protected int insertExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEFluidKey fluidKey)) {
                return 0;
            }

            return handler.fill(fluidKey.toStack(amount), mode.getFluidAction());
        }

        @Override
        public int extractExternal(AEKey what, int amount, Actionable mode) {
            if (!(what instanceof AEFluidKey fluidKey)) {
                return 0;
            }

            var fluidStack = fluidKey.toStack(amount);

            // Drain the fluid from the tank
            FluidStack gathered = handler.drain(fluidStack, mode.getFluidAction());
            if (gathered.isEmpty()) {
                // If nothing was pulled from the tank, return null
                return 0;
            }

            return gathered.getAmount();
        }

        @Override
        public final boolean isEmpty() {
            var handler = this.handler;
            var tanks = handler.getTanks();
            for (int i = 0; i < tanks; i++) {
                if (!handler.getFluidInTank(i).isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public final boolean containsAnyFuzzy(Set<AEKey> keys) {
            var tanks = handler.getTanks();
            for (int i = 0; i < tanks; i++) {
                var stack = handler.getFluidInTank(i);
                var fluid = stack.getFluid();
                if (fluid == Fluids.EMPTY)
                    continue;
                if (keys.contains(AEFluidKey.of(fluid)))
                    return true;
            }
            return false;
        }

        @Override
        public final void getAvailableStacks(KeyCounter out) {
            getAvailableStacks(out, this.extractableOnly);
        }

        @Override
        public void getAvailableStacks(KeyCounter out, boolean extractableOnly) {
            var handler = this.handler;
            var tanks = handler.getTanks();
            for (int i = 0; i < tanks; i++) {
                var stack = handler.getFluidInTank(i);
                var amount = stack.getAmount();
                if (amount < 1)
                    continue;
                if (extractableOnly
                        && handler.drain(new FluidStack(stack, 1), IFluidHandler.FluidAction.SIMULATE).isEmpty())
                    continue;
                out.add(AEFluidKey.of(stack), amount);
            }
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor) {
            return forEachKey(visitor, this.extractableOnly);
        }

        @Override
        public boolean forEachKey(KeyVisitor visitor, boolean extractableOnly) {
            var handler = this.handler;
            var slots = handler.getTanks();
            for (int i = 0; i < slots; i++) {
                var stack = handler.getFluidInTank(i);
                var count = stack.getAmount();
                if (count < 1)
                    continue;
                if (extractableOnly
                        && handler.drain(new FluidStack(stack, 1), IFluidHandler.FluidAction.SIMULATE).isEmpty())
                    continue;
                if (visitor.visit(AEFluidKey.of(stack), count)) {
                    return true;
                }
            }
            return false;
        }
    }
}

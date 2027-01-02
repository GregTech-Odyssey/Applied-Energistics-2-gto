package com.almostreliable.merequester.requester;

import static com.almostreliable.merequester.Utils.f;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.almostreliable.merequester.network.RequesterSyncPacket;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.platform.TagSerializable;
import com.almostreliable.merequester.requester.abstraction.RequestHost;
import com.almostreliable.merequester.requester.status.RequestStatus;
import com.google.common.primitives.Ints;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.config.Actionable;
import appeng.api.inventories.InternalInventory;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.helpers.externalstorage.GenericStackInv;

/**
 * Uses the same approach as {@link GenericStackInv} to track items and fluids.
 * <p>
 * Automatically provides a menu wrapper by implementing {@link InternalInventory}.
 */
@SuppressWarnings("UnstableApiUsage")
public class Requests implements GenericInternalInventory, InternalInventory, TagSerializable<CompoundTag> {

    // if null, the inventory is client-side and doesn't need saving
    @Nullable
    private final RequestHost host;
    private final Request[] requests;
    private final int size;
    private long revision;

    public long revision() {
        return revision;
    }

    public Requests(@Nullable RequestHost host) {
        this.host = host;
        this.size = Platform.getRequestLimit();
        requests = new Request[size];
        for (var i = 0; i < requests.length; i++) {
            requests[i] = new Request(i);
        }
    }

    public Requests() {
        this(null);
    }

    public Request get(int index) {
        return requests[index];
    }

    @Override
    public int size() {
        return size;
    }

    @Nullable
    @Override
    public GenericStack getStack(int index) {
        return get(index).toGenericStack();
    }

    @Nullable
    @Override
    public AEKey getKey(int index) {
        return get(index).getKey();
    }

    @Override
    public long getAmount(int index) {
        return get(index).getAmount();
    }

    @Override
    public long getMaxAmount(AEKey key) {
        return 1;
    }

    @Override
    public long getCapacity(AEKeyType keyType) {
        return 1;
    }

    @Override
    public boolean canInsert() {
        return true;
    }

    @Override
    public boolean canExtract() {
        return false;
    }

    @Override
    public void setStack(int index, @Nullable GenericStack stack) {
        if (!isLocked(index))
            get(index).updateKey(stack);
    }

    private boolean isLocked(int index) {
        // A menu edit can arrive after the server has already submitted the job.
        return host instanceof RequesterBlockEntity requester && requester.isRequestLocked(index);
    }

    @Override
    public boolean isEmpty() {
        return GenericInternalInventory.super.isEmpty();
    }

    @Override
    public boolean supportsKeyType(AEKeyType<?> type) {
        return true;
    }

    @Override
    public boolean isAllowed(AEKey key) {
        return true;
    }

    @Override
    public long insert(int index, AEKey key, long amount, Actionable mode) {
        if (isLocked(index))
            return 0;
        if (mode == Actionable.SIMULATE)
            return amount;
        if (host == null || host.isClientSide()) {
            get(index).setClientKey(key, amount);
        } else {
            get(index).updateKey(new GenericStack(key, amount));
        }
        return amount;
    }

    @Override
    public long extract(int index, AEKey key, long amount, Actionable mode) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void onChange() {
        if (host != null)
            host.saveChanges();
    }

    @Override
    public CompoundTag serialize() {
        return serialize(true);
    }

    CompoundTag serialize(boolean includeStatus) {
        var tag = new CompoundTag();
        for (var i = 0; i < size(); i++) {
            tag.put(String.valueOf(i), includeStatus ? get(i).serialize() : get(i).serializeSettings());
        }
        return tag;
    }

    @Override
    public void deserialize(CompoundTag tag) {
        for (var i = 0; i < size(); i++) {
            get(i).deserialize(tag.getCompound(String.valueOf(i)));
        }
    }

    public int firstAvailableIndex() {
        for (var i = 0; i < size(); i++) {
            if (getKey(i) == null)
                return i;
        }
        return -1;
    }

    @Override
    public Component getDescription() {
        if (host == null)
            return Component.empty();
        return host.getTerminalName();
    }

    // <editor-fold defaultstate="collapsed" desc="Not required for requests.">
    @Override
    public void beginBatch() {
    }

    @Override
    public void endBatch() {
    }

    @Override
    public void endBatchSuppressed() {
    }
    // </editor-fold>

    // <editor-fold defaultstate="collapsed" desc="InternalInventory menu wrapper delegates.">
    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return stack.isEmpty() || convertToSuitableStack(stack) != null;
    }

    @Override
    public int getSlotLimit(int slot) {
        return 1;
    }

    @Override
    public ItemStack getStackInSlot(int slot) {
        var genericStack = getStack(slot);
        if (genericStack != null && genericStack.what() instanceof AEItemKey itemKey) {
            return itemKey.toStack();
        }
        return GenericStack.wrapInItemStack(genericStack);
    }

    @Override
    public void setItemDirect(int slot, @Nonnull ItemStack stack) {
        if (stack.isEmpty()) {
            setStack(slot, null);
        } else {
            var converted = convertToSuitableStack(stack);
            if (converted != null)
                setStack(slot, converted);
        }
    }

    @Nullable
    private GenericStack convertToSuitableStack(ItemStack stack) {
        if (stack.isEmpty())
            return null;

        var unwrappedStack = GenericStack.unwrapItemStack(stack);
        ItemStack returnStack = stack;
        if (unwrappedStack != null) {
            if (unwrappedStack.what() instanceof AEItemKey itemKey) {
                returnStack = itemKey.toStack(Math.max(1, Ints.saturatedCast(unwrappedStack.amount())));
            } else {
                return unwrappedStack;
            }
        }

        var itemKey = AEItemKey.of(returnStack);
        return itemKey != null ? new GenericStack(itemKey, returnStack.getCount()) : null;
    }
    // </editor-fold>

    public final class Request implements TagSerializable<CompoundTag> {

        // serialization IDs
        private static final String STATE_ID = "state";
        private static final String KEY_ID = "key";
        private static final String AMOUNT_ID = "amount";
        private static final String BATCH_ID = "batch";
        private static final String STATUS_ID = "status";

        private final int index;
        private long lastChange;

        public boolean changedAfter(long version) {
            return lastChange > version;
        }

        private void settingsChanged() {
            lastChange = ++revision;
            if (host instanceof RequesterBlockEntity requester) {
                requester.settingsChanged(index);
            }
        }

        private boolean state = true;
        @Nullable
        private AEKey key;
        private long amount;
        private long batch = 1;

        // this status is only relevant for the client
        // the actual request status is stored in the BlockEntity
        private RequestStatus clientStatus = RequestStatus.IDLE;

        private Request(int index) {
            this.index = index;
        }

        @Override
        public CompoundTag serialize() {
            var tag = serializeSettings();
            tag.putInt(STATUS_ID, clientStatus.ordinal());
            return tag;
        }

        private CompoundTag serializeSettings() {
            var tag = new CompoundTag();
            tag.putBoolean(STATE_ID, state);
            if (key != null)
                tag.put(KEY_ID, key.toTagGeneric());
            tag.putLong(AMOUNT_ID, amount);
            tag.putLong(BATCH_ID, batch);
            return tag;
        }

        @Override
        public void deserialize(CompoundTag tag) {
            readSettings(tag);
            clientStatus = RequestStatus.values()[tag.getInt(STATUS_ID)];
        }

        void readSettings(CompoundTag tag) {
            lastChange = ++revision;
            state = !tag.contains(STATE_ID) || tag.getBoolean(STATE_ID);
            key = tag.contains(KEY_ID) ? AEKey.fromTagGeneric(tag.getCompound(KEY_ID)) : null;
            amount = tag.getLong(AMOUNT_ID);
            batch = Math.max(1L, tag.getLong(BATCH_ID));
        }

        @OnlyIn(Dist.CLIENT)
        public void apply(RequesterSyncPacket.Slot slot) {
            state = slot.enabled();
            key = slot.key();
            amount = slot.amount();
            batch = slot.batch();
            clientStatus = slot.status();
        }

        public void updateState(boolean state) {
            if (this.state != state) {
                this.state = state;
                settingsChanged();
            }
        }

        public void updateAmount(long amount) {
            if (isLocked(index))
                return;
            if (key == null || amount <= 0) {
                resetSlot();
                return;
            }
            if (this.amount != amount) {
                this.amount = amount;
                settingsChanged();
            }
        }

        public void updateBatch(long batch) {
            if (key == null || isLocked(index))
                return;
            var oldBatch = this.batch;
            this.batch = Math.max(1L, batch);
            if (oldBatch != this.batch)
                settingsChanged();
        }

        @Override
        public String toString() {
            return f(
                    "Request[state={}, key={}, amount={}, batch={}, client_status={}]",
                    state, key == null ? "none" : key.getDisplayName(), amount, batch, clientStatus);
        }

        @Nullable
        private GenericStack toGenericStack() {
            if (key == null)
                return null;
            return new GenericStack(key, amount);
        }

        private void updateKey(@Nullable GenericStack stack) {
            if (stack == null) {
                if (key != null)
                    resetSlot();
                return;
            }
            if (key != null && key.matches(stack)) {
                if (amount != stack.amount())
                    updateAmount(stack.amount());
                return;
            }
            key = stack.what();
            amount = stack.amount();
            batch = stack.what().getAmountPerUnit();
            keyChanged();
        }

        private void setClientKey(AEKey key, long amount) {
            this.key = key;
            this.amount = amount;
        }

        private void keyChanged() {
            lastChange = ++revision;
            if (host != null)
                host.requestChanged(index);
        }

        private void resetSlot() {
            if (key == null && amount == 0)
                return;
            key = null;
            amount = 0;
            batch = 1;
            keyChanged();
        }

        public int getIndex() {
            return index;
        }

        public boolean getState() {
            return state;
        }

        @Nullable
        public AEKey getKey() {
            return key;
        }

        public long getAmount() {
            return amount;
        }

        public long getBatch() {
            return batch;
        }

        @OnlyIn(Dist.CLIENT)
        public RequestHost getRequesterReference() {
            assert host != null;
            return host;
        }

        public RequestStatus getClientStatus() {
            return clientStatus;
        }

        void setClientStatus(RequestStatus clientStatus) {
            this.clientStatus = clientStatus;
            lastChange = ++revision;
        }

        public boolean isRequesting() {
            return state && key != null;
        }
    }
}

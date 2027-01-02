package com.almostreliable.merequester.requester;

import java.util.List;

import javax.annotation.Nullable;

import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.platform.TagSerializable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.storage.IStorageWatcherNode;
import appeng.api.stacks.AEKey;

public class StorageManager implements IStorageWatcherNode, TagSerializable<CompoundTag> {

    private final RequesterBlockEntity host;
    private final Storage[] storages;
    @Nullable
    private IStackWatcher stackWatcher;

    StorageManager(RequesterBlockEntity host) {
        this.host = host;
        storages = new Storage[Platform.getRequestLimit()];
    }

    public Storage get(int slot) {
        if (storages[slot] == null) {
            storages[slot] = new Storage();
        }
        return storages[slot];
    }

    @Override
    public void updateWatcher(IStackWatcher newWatcher) {
        stackWatcher = newWatcher;
        refresh();
    }

    @Override
    public void onStackChange(AEKey key, long amount) {
        var requests = host.getRequests();
        boolean wake = false;
        for (var i = 0; i < storages.length; i++) {
            var request = requests.get(i);
            if (key.equals(request.getKey())) {
                wake |= request.isRequesting() && amount < request.getAmount()
                        && get(i).knownAmount >= request.getAmount();
                get(i).knownAmount = amount;
                get(i).pendingAmount = 0;
            }
        }
        if (wake)
            host.wake();
    }

    public long computeAmountToCraft(int slot) {
        var requests = host.getRequests();
        if (!requests.get(slot).isRequesting())
            return 0;

        var storage = get(slot);
        var key = requests.getKey(slot);
        long target = requests.getAmount(slot);
        if (storage.knownAmount < target - storage.pendingAmount
                && !host.getRequesterService().covered(key, target - Math.max(0, storage.knownAmount))) {
            return requests.get(slot).getBatch();
        }
        return 0;
    }

    public boolean stillNeeded(int slot) {
        // Watcher notifications are batched. Recheck the published inventory before committing.
        var request = host.getRequests().get(slot);
        var key = request.getKey();
        long available = host.getMainNodeGrid().getStorageService().getCachedInventory().get(key);
        return !host.getRequesterService().covered(key, request.getAmount() - available);
    }

    public void reserve(int slot, AEKey key, long amount) {
        var storage = get(slot);
        storage.reservedKey = key;
        storage.reservedAmount = amount;
        host.getRequesterService().reserve(key, amount);
    }

    public void release(int slot) {
        var storage = storages[slot];
        if (storage != null && storage.reservedKey != null) {
            host.getRequesterService().release(storage.reservedKey, storage.reservedAmount);
            storage.reservedKey = null;
            storage.reservedAmount = 0;
        }
    }

    public boolean finishLink(int slot) {
        var storage = get(slot);
        long buffered = storage.getBufferAmount();
        storage.setTotalAmount(buffered);
        // A canceled job can deliver only part of its output. Release the rest even if insertion is blocked.
        if (storage.reservedAmount != buffered || storage.reservedKey != storage.key) {
            release(slot);
            if (buffered > 0)
                reserve(slot, storage.key, buffered);
        }
        return buffered > 0;
    }

    public void exported(int slot, AEKey key, long inserted) {
        var storage = get(slot);
        release(slot);
        host.getRequesterService().exported(key, inserted);
        if (storage.bufferAmount > 0)
            reserve(slot, key, storage.bufferAmount);
    }

    void detach() {
        stackWatcher = null;
        for (int i = 0; i < storages.length; i++)
            release(i);
    }

    @Override
    public CompoundTag serialize() {
        var tag = new CompoundTag();
        for (var i = 0; i < storages.length; i++) {
            tag.put(String.valueOf(i), get(i).serialize());
        }
        return tag;
    }

    @Override
    public void deserialize(CompoundTag tag) {
        for (var i = 0; i < storages.length; i++) {
            get(i).deserialize(tag.getCompound(String.valueOf(i)));
        }
    }

    void addDrops(List<ItemStack> drops) {
        for (var storage : storages) {
            if (storage == null || storage.key == null)
                continue;
            storage.key.addDrops(
                    storage.getBufferAmount(),
                    drops,
                    host.getLevel(),
                    host.getBlockPos());
        }
    }

    void reconcileExport(int slot) {
        // 同一轮内刚入网的产物计入库存。下次调度时即使净变化为零、没有监听回调，也必须结清。
        var storage = storages[slot];
        if (storage != null && storage.pendingAmount > 0) {
            storage.pendingAmount = 0;
            computeKnownAmount(slot);
        }
    }

    void clear(int slot) {
        get(slot).pendingAmount = 0;
        get(slot).knownAmount = -1;
        if (!host.getMainNode().isReady())
            return;
        computeKnownAmount(slot);
        resetWatcher();
    }

    void refresh() {
        if (stackWatcher == null)
            return;
        resetWatcher();
        for (var i = 0; i < storages.length; i++) {
            get(i).pendingAmount = 0;
            computeKnownAmount(i);
        }
        host.wake();
    }

    private void populateWatcher(IStackWatcher watcher) {
        for (var i = 0; i < storages.length; i++) {
            if (host.getRequests().getKey(i) != null) {
                watcher.add(host.getRequests().getKey(i));
            }
        }
    }

    private void resetWatcher() {
        if (stackWatcher != null) {
            stackWatcher.reset();
            populateWatcher(stackWatcher);
        }
    }

    private void computeKnownAmount(int slot) {
        var key = host.getRequests().getKey(slot);
        if (key == null)
            return;
        get(slot).knownAmount = host.getMainNodeGrid()
                .getStorageService()
                .getCachedInventory()
                .get(key);
    }

    public static class Storage implements TagSerializable<CompoundTag> {

        // serialization IDs
        private static final String KEY_ID = "key";
        private static final String BUFFER_AMOUNT_ID = "buffer_amount";
        private static final String PENDING_AMOUNT_ID = "pending_amount";
        private static final String KNOWN_AMOUNT_ID = "known_amount";

        @Nullable
        private AEKey key; // the item or fluid type stored in this storage
        @Nullable
        private AEKey reservedKey;
        private long reservedAmount;
        private long totalAmount; // total amount of the job that needs to be exported
        private long bufferAmount; // amount of items or fluid in the buffer
        private long pendingAmount; // already inserted, awaiting the next inventory update
        private long knownAmount = -1; // the known amount stored in the system

        @Override
        public CompoundTag serialize() {
            var tag = new CompoundTag();
            if (key != null)
                tag.put(KEY_ID, key.toTagGeneric());
            if (totalAmount > 0)
                tag.putLong("total_amount", totalAmount);
            tag.putLong(BUFFER_AMOUNT_ID, bufferAmount);
            tag.putLong(PENDING_AMOUNT_ID, pendingAmount);
            tag.putLong(KNOWN_AMOUNT_ID, knownAmount);
            return tag;
        }

        @Override
        public void deserialize(CompoundTag tag) {
            key = tag.contains(KEY_ID) ? AEKey.fromTagGeneric(tag.getCompound(KEY_ID)) : null;
            totalAmount = tag.getLong("total_amount");
            bufferAmount = tag.getLong(BUFFER_AMOUNT_ID);
            pendingAmount = tag.getLong(PENDING_AMOUNT_ID);
            knownAmount = tag.getLong(KNOWN_AMOUNT_ID);
        }

        /**
         * @param inserted amount of items or fluid inserted into the system
         * @return true if the buffer is not empty
         */
        public boolean compute(long inserted) {
            pendingAmount += inserted;
            bufferAmount = getBufferAmount() - inserted;
            totalAmount -= inserted;
            if (bufferAmount == 0) {
                key = null;
            }
            return bufferAmount > 0 || totalAmount > 0;
        }

        void update(AEKey key, long bufferAmount) {
            if (this.key != null && !key.fuzzyEquals(this.key, FuzzyMode.PERCENT_99)) {
                throw new IllegalArgumentException("storage key mismatch");
            }
            this.key = key;
            this.bufferAmount += bufferAmount;
        }

        long getTotalAmount() {
            return totalAmount;
        }

        public void setTotalAmount(long totalAmount) {
            this.totalAmount = totalAmount;
        }

        @Nullable
        public AEKey getKey() {
            return key;
        }

        public long getBufferAmount() {
            return key == null ? 0 : bufferAmount;
        }

        public long getKnownAmount() {
            return knownAmount;
        }
    }
}

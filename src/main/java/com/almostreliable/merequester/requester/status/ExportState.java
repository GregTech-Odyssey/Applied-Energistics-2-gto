package com.almostreliable.merequester.requester.status;

import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.config.Actionable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.storage.StorageHelper;

public class ExportState implements StatusState {

    ExportState() {
    }

    @Override
    public StatusState handle(RequesterBlockEntity host, int index) {
        var storageManager = host.getStorageManager().get(index);
        if (storageManager.getKey() == null) {
            return IDLE;
        }

        var key = storageManager.getKey();
        var grid = host.getMainNodeGrid();
        var storage = grid.getStorageService();
        // Freeze the lazy inventory snapshot before adding this tick's exports to the grid ledger.
        storage.getCachedInventory();
        var inserted = StorageHelper.poweredInsert(
                grid.getEnergyService(),
                storage.getInventory(),
                key,
                storageManager.getBufferAmount(),
                host.getActionSource(),
                Actionable.MODULATE);

        var remaining = storageManager.compute(inserted);
        // 部分导出后状态可能不变，也要保存已扣减的缓冲。
        if (inserted > 0) {
            host.getStorageManager().exported(index, key, inserted);
            host.saveChanges();
        }
        if (remaining)
            return this;
        return inserted > 0 ? REQUEST : IDLE;
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.EXPORT;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return TickRateModulation.URGENT;
    }
}

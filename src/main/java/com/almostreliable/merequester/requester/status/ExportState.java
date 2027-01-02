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
        var inserted = StorageHelper.poweredInsert(
                host.getMainNodeGrid().getEnergyService(),
                host.getMainNodeGrid().getStorageService().getInventory(),
                key,
                storageManager.getBufferAmount(),
                host.getActionSource(),
                Actionable.MODULATE);

        var remaining = storageManager.compute(inserted);
        // 重载后一次调度可从空闲经导出回到空闲，状态未变也要保存已扣减的缓冲。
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

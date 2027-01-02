package com.almostreliable.merequester.requester.status;

import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.hooks.ticking.TickHandler;

final class BusyState implements StatusState {
    // GTO may expose additional CPUs during submission, so periodically try the full path.
    private final long retryAt = TickHandler.INSTANCE.getCurrentTick() + 600;

    @Override
    public StatusState handle(RequesterBlockEntity host, int slot) {
        var next = IDLE.handle(host, slot);
        if (next == REQUEST && TickHandler.INSTANCE.getCurrentTick() < retryAt
                && host.getRequesterService().noFreeCpu(host.getMainNodeGrid().getCraftingService()))
            return this;
        return next;
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.IDLE;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return TickRateModulation.IDLE;
    }
}

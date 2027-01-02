package com.almostreliable.merequester.requester.status;

import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.ticking.TickRateModulation;

public record LinkState(ICraftingLink link) implements StatusState {

    @Override
    public StatusState handle(RequesterBlockEntity host, int slot) {
        if (!link.isDone() && !link.isCanceled())
            return this;

        return host.getStorageManager().finishLink(slot) ? EXPORT : IDLE;
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.LINK;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return TickRateModulation.SAME;
    }
}

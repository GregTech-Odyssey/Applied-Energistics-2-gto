package com.almostreliable.merequester.requester.status;

import javax.annotation.Nullable;

import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEKey;
import appeng.hooks.ticking.TickHandler;

public class MissingState implements StatusState {
    /** Nothing to track, so every scheduled tick checks again. */
    static final MissingState NO_HINT = new MissingState(null, 0, 0);
    @Nullable
    private final AEKey missing;
    private final long usedAmount;
    private final long patterns;
    private final long retryAt;

    MissingState(@Nullable AEKey missing, long usedAmount, long patterns) {
        this.missing = missing;
        this.usedAmount = usedAmount;
        this.patterns = patterns;
        // A missing key is only a hint: substitutions or an alternative path may become available.
        retryAt = TickHandler.INSTANCE.getCurrentTick() + 600;
    }

    @Override
    public StatusState handle(RequesterBlockEntity host, int slot) {
        var next = IDLE.handle(host, slot);
        if (next != REQUEST)
            return next;

        var grid = host.getMainNodeGrid();
        if (missing != null && TickHandler.INSTANCE.getCurrentTick() < retryAt
                && grid.getCraftingService().getCraftingProviders().getLastModifiedOnTick() == patterns
                && grid.getStorageService().getCachedInventory().get(missing) <= usedAmount)
            return this;
        return REQUEST;
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.MISSING;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return TickRateModulation.IDLE;
    }
}

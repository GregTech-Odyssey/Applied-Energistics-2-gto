package com.almostreliable.merequester.requester.status;

import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.ticking.TickRateModulation;

public class RequestState implements StatusState {

    RequestState() {
    }

    @Override
    public StatusState handle(RequesterBlockEntity owner, int index) {
        var storage = owner.getStorageManager();
        var amountToCraft = storage.computeAmountToCraft(index);
        if (amountToCraft <= 0 || !storage.stillNeeded(index))
            return IDLE;
        var key = owner.getRequests().getKey(index);

        var crafting = owner.getMainNodeGrid().getCraftingService();
        if (!crafting.isCraftable(key) && !crafting.canEmitFor(key))
            return MissingState.NO_HINT;
        boolean retryMissing = owner.getRequests().get(index).getClientStatus() == RequestStatus.MISSING;
        if (!owner.tryStart(index))
            return retryMissing ? MissingState.NO_HINT : IDLE;

        long patterns = crafting.getCraftingProviders().getLastModifiedOnTick();
        var future = crafting.beginCraftingCalculation(
                owner.getLevel(),
                owner::getActionSource,
                key,
                amountToCraft,
                CalculationStrategy.CRAFT_LESS);

        storage.reserve(index, key, amountToCraft);
        return new PlanState(future, amountToCraft, patterns, retryMissing);
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.REQUEST;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return TickRateModulation.SLOWER;
    }
}

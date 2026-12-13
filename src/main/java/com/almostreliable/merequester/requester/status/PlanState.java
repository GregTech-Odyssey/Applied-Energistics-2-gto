package com.almostreliable.merequester.requester.status;

import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.almostreliable.merequester.MERequester;
import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.crafting.CraftingSubmitErrorCode;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.ticking.TickRateModulation;

public final class PlanState implements StatusState {

    private final long batch;
    private final Future<? extends ICraftingPlan> future;

    PlanState(Future<? extends ICraftingPlan> future, long batch) {
        this.batch = batch;
        this.future = future;
    }

    @Override
    public StatusState handle(RequesterBlockEntity host, int index) {
        if (!future.isDone())
            return this;
        if (future.isCancelled())
            return IDLE;

        try {
            var plan = future.get();
            // 计算期间允许修改请求，提交前确认原目标仍需补货。
            if (host.getStorageManager().computeAmountToCraft(index) != batch ||
                    !plan.finalOutput().what().equals(host.getRequests().getKey(index)))
                return IDLE;
            var submitResult = host.getMainNodeGrid()
                    .getCraftingService()
                    .submitJob(plan, host, null, false, host.getActionSource());

            if (!submitResult.successful() || submitResult.link() == null) {
                if (submitResult.errorCode() == CraftingSubmitErrorCode.INCOMPLETE_PLAN &&
                        !plan.missingItems().isEmpty()) {
                    return new MissingState();
                }
                return IDLE;
            }

            host.getStorageManager().get(index).setTotalAmount(plan.finalOutput().amount());
            return new LinkState(Objects.requireNonNull(submitResult.link()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return IDLE;
        } catch (ExecutionException e) {
            MERequester.LOGGER.warn("Crafting calculation failed at {} slot {}", host.getBlockPos(), index,
                    e.getCause());
            return IDLE;
        }
    }

    @Override
    public RequestStatus type() {
        return RequestStatus.PLAN;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return future.isDone() && !future.isCancelled() ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }
}

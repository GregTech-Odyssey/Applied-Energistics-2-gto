package com.almostreliable.merequester.requester.status;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.almostreliable.merequester.MERequester;
import com.almostreliable.merequester.requester.RequesterBlockEntity;

import appeng.api.networking.crafting.CraftingSubmitErrorCode;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.UnsuitableCpus;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.hooks.ticking.TickHandler;

public final class PlanState implements StatusState {

    private final long batch;
    private final long patterns;
    private final boolean startedOnProviderChange;
    private final boolean retryMissing;
    private final Future<? extends ICraftingPlan> future;

    PlanState(Future<? extends ICraftingPlan> future, long batch, long patterns, boolean retryMissing) {
        this.retryMissing = retryMissing;
        this.patterns = patterns;
        // Changes later in the same tick cannot be distinguished by the provider timestamp.
        this.startedOnProviderChange = patterns == TickHandler.INSTANCE.getCurrentTick();
        this.batch = batch;
        this.future = future;
    }

    public void cancel() {
        future.cancel(false);
    }

    @Override
    public StatusState handle(RequesterBlockEntity host, int index) {
        var storage = host.getStorageManager();
        if (!future.isDone()) {
            if (storage.get(index).getKnownAmount() < host.getRequests().getAmount(index))
                return this;
            cancel();
            storage.release(index);
            return IDLE;
        }
        storage.release(index);
        if (future.isCancelled())
            return IDLE;

        try {
            var plan = future.get();
            var output = plan.finalOutput();
            var crafting = host.getMainNodeGrid().getCraftingService();
            if (output.what() != host.getRequests().getKey(index) || storage.computeAmountToCraft(index) != batch)
                return IDLE;
            if (plan.simulation()) {
                var missing = plan.missingItems().getFirstKey();
                // The simulation may already have used a partial stack of this ingredient.
                if (missing == null)
                    return IDLE;
                return new MissingState(missing, plan.usedItems().get(missing),
                        startedOnProviderChange ? -1 : patterns);
            }
            if (!storage.stillNeeded(index))
                return IDLE;
            var providers = crafting.getCraftingProviders();
            if (startedOnProviderChange || providers.getLastModifiedOnTick() != patterns) {
                if (!crafting.isCraftable(output.what()) && !crafting.canEmitFor(output.what()))
                    return MissingState.NO_HINT;
                // A replacement pattern can leave the same output craftable but invalidate a step of the plan.
                for (var pattern : plan.patternTimes().keySet()) {
                    // GTO also exposes temporary patterns through the service without registering a provider.
                    if (!providers.hasPattern(pattern)
                            && !crafting.getCraftingFor(pattern.getPrimaryOutput().what()).contains(pattern))
                        return IDLE;
                }
                // The CPU would otherwise keep waiting for inputs that the grid no longer emits.
                for (var input : plan.emittedItems()) {
                    if (input.getLongValue() > 0 && !crafting.canEmitFor(input.getKey()))
                        return IDLE;
                }
            }

            var result = crafting.submitJob(plan, host, null, false, host.getActionSource());
            if (!result.successful() || result.link() == null) {
                if (result.errorCode() == CraftingSubmitErrorCode.NO_CPU_FOUND
                        || result.errorCode() == CraftingSubmitErrorCode.CPU_BUSY
                        || result.errorCode() == CraftingSubmitErrorCode.NO_SUITABLE_CPU_FOUND
                                && result.errorDetail() instanceof UnsuitableCpus cpus && cpus.busy() > 0
                                && cpus.offline() == 0 && cpus.tooSmall() == 0 && cpus.excluded() == 0)
                    return new BusyState();
                return IDLE;
            }

            storage.get(index).setTotalAmount(output.amount());
            storage.reserve(index, output.what(), output.amount());
            return new LinkState(result.link());
        } catch (CancellationException e) {
            return IDLE;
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
        return retryMissing ? RequestStatus.MISSING : RequestStatus.PLAN;
    }

    @Override
    public TickRateModulation getTickRateModulation() {
        return future.isDone() && !future.isCancelled() ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }
}

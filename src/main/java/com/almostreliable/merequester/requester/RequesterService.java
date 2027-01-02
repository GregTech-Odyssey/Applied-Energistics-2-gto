package com.almostreliable.merequester.requester;

import org.jetbrains.annotations.Nullable;

import net.minecraft.nbt.CompoundTag;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;

import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridService;
import appeng.api.networking.IGridServiceProvider;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyBigMap;
import appeng.api.stacks.KeyCounter;
import appeng.me.service.CraftingService;

/** Server thread only. One per grid, with no per-key or queue allocation until needed. */
public final class RequesterService implements IGridService, IGridServiceProvider {
    // Each calculation copies the whole ME inventory on the server thread in GTO.
    private static final int STARTS_PER_TICK = 32;
    private int starts;
    @Nullable
    private ReferenceLinkedOpenHashSet<RequesterBlockEntity> waiting;
    @Nullable
    private AEKeyBigMap<AEKey> inFlight;
    private final KeyCounter exported = new KeyCounter();
    private boolean checkedCpus;
    private boolean busy;

    @Override
    public void addNode(IGridNode node, @Nullable CompoundTag savedData) {
        if (node.getOwner() instanceof RequesterBlockEntity requester) {
            requester.joinGrid(this);
        }
    }

    @Override
    public void removeNode(IGridNode node) {
        if (node.getOwner() instanceof RequesterBlockEntity requester) {
            if (waiting != null)
                waiting.remove(requester);
            requester.leaveGrid();
        }
    }

    @Override
    public void onServerStartTick() {
        starts = 0;
        checkedCpus = false;
        if (!exported.isEmpty())
            exported.clear();
        if (waiting != null) {
            // Alert through the normal tick manager, which also rechecks power, settings and stock.
            // Give each dequeued machine one guaranteed start, even if other nodes run first.
            starts = Math.min(STARTS_PER_TICK, waiting.size());
            for (int i = starts; i > 0; i--)
                waiting.removeFirst().grantStart();
        }
    }

    boolean tryStart(RequesterBlockEntity requester) {
        if (starts < STARTS_PER_TICK) {
            starts++;
            return true;
        }
        if (waiting == null)
            waiting = new ReferenceLinkedOpenHashSet<>();
        waiting.add(requester);
        return false;
    }

    void reserve(AEKey key, long amount) {
        if (inFlight == null)
            inFlight = new AEKeyBigMap<>();
        inFlight.addTo(key, amount);
    }

    void release(AEKey key, long amount) {
        inFlight.extractLong(key, amount);
    }

    void exported(AEKey key, long amount) {
        exported.add(key, amount);
    }

    boolean covered(AEKey key, long deficit) {
        // No addition of two potentially saturated long quantities.
        long inserted = exported.get(key);
        return deficit <= inserted || inFlight != null && inFlight.getLongAmount(key) >= deficit - inserted;
    }

    public boolean noFreeCpu(ICraftingService crafting) {
        if (!checkedCpus) {
            checkedCpus = true;
            // getCpus() constructs an immutable set. An idle but unsuitable cluster merely allows an earlier retry.
            Iterable<? extends ICraftingCPU> cpus = crafting instanceof CraftingService service
                    ? service.craftingCPUClusters
                    : crafting.getCpus();
            busy = true;
            for (var cpu : cpus) {
                if (!cpu.isBusy()) {
                    busy = false;
                    break;
                }
            }
        }
        return busy;
    }
}

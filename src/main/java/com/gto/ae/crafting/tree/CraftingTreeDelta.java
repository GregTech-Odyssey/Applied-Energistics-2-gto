package com.gto.ae.crafting.tree;

import java.util.UUID;

import net.minecraft.network.FriendlyByteBuf;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.stacks.AEKey;

/**
 * Incremental count and waiting-amount updates for an already-synced crafting tree job.
 */
public final class CraftingTreeDelta {

    public final UUID jobId;
    public final IntArrayList nodeIds;
    public final LongArrayList remainingExecutions;
    public final LongArrayList submittedExecutions;
    public final ObjectArrayList<CraftingTreeSnapshot.WaitingEntry> waitingUpdates;
    public final IntArrayList machineNodeIds;
    public final ObjectArrayList<ObjectArrayList<CraftingTreeSnapshot.MachineChip>> machineUpdates;

    public CraftingTreeDelta(
            UUID jobId,
            IntArrayList nodeIds,
            LongArrayList remainingExecutions,
            LongArrayList submittedExecutions,
            ObjectArrayList<CraftingTreeSnapshot.WaitingEntry> waitingUpdates,
            IntArrayList machineNodeIds,
            ObjectArrayList<ObjectArrayList<CraftingTreeSnapshot.MachineChip>> machineUpdates) {
        this.jobId = jobId;
        this.nodeIds = nodeIds;
        this.remainingExecutions = remainingExecutions;
        this.submittedExecutions = submittedExecutions;
        this.waitingUpdates = waitingUpdates;
        this.machineNodeIds = machineNodeIds;
        this.machineUpdates = machineUpdates;
    }

    public boolean isEmpty() {
        return nodeIds.isEmpty() && waitingUpdates.isEmpty() && machineNodeIds.isEmpty();
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUUID(jobId);

        int count = nodeIds.size();
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            buf.writeVarInt(nodeIds.getInt(i));
            buf.writeVarLong(remainingExecutions.getLong(i));
            buf.writeVarLong(submittedExecutions.getLong(i));
        }

        int waitingCount = waitingUpdates.size();
        buf.writeVarInt(waitingCount);
        for (int i = 0; i < waitingCount; i++) {
            var entry = waitingUpdates.get(i);
            AEKey.writeKey(buf, entry.what());
            buf.writeVarLong(entry.amount());
        }

        int machineCount = machineNodeIds.size();
        buf.writeVarInt(machineCount);
        for (int i = 0; i < machineCount; i++) {
            buf.writeVarInt(machineNodeIds.getInt(i));
            CraftingTreeSnapshot.writeMachines(buf, machineUpdates.get(i));
        }
    }

    public static CraftingTreeDelta read(FriendlyByteBuf buf) {
        var jobId = buf.readUUID();

        int count = buf.readVarInt();
        var nodeIds = new IntArrayList(count);
        var remaining = new LongArrayList(count);
        var submitted = new LongArrayList(count);
        for (int i = 0; i < count; i++) {
            nodeIds.add(buf.readVarInt());
            remaining.add(buf.readVarLong());
            submitted.add(buf.readVarLong());
        }

        int waitingCount = buf.readVarInt();
        var waiting = new ObjectArrayList<CraftingTreeSnapshot.WaitingEntry>(waitingCount);
        for (int i = 0; i < waitingCount; i++) {
            var what = AEKey.readKey(buf);
            long amount = buf.readVarLong();
            if (what != null) {
                waiting.add(new CraftingTreeSnapshot.WaitingEntry(what, amount));
            }
        }

        int machineCount = buf.readVarInt();
        var machineNodeIds = new IntArrayList(machineCount);
        var machineUpdates = new ObjectArrayList<ObjectArrayList<CraftingTreeSnapshot.MachineChip>>(machineCount);
        for (int i = 0; i < machineCount; i++) {
            machineNodeIds.add(buf.readVarInt());
            machineUpdates.add(CraftingTreeSnapshot.readMachines(buf));
        }

        return new CraftingTreeDelta(jobId, nodeIds, remaining, submitted, waiting, machineNodeIds, machineUpdates);
    }
}

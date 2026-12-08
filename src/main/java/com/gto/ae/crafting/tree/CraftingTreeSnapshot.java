package com.gto.ae.crafting.tree;

import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;

/**
 * Full snapshot of an executing crafting job's dependency tree and current counts.
 */
public final class CraftingTreeSnapshot {

    public static final int MAX_SYNC_NODES = 2048;

    public static final byte FLAG_ORDER = 1;
    public static final byte FLAG_LEGACY_INCOMPLETE = 2;

    public static final byte KIND_PROVIDER = 0;
    public static final byte KIND_MACHINE = 1;

    public static final byte STATUS_UNKNOWN = 0;
    public static final byte STATUS_WORKING = 1;
    public static final byte STATUS_IDLE = 2;
    public static final byte STATUS_PROBLEM = 3;

    private static final int[] EMPTY_INTS = new int[0];
    public static final ObjectArrayList<MachineChip> EMPTY_MACHINES = new ObjectArrayList<>(0);

    public static final CraftingTreeSnapshot EMPTY = new CraftingTreeSnapshot(
            null,
            null,
            (byte) 0,
            false,
            0,
            EMPTY_INTS,
            new ObjectArrayList<>(0),
            new ObjectArrayList<>(0));

    @Nullable
    public final UUID jobId;
    @Nullable
    public final GenericStack finalOutput;
    public final byte flags;
    public final boolean truncated;
    public final int totalNodeCount;
    public final int[] rootNodeIds;
    public final ObjectArrayList<Node> nodes;
    public final ObjectArrayList<WaitingEntry> waiting;

    public CraftingTreeSnapshot(
            @Nullable UUID jobId,
            @Nullable GenericStack finalOutput,
            byte flags,
            boolean truncated,
            int totalNodeCount,
            int[] rootNodeIds,
            ObjectArrayList<Node> nodes,
            ObjectArrayList<WaitingEntry> waiting) {
        this.jobId = jobId;
        this.finalOutput = finalOutput;
        this.flags = flags;
        this.truncated = truncated;
        this.totalNodeCount = totalNodeCount;
        this.rootNodeIds = rootNodeIds;
        this.nodes = nodes;
        this.waiting = waiting;
    }

    public boolean isEmpty() {
        return jobId == null;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(jobId != null);
        if (jobId == null) {
            return;
        }
        buf.writeUUID(jobId);
        GenericStack.writeBuffer(finalOutput, buf);
        buf.writeByte(flags);
        buf.writeBoolean(truncated);
        buf.writeVarInt(totalNodeCount);

        buf.writeVarInt(rootNodeIds.length);
        for (int rootId : rootNodeIds) {
            buf.writeVarInt(rootId);
        }

        int nodeCount = nodes.size();
        buf.writeVarInt(nodeCount);
        for (int i = 0; i < nodeCount; i++) {
            var node = nodes.get(i);
            buf.writeVarInt(node.id);
            AEKey.writeKey(buf, node.primaryOutput);
            buf.writeVarLong(node.outputPerCraft);
            buf.writeVarLong(node.plannedExecutions);
            buf.writeVarLong(node.remainingExecutions);
            buf.writeVarLong(node.submittedExecutions);
            buf.writeVarInt(node.childNodeIds.length);
            for (int childId : node.childNodeIds) {
                buf.writeVarInt(childId);
            }
            writeMachines(buf, node.machines);
        }

        int waitingCount = waiting.size();
        buf.writeVarInt(waitingCount);
        for (int i = 0; i < waitingCount; i++) {
            var entry = waiting.get(i);
            AEKey.writeKey(buf, entry.what);
            buf.writeVarLong(entry.amount);
        }
    }

    public static CraftingTreeSnapshot read(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return EMPTY;
        }
        var jobId = buf.readUUID();
        var finalOutput = GenericStack.readBuffer(buf);
        byte flags = buf.readByte();
        boolean truncated = buf.readBoolean();
        int totalNodeCount = buf.readVarInt();

        int rootCount = buf.readVarInt();
        var rootNodeIds = rootCount == 0 ? EMPTY_INTS : new int[rootCount];
        for (int i = 0; i < rootCount; i++) {
            rootNodeIds[i] = buf.readVarInt();
        }

        int nodeCount = buf.readVarInt();
        var nodes = new ObjectArrayList<Node>(nodeCount);
        for (int i = 0; i < nodeCount; i++) {
            int id = buf.readVarInt();
            var primaryOutput = AEKey.readKey(buf);
            long outputPerCraft = buf.readVarLong();
            long planned = buf.readVarLong();
            long remaining = buf.readVarLong();
            long submitted = buf.readVarLong();
            int childCount = buf.readVarInt();
            var childNodeIds = childCount == 0 ? EMPTY_INTS : new int[childCount];
            for (int j = 0; j < childCount; j++) {
                childNodeIds[j] = buf.readVarInt();
            }
            var machines = readMachines(buf);
            if (primaryOutput == null) {
                return EMPTY;
            }
            nodes.add(new Node(id, primaryOutput, outputPerCraft, planned, remaining, submitted, childNodeIds,
                    machines));
        }

        int waitingCount = buf.readVarInt();
        var waiting = new ObjectArrayList<WaitingEntry>(waitingCount);
        for (int i = 0; i < waitingCount; i++) {
            var what = AEKey.readKey(buf);
            long amount = buf.readVarLong();
            if (what != null && amount > 0) {
                waiting.add(new WaitingEntry(what, amount));
            }
        }

        return new CraftingTreeSnapshot(jobId, finalOutput, flags, truncated, totalNodeCount, rootNodeIds, nodes,
                waiting);
    }

    public static void writeMachines(FriendlyByteBuf buf, ObjectArrayList<MachineChip> machines) {
        int count = machines.size();
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            var chip = machines.get(i);
            var dim = chip.pos.dimension().location();
            buf.writeUtf(dim.getNamespace());
            buf.writeUtf(dim.getPath());
            buf.writeLong(chip.pos.pos().asLong());
            buf.writeBoolean(chip.icon != null);
            if (chip.icon != null) {
                AEKey.writeKey(buf, chip.icon);
            }
            buf.writeComponent(chip.displayName);
            buf.writeByte(chip.targetKind);
            buf.writeVarLong(chip.submittedExecutions);
            buf.writeShort(chip.progress < 0f ? -1 : Math.min(1000, Math.round(chip.progress * 1000f)));
            buf.writeByte(chip.machineStatus);
            buf.writeBoolean(chip.statusText != null);
            if (chip.statusText != null) {
                buf.writeComponent(chip.statusText);
            }
        }
    }

    public static ObjectArrayList<MachineChip> readMachines(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count == 0) {
            return EMPTY_MACHINES;
        }
        var list = new ObjectArrayList<MachineChip>(count);
        for (int i = 0; i < count; i++) {
            var dimId = new ResourceLocation(buf.readUtf(), buf.readUtf());
            var pos = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimId), BlockPos.of(buf.readLong()));
            var icon = buf.readBoolean() ? AEKey.readKey(buf) : null;
            var name = buf.readComponent();
            byte kind = buf.readByte();
            long submitted = buf.readVarLong();
            short rawProg = buf.readShort();
            float progress = rawProg < 0 ? -1f : rawProg / 1000f;
            byte status = buf.readByte();
            var statusText = buf.readBoolean() ? buf.readComponent() : null;
            list.add(new MachineChip(pos, icon, name, kind, submitted, progress, status, statusText));
        }
        return list;
    }

    public record Node(
            int id,
            AEKey primaryOutput,
            long outputPerCraft,
            long plannedExecutions,
            long remainingExecutions,
            long submittedExecutions,
            int[] childNodeIds,
            ObjectArrayList<MachineChip> machines) {
    }

    public record MachineChip(
            GlobalPos pos,
            @Nullable AEKey icon,
            Component displayName,
            byte targetKind,
            long submittedExecutions,
            float progress,
            byte machineStatus,
            @Nullable Component statusText) {
    }

    public record WaitingEntry(AEKey what, long amount) {
    }
}

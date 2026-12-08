package com.gto.ae.crafting.tree;

import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.stacks.AEKey;

/**
 * Read-only view exposed by a {@link appeng.crafting.execution.CraftingCpuLogic} implementation so
 * {@link appeng.menu.me.crafting.CraftingCPUMenu} can sync live crafting trees without polling when no viewer has the
 * tree open.
 */
public interface CraftingTreeProvider {

    /**
     * Unique identifier of the currently executing job, or {@code null} if idle.
     */
    @Nullable
    UUID getJobId();

    /**
     * Monotonically increasing version bumped whenever tasks, submissions, waiting items, or the active job change.
     */
    long getTreeVersion();

    /**
     * Number of synced nodes in the current job (clamped to {@link CraftingTreeSnapshot#MAX_SYNC_NODES}).
     */
    int getSyncedNodeCount();

    /**
     * Builds a full snapshot of the current job, or returns {@link CraftingTreeSnapshot#EMPTY} if idle.
     */
    CraftingTreeSnapshot createSnapshot();

    /**
     * Copies current remaining and cumulative submitted execution counts for synced nodes into caller-owned arrays.
     */
    void copyNodeCounts(long[] remainingOut, long[] submittedOut);

    /**
     * Visits all non-zero job-level {@code waitingFor} entries without allocating intermediate collections.
     */
    void forEachWaiting(WaitingConsumer consumer);

    /**
     * Resolves the current submitting providers/machines for a synced node index.
     */
    default ObjectArrayList<CraftingTreeSnapshot.MachineChip> getNodeMachines(int nodeId) {
        return CraftingTreeSnapshot.EMPTY_MACHINES;
    }

    /**
     * Highlights a target machine or provider position in the world for the viewing player.
     */
    default boolean highlightPosition(ServerPlayer player, GlobalPos pos) {
        return false;
    }

    @FunctionalInterface
    interface WaitingConsumer {
        void accept(AEKey key, long amount);
    }
}

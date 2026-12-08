package com.gto.ae.crafting.tree;

import appeng.api.crafting.IPatternDetails;

/**
 * Immutable dependency topology captured at crafting plan creation time.
 * <p>
 * Nodes are indexed {@code 0..patterns.length - 1}; each {@code childNodeIds[i]} lists the downstream pattern step
 * indices that produce inputs consumed by step {@code i}.
 */
public final class CraftingTreePlan {

    public final IPatternDetails[] patterns;
    public final long[] plannedExecutions;
    public final int[][] childNodeIds;
    public final int[] rootNodeIds;

    public CraftingTreePlan(
            IPatternDetails[] patterns,
            long[] plannedExecutions,
            int[][] childNodeIds,
            int[] rootNodeIds) {
        this.patterns = patterns;
        this.plannedExecutions = plannedExecutions;
        this.childNodeIds = childNodeIds;
        this.rootNodeIds = rootNodeIds;
    }

    public int nodeCount() {
        return patterns.length;
    }
}

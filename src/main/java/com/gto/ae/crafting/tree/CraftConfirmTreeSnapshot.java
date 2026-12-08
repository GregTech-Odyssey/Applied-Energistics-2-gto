package com.gto.ae.crafting.tree;

import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyLongMap;
import appeng.api.stacks.AEKeyObjectMap;
import appeng.api.stacks.GenericStack;
import appeng.crafting.CraftingPlan;

/**
 * Immutable GTNH-style pre-craft confirmation tree snapshot combining item request nodes and operation nodes (craft,
 * stored extraction, level emitter, missing).
 */
public final class CraftConfirmTreeSnapshot {

    public static final int MAX_NODES = 2048;

    public static final byte KIND_REQUEST = 0;
    public static final byte KIND_CRAFT = 1;
    public static final byte KIND_STORED = 2;
    public static final byte KIND_EMITTER = 3;
    public static final byte KIND_MISSING = 4;

    public static final byte FLAG_MISSING = 1;
    public static final byte FLAG_HAS_MISSING = 2;
    public static final byte FLAG_SHARED_REF = 4;

    public static final CraftConfirmTreeSnapshot EMPTY = new CraftConfirmTreeSnapshot(
            null, 0, false, new ObjectArrayList<>(0));

    @Nullable
    public final GenericStack finalOutput;
    public final int totalNodeCount;
    public final boolean truncated;
    public final ObjectArrayList<Node> nodes;

    public CraftConfirmTreeSnapshot(
            @Nullable GenericStack finalOutput,
            int totalNodeCount,
            boolean truncated,
            ObjectArrayList<Node> nodes) {
        this.finalOutput = finalOutput;
        this.totalNodeCount = totalNodeCount;
        this.truncated = truncated;
        this.nodes = nodes;
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    public boolean hasAnyMissing() {
        return !nodes.isEmpty() && (nodes.get(0).flags & (FLAG_MISSING | FLAG_HAS_MISSING)) != 0;
    }

    public void write(FriendlyByteBuf buf) {
        int count = nodes.size();
        buf.writeVarInt(count);
        if (count == 0) {
            return;
        }
        GenericStack.writeBuffer(finalOutput, buf);
        buf.writeVarInt(totalNodeCount);
        buf.writeBoolean(truncated);
        for (int i = 0; i < count; i++) {
            var node = nodes.get(i);
            buf.writeByte(node.kind);
            AEKey.writeKey(buf, node.what);
            buf.writeVarLong(node.amount);
            buf.writeVarInt(node.parentIndex + 1);
            buf.writeByte(node.flags);
        }
    }

    public static CraftConfirmTreeSnapshot read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count == 0) {
            return EMPTY;
        }
        var finalOutput = GenericStack.readBuffer(buf);
        int total = buf.readVarInt();
        boolean truncated = buf.readBoolean();
        var nodes = new ObjectArrayList<Node>(count);
        for (int i = 0; i < count; i++) {
            byte kind = buf.readByte();
            var what = AEKey.readKey(buf);
            long amount = buf.readVarLong();
            int parentIndex = buf.readVarInt() - 1;
            byte flags = buf.readByte();
            if (what == null) {
                return EMPTY;
            }
            nodes.add(new Node(kind, what, amount, parentIndex, flags));
        }
        return new CraftConfirmTreeSnapshot(finalOutput, total, truncated, nodes);
    }

    /**
     * Builds a bounded GTNH-style Request/Operation tree from a computed {@link ICraftingPlan}.
     */
    public static CraftConfirmTreeSnapshot fromPlan(ICraftingPlan plan) {
        var finalOutput = plan.finalOutput();
        if (finalOutput == null) {
            return EMPTY;
        }

        CraftingTreePlan topology = plan instanceof CraftingPlan cp ? cp.getGtocore$treePlan() : null;
        if (topology == null) {
            topology = buildFallbackTopology(plan);
        }

        var usedPool = new AEKeyLongMap<AEKey>();
        for (var e : plan.usedItems()) {
            if (e.getLongValue() > 0) {
                usedPool.addTo(e.getKey(), e.getLongValue());
            }
        }
        var emitPool = new AEKeyLongMap<AEKey>();
        for (var e : plan.emittedItems()) {
            if (e.getLongValue() > 0) {
                emitPool.addTo(e.getKey(), e.getLongValue());
            }
        }
        var missPool = new AEKeyLongMap<AEKey>();
        for (var e : plan.missingItems()) {
            if (e.getLongValue() > 0) {
                missPool.addTo(e.getKey(), e.getLongValue());
            }
        }

        int patCount = topology != null ? topology.nodeCount() : 0;
        var producersByKey = new AEKeyObjectMap<AEKey, IntArrayList>();
        if (topology != null) {
            for (int i = 0; i < patCount; i++) {
                var pat = topology.patterns[i];
                for (var out : pat.getOutputs()) {
                    var list = producersByKey.computeIfAbsent(out.what(), k -> new IntArrayList(1));
                    if (!list.contains(i)) {
                        list.add(i);
                    }
                }
            }
        }

        var kinds = new it.unimi.dsi.fastutil.bytes.ByteArrayList(64);
        var whats = new ObjectArrayList<AEKey>(64);
        var amounts = new it.unimi.dsi.fastutil.longs.LongArrayList(64);
        var parents = new IntArrayList(64);
        var flags = new it.unimi.dsi.fastutil.bytes.ByteArrayList(64);
        var nodePatternId = new IntArrayList(64);

        boolean[] patternExpanded = new boolean[patCount];
        int[] canonicalCraftNode = new int[patCount];
        for (int i = 0; i < patCount; i++) {
            canonicalCraftNode[i] = -1;
        }

        // BFS queue of (nodeIndex, patternId) for craft task nodes awaiting input expansion
        var craftQueueNode = new IntArrayList(64);
        var craftQueuePat = new IntArrayList(64);
        int[] overflowCounter = new int[] { 0 };

        // Root request node
        addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                KIND_REQUEST, finalOutput.what(), finalOutput.amount(), -1, (byte) 0, -1);

        // Attach root operations (craft roots / stored / emitted / missing)
        attachKeyResolvers(0, finalOutput.what(), finalOutput.amount(),
                topology != null ? topology.rootNodeIds : null,
                topology, producersByKey, usedPool, emitPool, missPool,
                patternExpanded, canonicalCraftNode, craftQueueNode, craftQueuePat,
                kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter);

        // Expand queued craft steps breadth-first so top layers are always preserved under MAX_NODES
        int qHead = 0;
        while (qHead < craftQueueNode.size()) {
            int craftNodeIdx = craftQueueNode.getInt(qHead);
            int patId = craftQueuePat.getInt(qHead);
            qHead++;

            var pat = topology.patterns[patId];
            long crafts = topology.plannedExecutions[patId];
            int[] allowedChildren = topology.childNodeIds[patId];

            for (var input : pat.getInputs()) {
                var possible = input.getPossibleInputs();
                if (possible.length == 0) {
                    continue;
                }
                GenericStack chosen = pickActiveInput(possible, allowedChildren, producersByKey, usedPool, emitPool,
                        missPool);
                long needed = chosen.amount() * input.getMultiplier() * crafts;
                if (needed <= 0) {
                    continue;
                }
                int reqIdx = addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                        KIND_REQUEST, chosen.what(), needed, craftNodeIdx, (byte) 0, -1);
                if (reqIdx < 0) {
                    continue;
                }
                attachKeyResolvers(reqIdx, chosen.what(), needed, allowedChildren,
                        topology, producersByKey, usedPool, emitPool, missPool,
                        patternExpanded, canonicalCraftNode, craftQueueNode, craftQueuePat,
                        kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter);
            }
        }

        // Attach any remaining unattributed missing ingredients directly under root so no shortage is hidden
        if (!missPool.isEmpty()) {
            for (var it = missPool.reference2LongEntrySet().fastIterator(); it.hasNext();) {
                var e = it.next();
                long rem = e.getLongValue();
                if (rem <= 0) {
                    continue;
                }
                addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                        KIND_MISSING, e.getKey(), rem, 0, FLAG_MISSING, -1);
            }
        }

        // Propagate missing / hasMissing bottom-up, including across shared pattern references
        int n = kinds.size();
        propagateMissing(n, kinds, parents, flags);
        if (patCount > 0) {
            boolean sharedUpdated = false;
            for (int i = 0; i < n; i++) {
                if ((flags.getByte(i) & FLAG_SHARED_REF) != 0) {
                    int pid = nodePatternId.getInt(i);
                    if (pid >= 0 && pid < patCount) {
                        int canon = canonicalCraftNode[pid];
                        if (canon >= 0 && (flags.getByte(canon) & (FLAG_MISSING | FLAG_HAS_MISSING)) != 0) {
                            flags.set(i, (byte) (flags.getByte(i) | FLAG_HAS_MISSING));
                            sharedUpdated = true;
                        }
                    }
                }
            }
            if (sharedUpdated) {
                propagateMissing(n, kinds, parents, flags);
            }
        }

        var nodes = new ObjectArrayList<Node>(n);
        for (int i = 0; i < n; i++) {
            nodes.add(new Node(kinds.getByte(i), whats.get(i), amounts.getLong(i), parents.getInt(i),
                    flags.getByte(i)));
        }

        int total = n + overflowCounter[0];
        return new CraftConfirmTreeSnapshot(finalOutput, total, overflowCounter[0] > 0, nodes);
    }

    private static void propagateMissing(
            int n,
            it.unimi.dsi.fastutil.bytes.ByteArrayList kinds,
            IntArrayList parents,
            it.unimi.dsi.fastutil.bytes.ByteArrayList flags) {
        for (int i = n - 1; i >= 0; i--) {
            byte f = flags.getByte(i);
            if ((f & FLAG_MISSING) != 0) {
                f |= FLAG_HAS_MISSING;
                flags.set(i, f);
            }
            int p = parents.getInt(i);
            if (p >= 0 && (f & FLAG_HAS_MISSING) != 0) {
                byte pf = (byte) (flags.getByte(p) | FLAG_HAS_MISSING);
                if (kinds.getByte(i) == KIND_MISSING) {
                    pf |= FLAG_MISSING;
                }
                flags.set(p, pf);
            }
        }
    }

    private static void attachKeyResolvers(
            int requestNodeIdx,
            AEKey key,
            long needed,
            @Nullable int[] allowedChildren,
            @Nullable CraftingTreePlan topology,
            AEKeyObjectMap<AEKey, IntArrayList> producersByKey,
            AEKeyLongMap<AEKey> usedPool,
            AEKeyLongMap<AEKey> emitPool,
            AEKeyLongMap<AEKey> missPool,
            boolean[] patternExpanded,
            int[] canonicalCraftNode,
            IntArrayList craftQueueNode,
            IntArrayList craftQueuePat,
            it.unimi.dsi.fastutil.bytes.ByteArrayList kinds,
            ObjectArrayList<AEKey> whats,
            it.unimi.dsi.fastutil.longs.LongArrayList amounts,
            IntArrayList parents,
            it.unimi.dsi.fastutil.bytes.ByteArrayList flags,
            IntArrayList nodePatternId,
            int[] overflowCounter) {
        long rem = needed;

        // 1. Missing items (always prioritized so missing leaves appear where they block)
        long missAvail = missPool.getLong(key);
        if (missAvail > 0) {
            long take = Math.min(rem, missAvail);
            if (take <= 0) {
                take = missAvail;
            }
            missPool.put(key, missAvail - take);
            rem = Math.max(0, rem - take);
            addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                    KIND_MISSING, key, take, requestNodeIdx, FLAG_MISSING, -1);
        }

        // 2. Crafted pattern producers matching allowedChildren
        if (topology != null && allowedChildren != null && allowedChildren.length > 0) {
            var producers = producersByKey.get(key);
            if (producers != null) {
                for (int p = 0, pn = producers.size(); p < pn; p++) {
                    int patId = producers.getInt(p);
                    if (!containsInt(allowedChildren, patId)) {
                        continue;
                    }
                    var pat = topology.patterns[patId];
                    long crafts = topology.plannedExecutions[patId];
                    if (crafts <= 0) {
                        continue;
                    }
                    boolean shared = patternExpanded[patId];
                    byte f = shared ? FLAG_SHARED_REF : 0;
                    int craftNodeIdx = addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                            KIND_CRAFT, pat.getPrimaryOutput().what(), crafts, requestNodeIdx, f, patId);
                    if (craftNodeIdx >= 0 && !shared) {
                        patternExpanded[patId] = true;
                        canonicalCraftNode[patId] = craftNodeIdx;
                        craftQueueNode.add(craftNodeIdx);
                        craftQueuePat.add(patId);
                    }
                    long produced = outputAmountOf(pat, key) * crafts;
                    rem = Math.max(0, rem - produced);
                }
            }
        }

        // 3. Stored items pulled from ME network
        long usedAvail = usedPool.getLong(key);
        if (usedAvail > 0 && rem > 0) {
            long take = Math.min(rem, usedAvail);
            usedPool.put(key, usedAvail - take);
            rem -= take;
            addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                    KIND_STORED, key, take, requestNodeIdx, (byte) 0, -1);
        }

        // 4. Emitted items from level emitters
        long emitAvail = emitPool.getLong(key);
        if (emitAvail > 0 && rem > 0) {
            long take = Math.min(rem, emitAvail);
            emitPool.put(key, emitAvail - take);
            rem -= take;
            addNode(kinds, whats, amounts, parents, flags, nodePatternId, overflowCounter,
                    KIND_EMITTER, key, take, requestNodeIdx, (byte) 0, -1);
        }
    }

    private static GenericStack pickActiveInput(
            GenericStack[] possible,
            @Nullable int[] allowedChildren,
            AEKeyObjectMap<AEKey, IntArrayList> producersByKey,
            AEKeyLongMap<AEKey> usedPool,
            AEKeyLongMap<AEKey> emitPool,
            AEKeyLongMap<AEKey> missPool) {
        if (possible.length == 1) {
            return possible[0];
        }
        for (var stack : possible) {
            var k = stack.what();
            if (missPool.getLong(k) > 0) {
                return stack;
            }
            if (allowedChildren != null && allowedChildren.length > 0) {
                var producers = producersByKey.get(k);
                if (producers != null) {
                    for (int i = 0, n = producers.size(); i < n; i++) {
                        if (containsInt(allowedChildren, producers.getInt(i))) {
                            return stack;
                        }
                    }
                }
            }
        }
        for (var stack : possible) {
            var k = stack.what();
            if (usedPool.getLong(k) > 0 || emitPool.getLong(k) > 0) {
                return stack;
            }
        }
        return possible[0];
    }

    private static long outputAmountOf(IPatternDetails pat, AEKey key) {
        long sum = 0;
        for (var out : pat.getOutputs()) {
            if (out.what().equals(key)) {
                sum += out.amount();
            }
        }
        return sum > 0 ? sum : pat.getPrimaryOutput().amount();
    }

    private static boolean containsInt(int[] arr, int target) {
        for (int v : arr) {
            if (v == target) {
                return true;
            }
        }
        return false;
    }

    private static int addNode(
            it.unimi.dsi.fastutil.bytes.ByteArrayList kinds,
            ObjectArrayList<AEKey> whats,
            it.unimi.dsi.fastutil.longs.LongArrayList amounts,
            IntArrayList parents,
            it.unimi.dsi.fastutil.bytes.ByteArrayList flags,
            IntArrayList nodePatternId,
            int[] overflowCounter,
            byte kind,
            AEKey what,
            long amount,
            int parentIndex,
            byte flag,
            int patId) {
        if (kinds.size() >= MAX_NODES) {
            overflowCounter[0]++;
            return -1;
        }
        int idx = kinds.size();
        kinds.add(kind);
        whats.add(what);
        amounts.add(amount);
        parents.add(parentIndex);
        flags.add(flag);
        nodePatternId.add(patId);
        return idx;
    }

    @Nullable
    private static CraftingTreePlan buildFallbackTopology(ICraftingPlan plan) {
        Object2LongMap<IPatternDetails> map = plan.patternTimes();
        int n = map.size();
        if (n == 0) {
            return null;
        }
        var patterns = new IPatternDetails[n];
        var planned = new long[n];
        var producersByKey = new AEKeyObjectMap<AEKey, IntArrayList>();
        int idx = 0;
        for (var entry : map.object2LongEntrySet()) {
            var pat = entry.getKey();
            patterns[idx] = pat;
            planned[idx] = entry.getLongValue();
            for (var out : pat.getOutputs()) {
                producersByKey.computeIfAbsent(out.what(), k -> new IntArrayList(1)).add(idx);
            }
            idx++;
        }
        var children = new int[n][];
        var inDegree = new int[n];
        var tmp = new IntArrayList(4);
        for (int i = 0; i < n; i++) {
            tmp.clear();
            for (var input : patterns[i].getInputs()) {
                for (var stack : input.getPossibleInputs()) {
                    var producers = producersByKey.get(stack.what());
                    if (producers == null) {
                        continue;
                    }
                    for (int p = 0, pn = producers.size(); p < pn; p++) {
                        int childId = producers.getInt(p);
                        if (childId != i && !tmp.contains(childId)) {
                            tmp.add(childId);
                            inDegree[childId]++;
                        }
                    }
                }
            }
            children[i] = tmp.isEmpty() ? new int[0] : tmp.toIntArray();
        }
        tmp.clear();
        var rootProducers = producersByKey.get(plan.finalOutput().what());
        if (rootProducers != null) {
            for (int i = 0, rn = rootProducers.size(); i < rn; i++) {
                tmp.add(rootProducers.getInt(i));
            }
        }
        if (tmp.isEmpty()) {
            for (int i = 0; i < n; i++) {
                if (inDegree[i] == 0) {
                    tmp.add(i);
                }
            }
            if (tmp.isEmpty()) {
                tmp.add(0);
            }
        }
        return new CraftingTreePlan(patterns, planned, children, tmp.toIntArray());
    }

    public record Node(byte kind, AEKey what, long amount, int parentIndex, byte flags) {
        public boolean isMissing() {
            return (flags & FLAG_MISSING) != 0;
        }

        public boolean hasMissing() {
            return (flags & FLAG_HAS_MISSING) != 0;
        }

        public boolean isSharedRef() {
            return (flags & FLAG_SHARED_REF) != 0;
        }
    }
}

package com.gto.ae.client.gui.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyIntMap;
import appeng.api.stacks.AEKeyLongMap;
import appeng.api.stacks.AEKeyObjectMap;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.StackWithBounds;

import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.crafting.tree.CraftingTreeDelta;
import com.gto.ae.crafting.tree.CraftingTreeSnapshot;

/**
 * Interactive pan/zoom DAG renderer for live crafting jobs inside {@code CraftingCPUScreen}. Supports subtree-aligned
 * layout, subtree folding, hide-completed filter, fit-to-view, search-to-jump, expanded full-window canvas, and live
 * machine progress bars.
 */
public final class CraftingTreeRenderer {

    private static final int CARD_WIDTH = 86;
    private static final int CARD_BODY_HEIGHT = 26;
    private static final int CHIP_HEIGHT = 13;
    private static final int CARD_HEIGHT = CARD_BODY_HEIGHT + CHIP_HEIGHT;
    private static final int H_GAP = 14;
    private static final int V_GAP = 22;
    private static final float MIN_ZOOM = 0.25f;
    private static final float MAX_ZOOM = 2.0f;
    private static final long DOUBLE_CLICK_MS = 320L;

    private static final int BTN_H = 12;
    private static final int BTN_GAP = 3;

    private static final int BG_VIEWPORT = 0xFF1A1A1E;
    private static final int BG_EXPANDED_BACKDROP = 0xC80C0D10;
    private static final int BORDER_VIEWPORT = 0xFF3E3E46;
    private static final int EDGE_NORMAL = 0xFF6A6F7A;
    private static final int EDGE_HIGHLIGHT = 0xFFE6C25A;

    private static final int CARD_BG_ACTIVE = 0xFF1F3B2B;
    private static final int CARD_BORDER_ACTIVE = 0xFF4CC37A;
    private static final int CARD_BG_QUEUED = 0xFF3B311B;
    private static final int CARD_BORDER_QUEUED = 0xFFD9A641;
    private static final int CARD_BG_DONE = 0xFF26282E;
    private static final int CARD_BORDER_DONE = 0xFF555A64;
    private static final int CARD_BORDER_MATCH = 0xFFFFD84D;
    private static final int CARD_BORDER_HOVER = 0xFFFFFFFF;
    private static final int CHIP_BG_MACHINE = 0xFF1E2D3D;
    private static final int CHIP_BG_PROVIDER = 0xFF2E2A20;
    private static final int CHIP_BG_PROBLEM = 0xFF4F1D1D;
    private static final int CHIP_BG_HOVER = 0xFF36506B;
    private static final int CHIP_PROGRESS_WORKING = 0x554CC37A;
    private static final int CHIP_PROGRESS_PROBLEM = 0x55E05252;

    @FunctionalInterface
    public interface HighlightCallback {
        void highlight(int nodeId, int chipIndex);
    }

    private final AEBaseScreen<?> screen;
    private final HighlightCallback onHighlightTarget;
    private final int relX;
    private final int relY;
    private int width;
    private int height;

    @Nullable
    private UUID jobId;
    @Nullable
    private GenericStack finalOutput;
    private byte flags;
    private boolean truncated;
    private int totalNodeCount;
    private int[] rootNodeIds = new int[0];
    private CraftingTreeSnapshot.Node[] nodes = new CraftingTreeSnapshot.Node[0];
    private long[] remaining = new long[0];
    private long[] submitted = new long[0];
    @SuppressWarnings("unchecked")
    private ObjectArrayList<CraftingTreeSnapshot.MachineChip>[] nodeMachines = new ObjectArrayList[0];
    private int[] nodeX = new int[0];
    private int[] nodeY = new int[0];
    private boolean[] primaryWaitingOwner = new boolean[0];
    private boolean[] collapsed = new boolean[0];
    private boolean[] visible = new boolean[0];
    private String[] nodeTopText = new String[0];
    private int[] nodeTopColor = new int[0];
    private String[] nodeBottomText = new String[0];
    private int[] nodeBottomColor = new int[0];
    private String[] chipLabel = new String[0];
    private String[] foldBadge = new String[0];
    private final AEKeyLongMap<AEKey> waiting = new AEKeyLongMap<>();
    private final AEKeyIntMap<AEKey> outputProducerCount = new AEKeyIntMap<>();
    private final AEKeyObjectMap<AEKey, String> lowerNameCache = new AEKeyObjectMap<>();
    private final IntArrayList searchMatches = new IntArrayList();
    private int searchCursor = -1;
    private String nextMatchLabel = "";
    private String labelHideDone = "";
    private String labelFit = "";
    private String labelScreenshot = "";
    private String labelExpand = "";
    private String labelCollapse = "";
    @Nullable
    private Component cachedEmptyText;
    @Nullable
    private Component cachedHintText;
    @Nullable
    private Component cachedLegacyNotice;
    @Nullable
    private Component cachedTruncatedNotice;
    private int[] spanParent = new int[0];
    private int activeMatchNodeId = -1;

    private boolean expanded;
    private boolean hideCompleted;
    private float panX;
    private float panY;
    private float zoom = 1.0f;
    private boolean dragging;
    private double lastDragX;
    private double lastDragY;
    private long lastClickTime;
    private int lastClickedNode = -1;
    private String searchTerm = "";

    private int hoveredNodeId = -1;
    private boolean hoveredChip;
    @Nullable
    private StackWithBounds hoveredStack;

    // Toolbar button hit rects in screen coordinates (updated during render)
    private int btnHideX, btnHideW;
    private int btnFitX, btnFitW;
    private int btnShotX, btnShotW;
    private int btnExpandX, btnExpandW;
    private int btnNextX, btnNextW;
    private int btnY;

    public CraftingTreeRenderer(AEBaseScreen<?> screen, HighlightCallback onHighlightTarget, int relX, int relY,
            int width, int height) {
        this.screen = screen;
        this.onHighlightTarget = onHighlightTarget;
        this.relX = relX;
        this.relY = relY;
        this.width = width;
        this.height = height;
    }

    public void setSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void setExpanded(boolean expanded) {
        if (this.expanded == expanded) {
            return;
        }
        this.expanded = expanded;
        fitToView();
    }

    public void setSearchTerm(String term) {
        var normalized = term == null ? "" : term.strip().toLowerCase(Locale.ROOT);
        if (!this.searchTerm.equals(normalized)) {
            this.searchTerm = normalized;
            rebuildSearchMatches();
        }
    }

    public Rect2i getExpandedViewportRect() {
        return new Rect2i(getViewportAbsX(), getViewportAbsY(), getViewportWidth(), getViewportHeight());
    }

    public boolean jumpToSearchMatch(boolean forward) {
        if (searchMatches.isEmpty()) {
            return false;
        }
        if (forward) {
            searchCursor = (searchCursor + 1) % searchMatches.size();
        } else {
            searchCursor = searchCursor <= 0 ? searchMatches.size() - 1 : searchCursor - 1;
        }
        int targetId = searchMatches.getInt(searchCursor);
        activeMatchNodeId = targetId;
        refreshNextMatchLabel();
        if (targetId < 0 || targetId >= nodes.length) {
            return false;
        }
        if (!visible[targetId]) {
            boolean unfolded = false;
            int cur = targetId < spanParent.length ? spanParent[targetId] : -1;
            int guard = nodes.length;
            while (cur >= 0 && cur < nodes.length && guard-- > 0) {
                if (collapsed[cur]) {
                    collapsed[cur] = false;
                    unfolded = true;
                }
                cur = spanParent[cur];
            }
            if (unfolded) {
                layoutNodes();
            }
        }
        if (visible[targetId]) {
            focusNode(targetId);
            return true;
        }
        return false;
    }

    public void saveScreenshot() {
        if (!hasJob()) {
            return;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = 0; i < nodes.length; i++) {
            if (!visible[i]) {
                continue;
            }
            int ch = nodeMachines[i].isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT;
            if (nodeX[i] < minX) {
                minX = nodeX[i];
            }
            if (nodeY[i] < minY) {
                minY = nodeY[i];
            }
            if (nodeX[i] + CARD_WIDTH > maxX) {
                maxX = nodeX[i] + CARD_WIDTH;
            }
            if (nodeY[i] + ch > maxY) {
                maxY = nodeY[i] + ch;
            }
        }
        if (minX == Integer.MAX_VALUE) {
            return;
        }
        CraftingTreeScreenshot.captureAndSave(minX, minY, maxX, maxY,
                g -> drawTreeContent(g, Minecraft.getInstance().font, true));
    }

    private void refreshNextMatchLabel() {
        if (searchMatches.isEmpty()) {
            nextMatchLabel = "";
            return;
        }
        int cur = searchCursor >= 0 ? searchCursor + 1 : 0;
        nextMatchLabel = cur + "/" + searchMatches.size();
    }

    private void ensureToolbarLabels() {
        if (!labelHideDone.isEmpty()) {
            return;
        }
        labelHideDone = ExtendedLangs.CraftingTreeBtnHideDone.text().getString();
        labelFit = ExtendedLangs.CraftingTreeBtnFit.text().getString();
        labelScreenshot = ExtendedLangs.CraftingTreeBtnScreenshot.text().getString();
        labelExpand = ExtendedLangs.CraftingTreeBtnExpand.text().getString();
        labelCollapse = ExtendedLangs.CraftingTreeBtnCollapse.text().getString();
        cachedEmptyText = ExtendedLangs.CraftingTreeEmpty.text();
        cachedHintText = ExtendedLangs.CraftingTreeControlsHint.text();
        cachedLegacyNotice = ExtendedLangs.CraftingTreeLegacy.text().withStyle(ChatFormatting.YELLOW);
    }

    public boolean hasJob() {
        return jobId != null && nodes.length > 0;
    }

    public void applySnapshot(CraftingTreeSnapshot snapshot) {
        boolean sameJob = snapshot.jobId != null && snapshot.jobId.equals(this.jobId);
        boolean[] prevCollapsed = sameJob ? this.collapsed : null;

        this.jobId = snapshot.jobId;
        this.finalOutput = snapshot.finalOutput;
        this.flags = snapshot.flags;
        this.truncated = snapshot.truncated;
        this.totalNodeCount = snapshot.totalNodeCount;
        this.rootNodeIds = snapshot.rootNodeIds;

        int n = snapshot.nodes.size();
        this.nodes = new CraftingTreeSnapshot.Node[n];
        this.remaining = new long[n];
        this.submitted = new long[n];
        @SuppressWarnings("unchecked")
        ObjectArrayList<CraftingTreeSnapshot.MachineChip>[] machinesArr = new ObjectArrayList[n];
        this.nodeMachines = machinesArr;
        this.primaryWaitingOwner = new boolean[n];
        this.collapsed = new boolean[n];
        this.visible = new boolean[n];
        this.nodeTopText = new String[n];
        this.nodeTopColor = new int[n];
        this.nodeBottomText = new String[n];
        this.nodeBottomColor = new int[n];
        this.chipLabel = new String[n];
        this.foldBadge = new String[n];
        this.outputProducerCount.clear();

        for (int i = 0; i < n; i++) {
            var node = snapshot.nodes.get(i);
            this.nodes[i] = node;
            this.remaining[i] = node.remainingExecutions();
            this.submitted[i] = node.submittedExecutions();
            this.nodeMachines[i] = node.machines();
            if (prevCollapsed != null && i < prevCollapsed.length) {
                this.collapsed[i] = prevCollapsed[i];
            }
            int prev = this.outputProducerCount.getAmount(node.primaryOutput());
            this.outputProducerCount.set(node.primaryOutput(), prev + 1);
            if (prev == 0) {
                this.primaryWaitingOwner[i] = true;
            }
            this.foldBadge[i] = node.childNodeIds().length > 0 ? "+" + node.childNodeIds().length : "";
        }

        this.waiting.clear();
        for (int i = 0, wn = snapshot.waiting.size(); i < wn; i++) {
            var entry = snapshot.waiting.get(i);
            this.waiting.set(entry.what(), entry.amount());
        }

        for (int i = 0; i < n; i++) {
            refreshNodeLabels(i);
            refreshChipLabel(i);
        }

        this.cachedTruncatedNotice = snapshot.truncated
                ? ExtendedLangs.CraftingTreeTruncated.text(n, snapshot.totalNodeCount).withStyle(ChatFormatting.GOLD)
                : null;

        layoutNodes();
        rebuildSearchMatches();
        if (!sameJob) {
            fitToView();
        }
    }

    public void applyDelta(CraftingTreeDelta delta) {
        if (this.jobId == null || !this.jobId.equals(delta.jobId)) {
            return;
        }
        boolean completionChanged = false;
        for (int i = 0, n = delta.nodeIds.size(); i < n; i++) {
            int id = delta.nodeIds.getInt(i);
            if (id >= 0 && id < this.remaining.length) {
                boolean wasDone = isNodeCompleted(id);
                this.remaining[id] = delta.remainingExecutions.getLong(i);
                this.submitted[id] = delta.submittedExecutions.getLong(i);
                refreshNodeLabels(id);
                if (hideCompleted && wasDone != isNodeCompleted(id)) {
                    completionChanged = true;
                }
            }
        }
        if (!delta.waitingUpdates.isEmpty()) {
            for (int i = 0, n = delta.waitingUpdates.size(); i < n; i++) {
                var entry = delta.waitingUpdates.get(i);
                if (entry.amount() <= 0) {
                    this.waiting.remove(entry.what());
                } else {
                    this.waiting.set(entry.what(), entry.amount());
                }
            }
            for (int i = 0; i < this.nodes.length; i++) {
                refreshNodeLabels(i);
            }
            if (hideCompleted) {
                completionChanged = true;
            }
        }
        for (int i = 0, mn = delta.machineNodeIds.size(); i < mn; i++) {
            int id = delta.machineNodeIds.getInt(i);
            if (id >= 0 && id < this.nodeMachines.length) {
                this.nodeMachines[id] = delta.machineUpdates.get(i);
                refreshChipLabel(id);
            }
        }
        if (completionChanged) {
            layoutNodes();
            rebuildSearchMatches();
        }
    }

    private boolean isNodeCompleted(int i) {
        return remaining[i] == 0 && waiting.getAmount(nodes[i].primaryOutput()) == 0;
    }

    private void refreshNodeLabels(int i) {
        var node = nodes[i];
        long rem = remaining[i];
        long sub = submitted[i];
        long waitAmt = waiting.getAmount(node.primaryOutput());

        if (rem > 0) {
            nodeTopText[i] = ExtendedLangs.CraftingTreeShortQueued.text(formatCompact(rem)).getString();
            nodeTopColor[i] = 0xFFFFD166;
        } else if (waitAmt > 0) {
            nodeTopText[i] = ExtendedLangs.CraftingTreeShortWaiting
                    .text(node.primaryOutput().formatAmount(waitAmt, AmountFormat.SLOT)).getString();
            nodeTopColor[i] = 0xFF7BE495;
        } else {
            nodeTopText[i] = ExtendedLangs.CraftingTreeShortDone.text().getString();
            nodeTopColor[i] = 0xFF9AA0A6;
        }

        if (waitAmt > 0 && rem > 0 && primaryWaitingOwner[i]) {
            nodeBottomText[i] = ExtendedLangs.CraftingTreeShortWaiting
                    .text(node.primaryOutput().formatAmount(waitAmt, AmountFormat.SLOT)).getString();
            nodeBottomColor[i] = 0xFF7BE495;
        } else if (sub > 0) {
            nodeBottomText[i] = ExtendedLangs.CraftingTreeShortSubmitted.text(formatCompact(sub)).getString();
            nodeBottomColor[i] = 0xFFB8C4D4;
        } else {
            nodeBottomText[i] = "/" + formatCompact(node.plannedExecutions());
            nodeBottomColor[i] = 0xFF8A909B;
        }
    }

    private void refreshChipLabel(int i) {
        var machines = nodeMachines[i];
        if (machines == null || machines.isEmpty()) {
            chipLabel[i] = "";
            return;
        }
        var primary = machines.get(0);
        Font font = Minecraft.getInstance().font;
        String raw = primary.displayName().getString();
        String suffix = machines.size() > 1 ? " +" + (machines.size() - 1) : "";
        int maxW = CARD_WIDTH - 18 - (suffix.isEmpty() ? 0 : font.width(suffix));
        String trimmed = font.width(raw) <= maxW ? raw : font.plainSubstrByWidth(raw, Math.max(8, maxW - 6)) + "..";
        chipLabel[i] = trimmed + suffix;
    }

    /**
     * Subtree-aligned hierarchical layout: assigns each visible node to its primary spanning-tree parent, computes
     * subtree widths bottom-up, and centers each parent over its children.
     */
    private void layoutNodes() {
        int n = nodes.length;
        this.nodeX = new int[n];
        this.nodeY = new int[n];
        if (n == 0) {
            return;
        }

        for (int i = 0; i < n; i++) {
            visible[i] = false;
        }

        var roots = new IntArrayList(Math.max(1, rootNodeIds.length));
        if (rootNodeIds.length > 0) {
            for (int r : rootNodeIds) {
                if (r >= 0 && r < n && !roots.contains(r)) {
                    roots.add(r);
                }
            }
        }
        if (roots.isEmpty()) {
            int[] inDegree = new int[n];
            for (int i = 0; i < n; i++) {
                for (int c : nodes[i].childNodeIds()) {
                    if (c >= 0 && c < n) {
                        inDegree[c]++;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                if (inDegree[i] == 0) {
                    roots.add(i);
                }
            }
            if (roots.isEmpty()) {
                roots.add(0);
            }
        }

        // When hideCompleted is enabled, keep any node that is active OR has an active descendant.
        boolean[] keepForActive = null;
        if (hideCompleted) {
            keepForActive = computeActiveSubtreeMask(n);
        }

        // Spanning-tree BFS respecting folded nodes and hideCompleted
        var spanChildren = new IntArrayList[n];
        for (int i = 0; i < n; i++) {
            spanChildren[i] = new IntArrayList(2);
        }
        int[] depth = new int[n];
        this.spanParent = new int[n];
        for (int i = 0; i < n; i++) {
            depth[i] = -1;
            this.spanParent[i] = -1;
        }

        var queue = new IntArrayList(n);
        var placedRoots = new IntArrayList(roots.size() + 2);
        for (int i = 0, rn = roots.size(); i < rn; i++) {
            int r = roots.getInt(i);
            if (depth[r] == -1) {
                depth[r] = 0;
                visible[r] = true;
                placedRoots.add(r);
                queue.add(r);
            }
        }

        int head = 0;
        while (head < queue.size()) {
            int u = queue.getInt(head++);
            if (collapsed[u]) {
                continue;
            }
            for (int v : nodes[u].childNodeIds()) {
                if (v < 0 || v >= n || depth[v] != -1) {
                    continue;
                }
                if (keepForActive != null && !keepForActive[v]) {
                    continue;
                }
                depth[v] = depth[u] + 1;
                spanParent[v] = u;
                visible[v] = true;
                spanChildren[u].add(v);
                queue.add(v);
            }
        }

        // Include any disconnected nodes (e.g., partial legacy saves) so they are never silently dropped
        for (int i = 0; i < n; i++) {
            if (depth[i] != -1) {
                continue;
            }
            if (keepForActive != null && !keepForActive[i]) {
                continue;
            }
            depth[i] = 0;
            visible[i] = true;
            placedRoots.add(i);
            queue.add(i);
            while (head < queue.size()) {
                int u = queue.getInt(head++);
                if (collapsed[u]) {
                    continue;
                }
                for (int v : nodes[u].childNodeIds()) {
                    if (v < 0 || v >= n || depth[v] != -1) {
                        continue;
                    }
                    if (keepForActive != null && !keepForActive[v]) {
                        continue;
                    }
                    depth[v] = depth[u] + 1;
                    visible[v] = true;
                    spanChildren[u].add(v);
                    queue.add(v);
                }
            }
        }

        // Compute subtree widths in reverse BFS order (bottom-up, zero recursion risk)
        int[] subWidth = new int[n];
        for (int idx = queue.size() - 1; idx >= 0; idx--) {
            int u = queue.getInt(idx);
            var sc = spanChildren[u];
            if (sc.isEmpty()) {
                subWidth[u] = 1;
            } else {
                int sum = 0;
                for (int j = 0, cn = sc.size(); j < cn; j++) {
                    sum += subWidth[sc.getInt(j)];
                }
                subWidth[u] = Math.max(1, sum);
            }
        }

        int strideX = CARD_WIDTH + H_GAP;
        int strideY = CARD_HEIGHT + V_GAP;
        int totalRootSlots = 0;
        for (int i = 0, rn = placedRoots.size(); i < rn; i++) {
            totalRootSlots += subWidth[placedRoots.getInt(i)];
        }
        int cursorX = -(totalRootSlots * strideX - H_GAP) / 2;

        // Place subtrees top-down using an explicit stack
        var stackNode = new IntArrayList(n);
        var stackLeftX = new IntArrayList(n);
        for (int i = 0, rn = placedRoots.size(); i < rn; i++) {
            int r = placedRoots.getInt(i);
            int spanPx = subWidth[r] * strideX - H_GAP;
            stackNode.add(r);
            stackLeftX.add(cursorX);
            cursorX += spanPx + H_GAP;
        }

        while (!stackNode.isEmpty()) {
            int last = stackNode.size() - 1;
            int u = stackNode.removeInt(last);
            int leftX = stackLeftX.removeInt(last);
            int spanPx = subWidth[u] * strideX - H_GAP;
            nodeX[u] = leftX + (spanPx - CARD_WIDTH) / 2;
            nodeY[u] = depth[u] * strideY;

            var sc = spanChildren[u];
            int childCursor = leftX;
            for (int j = 0, cn = sc.size(); j < cn; j++) {
                int c = sc.getInt(j);
                int cSpan = subWidth[c] * strideX - H_GAP;
                stackNode.add(c);
                stackLeftX.add(childCursor);
                childCursor += cSpan + H_GAP;
            }
        }
    }

    /**
     * Marks every node that is still active or can reach an active descendant (reverse BFS on parent edges).
     */
    private boolean[] computeActiveSubtreeMask(int n) {
        var parents = new IntArrayList[n];
        for (int i = 0; i < n; i++) {
            parents[i] = new IntArrayList(1);
        }
        for (int u = 0; u < n; u++) {
            for (int v : nodes[u].childNodeIds()) {
                if (v >= 0 && v < n) {
                    parents[v].add(u);
                }
            }
        }
        var keep = new boolean[n];
        var q = new IntArrayList(n);
        for (int i = 0; i < n; i++) {
            if (!isNodeCompleted(i)) {
                keep[i] = true;
                q.add(i);
            }
        }
        int h = 0;
        while (h < q.size()) {
            int cur = q.getInt(h++);
            var ps = parents[cur];
            for (int j = 0, pn = ps.size(); j < pn; j++) {
                int p = ps.getInt(j);
                if (!keep[p]) {
                    keep[p] = true;
                    q.add(p);
                }
            }
        }
        return keep;
    }

    private void rebuildSearchMatches() {
        searchMatches.clear();
        searchCursor = -1;
        activeMatchNodeId = -1;
        if (searchTerm.isEmpty()) {
            nextMatchLabel = "";
            return;
        }
        for (int i = 0; i < nodes.length; i++) {
            if (matchesSearch(nodes[i].primaryOutput()) && (!hideCompleted || visible[i])) {
                searchMatches.add(i);
            }
        }
        refreshNextMatchLabel();
    }

    public void fitToView() {
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        if (!hasJob()) {
            this.zoom = 1.0f;
            this.panX = vw * 0.5f;
            this.panY = 18.0f;
            return;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = 0; i < nodes.length; i++) {
            if (!visible[i]) {
                continue;
            }
            int ch = nodeMachines[i].isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT;
            if (nodeX[i] < minX)
                minX = nodeX[i];
            if (nodeY[i] < minY)
                minY = nodeY[i];
            if (nodeX[i] + CARD_WIDTH > maxX)
                maxX = nodeX[i] + CARD_WIDTH;
            if (nodeY[i] + ch > maxY)
                maxY = nodeY[i] + ch;
        }
        if (minX == Integer.MAX_VALUE) {
            this.zoom = 1.0f;
            this.panX = vw * 0.5f;
            this.panY = 20.0f;
            return;
        }
        float contentW = Math.max(1, maxX - minX);
        float contentH = Math.max(1, maxY - minY);
        float availW = Math.max(40, vw - 20);
        float availH = Math.max(40, vh - 34);
        this.zoom = Math.max(MIN_ZOOM, Math.min(1.0f, Math.min(availW / contentW, availH / contentH)));
        this.panX = (vw - contentW * zoom) * 0.5f - minX * zoom;
        this.panY = 18.0f + Math.max(0f, (availH - contentH * zoom) * 0.35f) - minY * zoom;
    }

    private void focusNode(int id) {
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        if (this.zoom < 0.85f) {
            this.zoom = 1.0f;
        }
        this.panX = vw * 0.5f - (nodeX[id] + CARD_WIDTH * 0.5f) * zoom;
        this.panY = vh * 0.5f - (nodeY[id] + CARD_HEIGHT * 0.5f) * zoom;
    }

    private int getViewportAbsX() {
        return expanded ? 12 : screen.getGuiLeft() + relX;
    }

    private int getViewportAbsY() {
        return expanded ? 12 : screen.getGuiTop() + relY;
    }

    private int getViewportWidth() {
        return expanded ? Math.max(160, screen.width - 24) : width;
    }

    private int getViewportHeight() {
        return expanded ? Math.max(120, screen.height - 24) : height;
    }

    public boolean isInside(double mouseX, double mouseY) {
        int absX = getViewportAbsX();
        int absY = getViewportAbsY();
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        return mouseX >= absX && mouseX < absX + vw && mouseY >= absY && mouseY < absY + vh;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!isInside(mouseX, mouseY)) {
            return false;
        }
        if (button == 0 && handleToolbarClick(mouseX, mouseY)) {
            return true;
        }
        if (button == 2 && hoveredNodeId >= 0) {
            toggleCollapse(hoveredNodeId);
            return true;
        }
        if (button == 0) {
            if (hoveredNodeId >= 0 && hoveredChip && hoveredNodeId < nodeMachines.length) {
                var machines = nodeMachines[hoveredNodeId];
                if (machines != null && !machines.isEmpty()) {
                    if (Screen.hasShiftDown()) {
                        onHighlightTarget.highlight(hoveredNodeId, -1);
                    } else {
                        onHighlightTarget.highlight(hoveredNodeId, 0);
                    }
                    return true;
                }
            }
            if (hoveredNodeId >= 0 && !hoveredChip) {
                long now = System.currentTimeMillis();
                if (lastClickedNode == hoveredNodeId && now - lastClickTime <= DOUBLE_CLICK_MS) {
                    toggleCollapse(hoveredNodeId);
                    lastClickedNode = -1;
                    return true;
                }
                lastClickedNode = hoveredNodeId;
                lastClickTime = now;
            }
            dragging = true;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (button == 1) {
            fitToView();
            return true;
        }
        return false;
    }

    private boolean handleToolbarClick(double mouseX, double mouseY) {
        if (mouseY < btnY || mouseY >= btnY + BTN_H) {
            return false;
        }
        if (mouseX >= btnExpandX && mouseX < btnExpandX + btnExpandW) {
            setExpanded(!expanded);
            return true;
        }
        if (mouseX >= btnShotX && mouseX < btnShotX + btnShotW) {
            saveScreenshot();
            return true;
        }
        if (mouseX >= btnFitX && mouseX < btnFitX + btnFitW) {
            fitToView();
            return true;
        }
        if (mouseX >= btnHideX && mouseX < btnHideX + btnHideW) {
            hideCompleted = !hideCompleted;
            layoutNodes();
            rebuildSearchMatches();
            fitToView();
            return true;
        }
        if (btnNextW > 0 && mouseX >= btnNextX && mouseX < btnNextX + btnNextW) {
            jumpToSearchMatch(true);
            return true;
        }
        return false;
    }

    private void toggleCollapse(int nodeId) {
        if (nodeId < 0 || nodeId >= nodes.length || nodes[nodeId].childNodeIds().length == 0) {
            return;
        }
        collapsed[nodeId] = !collapsed[nodeId];
        layoutNodes();
        rebuildSearchMatches();
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && dragging) {
            dragging = false;
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (button == 0 && dragging) {
            panX += (float) (mouseX - lastDragX);
            panY += (float) (mouseY - lastDragY);
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isInside(mouseX, mouseY)) {
            return false;
        }
        float oldZoom = zoom;
        float factor = delta > 0 ? 1.15f : 1.0f / 1.15f;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, oldZoom * factor));
        float localX = (float) (mouseX - getViewportAbsX());
        float localY = (float) (mouseY - getViewportAbsY());
        float ratio = zoom / oldZoom;
        panX = localX - (localX - panX) * ratio;
        panY = localY - (localY - panY) * ratio;
        return true;
    }

    /**
     * Renders inside {@code CraftingCPUScreen.drawFG} (origin at guiLeft, guiTop) when not expanded, or in screen space
     * (origin at 0, 0) when expanded.
     */
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, boolean screenSpace) {
        ensureToolbarLabels();
        Font font = Minecraft.getInstance().font;
        hoveredNodeId = -1;
        hoveredChip = false;
        hoveredStack = null;

        int absX = getViewportAbsX();
        int absY = getViewportAbsY();
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        int drawX = screenSpace ? absX : relX;
        int drawY = screenSpace ? absY : relY;

        if (expanded && screenSpace) {
            guiGraphics.fill(0, 0, screen.width, screen.height, BG_EXPANDED_BACKDROP);
        }

        guiGraphics.fill(drawX, drawY, drawX + vw, drawY + vh, BG_VIEWPORT);
        guiGraphics.renderOutline(drawX, drawY, vw, vh, BORDER_VIEWPORT);

        if (!hasJob()) {
            int textW = font.width(cachedEmptyText);
            guiGraphics.drawString(font, cachedEmptyText, drawX + (vw - textW) / 2, drawY + vh / 2 - 4, 0xFF9AA0A6,
                    false);
            drawToolbar(guiGraphics, font, absX, absY, drawX, drawY, vw, mouseX, mouseY);
            return;
        }

        // Hit-test visible nodes in world space (skip if hovering toolbar)
        int toolbarLeft = btnNextW > 0 ? btnNextX : btnHideX;
        boolean overToolbar = mouseY >= btnY && mouseY < btnY + BTN_H && mouseX >= toolbarLeft - 4;
        if (isInside(mouseX, mouseY) && !overToolbar) {
            float worldX = (mouseX - absX - panX) / zoom;
            float worldY = (mouseY - absY - panY) / zoom;
            for (int i = nodes.length - 1; i >= 0; i--) {
                if (!visible[i]) {
                    continue;
                }
                int cardH = nodeMachines[i].isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT;
                if (worldX >= nodeX[i] && worldX < nodeX[i] + CARD_WIDTH
                        && worldY >= nodeY[i] && worldY < nodeY[i] + cardH) {
                    hoveredNodeId = i;
                    hoveredChip = !nodeMachines[i].isEmpty() && worldY >= nodeY[i] + CARD_BODY_HEIGHT;
                    int sx = absX + Math.round(panX + nodeX[i] * zoom);
                    int sy = absY + Math.round(panY + nodeY[i] * zoom);
                    int sw = Math.max(1, Math.round(CARD_WIDTH * zoom));
                    int sh = Math.max(1, Math.round(CARD_BODY_HEIGHT * zoom));
                    var node = nodes[i];
                    long displayAmount = Math.max(1L, node.plannedExecutions() * Math.max(1L, node.outputPerCraft()));
                    hoveredStack = new StackWithBounds(new GenericStack(node.primaryOutput(), displayAmount),
                            new Rect2i(sx, sy, sw, sh));
                    break;
                }
            }
        }

        guiGraphics.enableScissor(absX + 1, absY + 1, absX + vw - 1, absY + vh - 1);
        var pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(drawX + panX, drawY + panY, 0);
        pose.scale(zoom, zoom, 1.0f);

        drawTreeContent(guiGraphics, font, false);

        pose.popPose();
        guiGraphics.disableScissor();

        // Status banners at top-left
        int bannerY = drawY + 3;
        if (cachedTruncatedNotice != null) {
            guiGraphics.drawString(font, cachedTruncatedNotice, drawX + 4, bannerY, 0xFFFFD166, true);
            bannerY += 10;
        }
        if ((flags & CraftingTreeSnapshot.FLAG_LEGACY_INCOMPLETE) != 0) {
            guiGraphics.drawString(font, cachedLegacyNotice, drawX + 4, bannerY, 0xFFFFE066, true);
        }

        drawToolbar(guiGraphics, font, absX, absY, drawX, drawY, vw, mouseX, mouseY);
        guiGraphics.drawString(font, cachedHintText, drawX + 4, drawY + vh - 10, 0xFF7F8694, false);
    }

    private void drawTreeContent(GuiGraphics guiGraphics, Font font, boolean screenshotMode) {
        var pose = guiGraphics.pose();

        // 1. Draw dependency edges between visible nodes
        for (int i = 0; i < nodes.length; i++) {
            if (!visible[i] || collapsed[i]) {
                continue;
            }
            int[] children = nodes[i].childNodeIds();
            if (children.length == 0) {
                continue;
            }
            int px = nodeX[i] + CARD_WIDTH / 2;
            int py = nodeY[i] + (nodeMachines[i].isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT);
            for (int childId : children) {
                if (childId < 0 || childId >= nodes.length || !visible[childId]) {
                    continue;
                }
                int cx = nodeX[childId] + CARD_WIDTH / 2;
                int cy = nodeY[childId];
                int midY = (py + cy) / 2;
                int color = (!screenshotMode && (i == hoveredNodeId || childId == hoveredNodeId)) ? EDGE_HIGHLIGHT
                        : EDGE_NORMAL;
                drawSegment(guiGraphics, px, py, px, midY, color);
                drawSegment(guiGraphics, px, midY, cx, midY, color);
                drawSegment(guiGraphics, cx, midY, cx, cy, color);
            }
        }

        // 2. Draw visible step cards
        var mc = Minecraft.getInstance();
        for (int i = 0; i < nodes.length; i++) {
            if (!visible[i]) {
                continue;
            }
            var node = nodes[i];
            int x = nodeX[i];
            int y = nodeY[i];
            long rem = remaining[i];
            long sub = submitted[i];
            long waitAmt = waiting.getAmount(node.primaryOutput());
            boolean active = waitAmt > 0 || (rem > 0 && sub > 0);
            boolean queued = rem > 0;
            boolean completed = !active && !queued;
            boolean matchesSearch = !screenshotMode && matchesSearch(node.primaryOutput());

            int bg = active ? CARD_BG_ACTIVE : (queued ? CARD_BG_QUEUED : CARD_BG_DONE);
            int border = (!screenshotMode && i == hoveredNodeId) ? CARD_BORDER_HOVER
                    : ((!screenshotMode && i == activeMatchNodeId) ? 0xFF55FFFF
                            : (matchesSearch ? CARD_BORDER_MATCH
                                    : (active ? CARD_BORDER_ACTIVE
                                            : (queued ? CARD_BORDER_QUEUED : CARD_BORDER_DONE))));

            var machines = nodeMachines[i];
            int cardH = machines.isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT;
            guiGraphics.fill(x, y, x + CARD_WIDTH, y + CARD_BODY_HEIGHT, bg);

            if (!machines.isEmpty()) {
                var primaryChip = machines.get(0);
                boolean isProblem = !completed && primaryChip.machineStatus() == CraftingTreeSnapshot.STATUS_PROBLEM;
                int chipBg = (!screenshotMode && i == hoveredNodeId && hoveredChip) ? CHIP_BG_HOVER
                        : (isProblem ? CHIP_BG_PROBLEM
                                : (primaryChip.targetKind() == CraftingTreeSnapshot.KIND_MACHINE ? CHIP_BG_MACHINE
                                        : CHIP_BG_PROVIDER));
                guiGraphics.fill(x, y + CARD_BODY_HEIGHT, x + CARD_WIDTH, y + cardH, chipBg);

                // Live machine recipe progress bar fill (suppressed once step is completed so progress never freezes)
                if (!completed && primaryChip.progress() > 0f) {
                    int fillW = Math.min(CARD_WIDTH - 2,
                            Math.max(1, Math.round((CARD_WIDTH - 2) * primaryChip.progress())));
                    int progColor = isProblem ? CHIP_PROGRESS_PROBLEM : CHIP_PROGRESS_WORKING;
                    guiGraphics.fill(x + 1, y + CARD_BODY_HEIGHT + 1, x + 1 + fillW, y + cardH - 1, progColor);
                }

                guiGraphics.fill(x + 1, y + CARD_BODY_HEIGHT, x + CARD_WIDTH - 1, y + CARD_BODY_HEIGHT + 1,
                        BORDER_VIEWPORT);

                if (primaryChip.icon() != null) {
                    pose.pushPose();
                    pose.translate(x + 3, y + CARD_BODY_HEIGHT + 2, 0);
                    pose.scale(0.5625f, 0.5625f, 1.0f);
                    AEKeyRendering.drawInGui(mc, guiGraphics, 0, 0, primaryChip.icon());
                    pose.popPose();
                }
                int chipTextColor = isProblem ? 0xFFFF8888
                        : (primaryChip.targetKind() == CraftingTreeSnapshot.KIND_MACHINE ? 0xFFAAD4FF : 0xFFE6D29A);
                guiGraphics.drawString(font, chipLabel[i], x + 15, y + CARD_BODY_HEIGHT + 3, chipTextColor, false);
            }

            guiGraphics.renderOutline(x, y, CARD_WIDTH, cardH, border);
            AEKeyRendering.drawInGui(mc, guiGraphics, x + 4, y + 5, node.primaryOutput());

            int textX = x + 23;
            guiGraphics.drawString(font, nodeTopText[i], textX, y + 4, nodeTopColor[i], false);
            guiGraphics.drawString(font, nodeBottomText[i], textX, y + 14, nodeBottomColor[i], false);

            if (collapsed[i] && !foldBadge[i].isEmpty()) {
                int bw = font.width(foldBadge[i]);
                guiGraphics.fill(x + CARD_WIDTH - bw - 4, y + 1, x + CARD_WIDTH - 1, y + 10, 0xCC334466);
                guiGraphics.drawString(font, foldBadge[i], x + CARD_WIDTH - bw - 2, y + 2, 0xFFE6F0FF, false);
            }
        }
    }

    private void drawToolbar(GuiGraphics g, Font font, int absX, int absY, int drawX, int drawY, int vw, int mouseX,
            int mouseY) {
        ensureToolbarLabels();
        String expandTxt = expanded ? labelCollapse : labelExpand;

        btnY = absY + 3;
        int drawBtnY = drawY + 3;

        btnExpandW = font.width(expandTxt) + 6;
        btnExpandX = absX + vw - btnExpandW - 3;
        drawMiniButton(g, font, drawX + (btnExpandX - absX), drawBtnY, btnExpandW, expandTxt, expanded,
                isOver(mouseX, mouseY, btnExpandX, btnY, btnExpandW, BTN_H));

        btnShotW = font.width(labelScreenshot) + 6;
        btnShotX = btnExpandX - btnShotW - BTN_GAP;
        drawMiniButton(g, font, drawX + (btnShotX - absX), drawBtnY, btnShotW, labelScreenshot, false,
                isOver(mouseX, mouseY, btnShotX, btnY, btnShotW, BTN_H));

        btnFitW = font.width(labelFit) + 6;
        btnFitX = btnShotX - btnFitW - BTN_GAP;
        drawMiniButton(g, font, drawX + (btnFitX - absX), drawBtnY, btnFitW, labelFit, false,
                isOver(mouseX, mouseY, btnFitX, btnY, btnFitW, BTN_H));

        btnHideW = font.width(labelHideDone) + 6;
        btnHideX = btnFitX - btnHideW - BTN_GAP;
        drawMiniButton(g, font, drawX + (btnHideX - absX), drawBtnY, btnHideW, labelHideDone, hideCompleted,
                isOver(mouseX, mouseY, btnHideX, btnY, btnHideW, BTN_H));

        if (!nextMatchLabel.isEmpty()) {
            btnNextW = font.width(nextMatchLabel) + 6;
            btnNextX = btnHideX - btnNextW - BTN_GAP;
            drawMiniButton(g, font, drawX + (btnNextX - absX), drawBtnY, btnNextW, nextMatchLabel, true,
                    isOver(mouseX, mouseY, btnNextX, btnY, btnNextW, BTN_H));
        } else {
            btnNextW = 0;
        }
    }

    private static void drawMiniButton(GuiGraphics g, Font font, int x, int y, int w, String label, boolean active,
            boolean hovered) {
        int bg = hovered ? 0xE044556E : (active ? 0xD02A4B3C : 0xCC262830);
        int border = active ? 0xFF4CC37A : (hovered ? 0xFF9FB4CC : 0xFF4B4F5A);
        g.fill(x, y, x + w, y + BTN_H, bg);
        g.renderOutline(x, y, w, BTN_H, border);
        g.drawString(font, label, x + 3, y + 2, 0xFFE6EBF2, false);
    }

    private static boolean isOver(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Nullable
    public List<Component> getTooltip(int mouseX, int mouseY) {
        if (hoveredNodeId < 0 || hoveredNodeId >= nodes.length) {
            return null;
        }
        var node = nodes[hoveredNodeId];
        var lines = new ArrayList<Component>(AEKeyRendering.getTooltip(node.primaryOutput()));
        long rem = remaining[hoveredNodeId];
        long sub = submitted[hoveredNodeId];
        long waitAmt = waiting.getAmount(node.primaryOutput());

        lines.add(ExtendedLangs.CraftingTreePlanned.text(node.plannedExecutions()).withStyle(ChatFormatting.GRAY));
        if (rem > 0) {
            lines.add(ExtendedLangs.CraftingTreeQueued.text(rem).withStyle(ChatFormatting.GOLD));
        }
        if (sub > 0) {
            lines.add(ExtendedLangs.CraftingTreeSubmitted.text(sub).withStyle(ChatFormatting.AQUA));
        }
        if (waitAmt > 0) {
            String formatted = node.primaryOutput().formatAmount(waitAmt, AmountFormat.FULL);
            if (outputProducerCount.getAmount(node.primaryOutput()) > 1) {
                lines.add(ExtendedLangs.CraftingTreeWaitingShared.text(formatted).withStyle(ChatFormatting.GREEN));
            } else {
                lines.add(ExtendedLangs.CraftingTreeWaiting.text(formatted).withStyle(ChatFormatting.GREEN));
            }
        } else if (rem == 0) {
            lines.add(ExtendedLangs.CraftingTreeDone.text().withStyle(ChatFormatting.DARK_GREEN));
        }

        var machines = nodeMachines[hoveredNodeId];
        if (machines != null && !machines.isEmpty()) {
            for (int i = 0, mn = machines.size(); i < mn; i++) {
                var chip = machines.get(i);
                var kindLabel = chip.targetKind() == CraftingTreeSnapshot.KIND_MACHINE
                        ? ExtendedLangs.CraftingTreeTargetMachine.text(chip.displayName())
                                .withStyle(ChatFormatting.AQUA)
                        : ExtendedLangs.CraftingTreeTargetProvider.text(chip.displayName())
                                .withStyle(ChatFormatting.YELLOW);
                lines.add(kindLabel);

                boolean stepCompleted = rem == 0 && waitAmt == 0;
                if (!stepCompleted) {
                    if (chip.machineStatus() == CraftingTreeSnapshot.STATUS_WORKING && chip.progress() >= 0f) {
                        int pct = Math.min(100, Math.round(chip.progress() * 100f));
                        lines.add(ExtendedLangs.CraftingTreeMachineWorking.text(pct).withStyle(ChatFormatting.GREEN));
                    } else if (chip.machineStatus() == CraftingTreeSnapshot.STATUS_PROBLEM) {
                        lines.add(chip.statusText() != null
                                ? chip.statusText().copy().withStyle(ChatFormatting.RED)
                                : ExtendedLangs.CraftingTreeMachineProblem.text().withStyle(ChatFormatting.RED));
                    } else if (chip.machineStatus() == CraftingTreeSnapshot.STATUS_IDLE) {
                        lines.add(ExtendedLangs.CraftingTreeMachineIdle.text().withStyle(ChatFormatting.GRAY));
                    }
                }

                var bp = chip.pos().pos();
                lines.add(ExtendedLangs.CraftingTreeChipSubmissions
                        .text(chip.submittedExecutions(), bp.getX(), bp.getY(), bp.getZ())
                        .withStyle(ChatFormatting.GRAY));
            }
            lines.add(ExtendedLangs.CraftingTreeChipClickHint.text().withStyle(ChatFormatting.DARK_GRAY));
        }

        if (node.childNodeIds().length > 0) {
            lines.add(ExtendedLangs.CraftingTreeCollapseHint.text().withStyle(ChatFormatting.DARK_GRAY));
        }
        return lines;
    }

    @Nullable
    public StackWithBounds getHoveredStack() {
        return hoveredStack;
    }

    private boolean matchesSearch(AEKey key) {
        if (searchTerm.isEmpty()) {
            return false;
        }
        var name = lowerNameCache.get(key);
        if (name == null) {
            name = key.getDisplayName().getString().toLowerCase(Locale.ROOT);
            lowerNameCache.put(key, name);
        }
        return name.contains(searchTerm);
    }

    private static void drawSegment(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        int minX = Math.min(x1, x2);
        int maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2);
        int maxY = Math.max(y1, y2);
        g.fill(minX, minY, maxX + 1, maxY + 1, color);
    }

    private static String formatCompact(long value) {
        if (value >= 1_000_000_000L) {
            return (value / 1_000_000_000L) + "G";
        }
        if (value >= 1_000_000L) {
            return (value / 1_000_000L) + "M";
        }
        if (value >= 10_000L) {
            return (value / 1_000L) + "k";
        }
        return Long.toString(value);
    }
}

package com.gto.ae.client.gui.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;

import it.unimi.dsi.fastutil.ints.IntArrayList;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyObjectMap;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.StackWithBounds;

import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.crafting.tree.CraftConfirmTreeSnapshot;

/**
 * GTNH-style interactive crafting tree renderer for {@code CraftConfirmScreen}, showing hierarchical item request nodes
 * and operation nodes (craft, stored, emitter, missing) with 3-pass missing-path highlighting, branch collapsing,
 * hide-available filtering, search-with-auto-unfold, and offscreen PNG screenshot export.
 */
public final class CraftConfirmTreeRenderer {

    private static final int NODE_SIZE = 22;
    private static final int X_SPACING = 28;
    private static final int REQ_TO_OP_GAP = 10;
    private static final int OP_TO_REQ_GAP = 14;
    private static final float MIN_ZOOM = 0.15f;
    private static final float MAX_ZOOM = 4.0f;
    private static final double DRAG_THRESHOLD_SQ = 9.0;

    private static final int BG_VIEWPORT = 0xE615161B;
    private static final int BG_EXPANDED_BACKDROP = 0xC808090C;
    private static final int BORDER_VIEWPORT = 0xFF3E424E;

    private static final int LINE_NORMAL = 0xFF5A6578;
    private static final int LINE_BLOCKED = 0xFFE69B2E;
    private static final int LINE_MISSING = 0xFFE84A4A;

    private static final int SLOT_BG_REQUEST = 0xFF202530;
    private static final int SLOT_BG_CRAFT = 0xFF1A303B;
    private static final int SLOT_BG_STORED = 0xFF1D3324;
    private static final int SLOT_BG_EMITTER = 0xFF2E223B;
    private static final int SLOT_BG_MISSING = 0xFF421818;

    private static final int BORDER_REQUEST = 0xFF6B85A8;
    private static final int BORDER_CRAFT = 0xFF4FB3D9;
    private static final int BORDER_STORED = 0xFF56B870;
    private static final int BORDER_EMITTER = 0xFFB07AE6;
    private static final int BORDER_BLOCKED = 0xFFE69B2E;
    private static final int BORDER_MISSING = 0xFFFF5555;
    private static final int BORDER_MATCH = 0xFFFFD166;
    private static final int BORDER_ACTIVE_MATCH = 0xFF55FFFF;
    private static final int BORDER_HOVER = 0xFFFFFFFF;

    private static final int SCROLLBAR_COLOR = 0xAA8896AA;
    private static final int BTN_H = 12;
    private static final int BTN_GAP = 3;

    private final AEBaseScreen<?> screen;
    private final int relX;
    private final int relY;
    private int width;
    private int height;

    private CraftConfirmTreeSnapshot snapshot = CraftConfirmTreeSnapshot.EMPTY;
    private CraftConfirmTreeSnapshot.Node[] nodes = new CraftConfirmTreeSnapshot.Node[0];
    private IntArrayList[] children = new IntArrayList[0];
    private boolean[] collapsed = new boolean[0];
    private boolean[] visible = new boolean[0];
    private int[] nodeX = new int[0];
    private int[] nodeY = new int[0];
    private String[] countText = new String[0];
    private int treeMinX;
    private int treeMinY;
    private int treeMaxX;
    private int treeMaxY;

    private float panX;
    private float panY;
    private float zoom = 1.0f;
    private boolean expanded;
    private boolean dragging;
    private double dragStartX;
    private double dragStartY;
    private double lastDragX;
    private double lastDragY;
    private int pressedNodeId = -1;

    private int hoveredNodeId = -1;
    @Nullable
    private StackWithBounds hoveredStack;

    private String searchTerm = "";
    private final AEKeyObjectMap<AEKey, String> lowerNameCache = new AEKeyObjectMap<>();
    private final IntArrayList searchMatches = new IntArrayList();
    private boolean[] isSearchMatch = new boolean[0];
    private int searchCursor = -1;
    private int activeMatchNodeId = -1;
    private String matchCountLabel = "";

    // Toolbar button bounds (screen-space pixels)
    private int btnY;
    private int btnExpandX, btnExpandW;
    private int btnShotX, btnShotW;
    private int btnFitX, btnFitW;
    private int btnExpandAllX, btnExpandAllW;
    private int btnHideAvailX, btnHideAvailW;
    private int btnNextX, btnNextW;
    private int btnPrevX, btnPrevW;

    // Cached localized strings & components (zero per-frame allocation)
    private String labelHideAvail = "";
    private String labelExpandAll = "";
    private String labelFit = "";
    private String labelScreenshot = "";
    private String labelExpand = "";
    private String labelCollapse = "";
    private String opWordCraft = "";
    private String opWordStored = "";
    private String opWordEmitter = "";
    private String opWordMissing = "";
    private String badgeStored = "";
    private String badgeEmitter = "";
    @Nullable
    private Component cachedEmptyText;
    @Nullable
    private Component cachedHintText;
    @Nullable
    private Component cachedTruncatedNotice;

    public CraftConfirmTreeRenderer(AEBaseScreen<?> screen, int relX, int relY, int width, int height) {
        this.screen = screen;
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
        if (this.expanded != expanded) {
            this.expanded = expanded;
            this.dragging = false;
            this.pressedNodeId = -1;
            if (hasTree()) {
                fitToView();
            }
        }
    }

    public Rect2i getExpandedViewportRect() {
        return new Rect2i(getViewportAbsX(), getViewportAbsY(), getViewportWidth(), getViewportHeight());
    }

    public boolean hasTree() {
        return nodes.length > 0;
    }

    public void applySnapshot(CraftConfirmTreeSnapshot snapshot) {
        this.snapshot = snapshot;
        int n = snapshot.nodes.size();
        this.nodes = new CraftConfirmTreeSnapshot.Node[n];
        this.children = new IntArrayList[n];
        this.collapsed = new boolean[n];
        this.visible = new boolean[n];
        this.nodeX = new int[n];
        this.nodeY = new int[n];
        this.countText = new String[n];
        this.isSearchMatch = new boolean[n];

        for (int i = 0; i < n; i++) {
            this.children[i] = new IntArrayList(2);
        }
        for (int i = 0; i < n; i++) {
            var node = snapshot.nodes.get(i);
            this.nodes[i] = node;
            int p = node.parentIndex();
            if (p >= 0 && p < n) {
                this.children[p].add(i);
            }
            this.countText[i] = node.kind() == CraftConfirmTreeSnapshot.KIND_CRAFT
                    ? "x" + formatCompact(node.amount())
                    : node.what().formatAmount(node.amount(), AmountFormat.SLOT);
        }

        this.cachedTruncatedNotice = snapshot.truncated
                ? ExtendedLangs.CraftingTreeTruncated.text(n, snapshot.totalNodeCount).withStyle(ChatFormatting.GOLD)
                : null;

        rebuildLayout();
        rebuildSearchMatches();
        fitToView();
    }

    public void setSearchTerm(String term) {
        var normalized = term == null ? "" : term.strip().toLowerCase(Locale.ROOT);
        if (!this.searchTerm.equals(normalized)) {
            this.searchTerm = normalized;
            rebuildSearchMatches();
            if (!searchMatches.isEmpty()) {
                jumpToSearchMatch(true);
            }
        }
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
        refreshMatchLabel();

        // GTNH behavior: auto-expand all collapsed ancestors of the matched node
        boolean unfolded = false;
        int cur = nodes[targetId].parentIndex();
        while (cur >= 0 && cur < nodes.length) {
            if (collapsed[cur]) {
                collapsed[cur] = false;
                unfolded = true;
            }
            cur = nodes[cur].parentIndex();
        }
        if (unfolded) {
            rebuildLayout();
        }
        focusNode(targetId);
        return true;
    }

    /**
     * GTNH {@code hideAvailable()}: collapses every branch that does not lead to a missing ingredient.
     */
    public void hideAvailable() {
        if (nodes.length == 0) {
            return;
        }
        for (int i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            if (node.kind() == CraftConfirmTreeSnapshot.KIND_REQUEST && !children[i].isEmpty()) {
                collapsed[i] = !node.hasMissing();
            } else {
                collapsed[i] = false;
            }
        }
        rebuildLayout();
        fitToView();
    }

    public void expandAll() {
        if (nodes.length == 0) {
            return;
        }
        for (int i = 0; i < nodes.length; i++) {
            collapsed[i] = false;
        }
        rebuildLayout();
        fitToView();
    }

    public void saveScreenshot() {
        if (!hasTree()) {
            return;
        }
        CraftingTreeScreenshot.captureAndSave(treeMinX, treeMinY, treeMaxX, treeMaxY,
                g -> drawTreeContent(g, Minecraft.getInstance().font, true));
    }

    private void rebuildSearchMatches() {
        ensureLabels();
        searchMatches.clear();
        searchCursor = -1;
        activeMatchNodeId = -1;
        for (int i = 0; i < isSearchMatch.length; i++) {
            isSearchMatch[i] = false;
        }
        if (searchTerm.isEmpty()) {
            matchCountLabel = "";
            return;
        }
        for (int i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            boolean matched;
            if (node.kind() == CraftConfirmTreeSnapshot.KIND_REQUEST) {
                matched = matchesName(node.what());
            } else {
                matched = matchesName(node.what()) || opWord(node.kind()).contains(searchTerm);
            }
            if (matched) {
                searchMatches.add(i);
                isSearchMatch[i] = true;
            }
        }
        refreshMatchLabel();
    }

    private void refreshMatchLabel() {
        if (searchMatches.isEmpty()) {
            matchCountLabel = "";
            return;
        }
        int cur = searchCursor >= 0 ? searchCursor + 1 : 0;
        matchCountLabel = cur + "/" + searchMatches.size();
    }

    private boolean matchesName(AEKey key) {
        var name = lowerNameCache.get(key);
        if (name == null) {
            name = key.getDisplayName().getString().toLowerCase(Locale.ROOT);
            lowerNameCache.put(key, name);
        }
        return name.contains(searchTerm);
    }

    private String opWord(byte kind) {
        return switch (kind) {
            case CraftConfirmTreeSnapshot.KIND_CRAFT -> opWordCraft;
            case CraftConfirmTreeSnapshot.KIND_STORED -> opWordStored;
            case CraftConfirmTreeSnapshot.KIND_EMITTER -> opWordEmitter;
            case CraftConfirmTreeSnapshot.KIND_MISSING -> opWordMissing;
            default -> "";
        };
    }

    private void ensureLabels() {
        if (!labelFit.isEmpty()) {
            return;
        }
        labelHideAvail = ExtendedLangs.CraftingTreeBtnHideAvail.text().getString();
        labelExpandAll = ExtendedLangs.CraftingTreeBtnExpandAll.text().getString();
        labelFit = ExtendedLangs.CraftingTreeBtnFit.text().getString();
        labelScreenshot = ExtendedLangs.CraftingTreeBtnScreenshot.text().getString();
        labelExpand = ExtendedLangs.CraftingTreeBtnExpand.text().getString();
        labelCollapse = ExtendedLangs.CraftingTreeBtnCollapse.text().getString();
        opWordCraft = ExtendedLangs.CraftingTreeOpCraft.text().getString().toLowerCase(Locale.ROOT);
        opWordStored = ExtendedLangs.CraftingTreeOpStored.text().getString().toLowerCase(Locale.ROOT);
        opWordEmitter = ExtendedLangs.CraftingTreeOpEmitter.text().getString().toLowerCase(Locale.ROOT);
        opWordMissing = ExtendedLangs.CraftingTreeOpMissing.text().getString().toLowerCase(Locale.ROOT);
        badgeStored = ExtendedLangs.CraftingTreeBadgeStored.text().getString();
        badgeEmitter = ExtendedLangs.CraftingTreeBadgeEmitter.text().getString();
        cachedEmptyText = ExtendedLangs.CraftingTreeConfirmEmpty.text();
        cachedHintText = ExtendedLangs.CraftingTreeConfirmControlsHint.text();
    }

    /**
     * Bottom-up subtree-width calculation followed by top-down placement (parents always precede children in
     * {@link #nodes}).
     */
    private void rebuildLayout() {
        int n = nodes.length;
        if (n == 0) {
            treeMinX = treeMinY = treeMaxX = treeMaxY = 0;
            return;
        }

        // 1. Visibility top-down
        for (int i = 0; i < n; i++) {
            int p = nodes[i].parentIndex();
            visible[i] = p < 0 || (visible[p] && !collapsed[p]);
        }

        // 2. Subtree widths bottom-up
        int[] subWidth = new int[n];
        for (int i = n - 1; i >= 0; i--) {
            if (!visible[i]) {
                continue;
            }
            var cs = children[i];
            if (collapsed[i] || cs.isEmpty()) {
                subWidth[i] = X_SPACING;
            } else {
                int sum = 0;
                for (int j = 0, cn = cs.size(); j < cn; j++) {
                    sum += subWidth[cs.getInt(j)];
                }
                subWidth[i] = Math.max(X_SPACING, sum);
            }
        }

        // 3. Place top-down centering each parent over its children span
        int[] spanLeft = new int[n];
        spanLeft[0] = -subWidth[0] / 2;
        nodeX[0] = spanLeft[0] + (subWidth[0] - NODE_SIZE) / 2;
        nodeY[0] = 0;

        treeMinX = nodeX[0];
        treeMinY = nodeY[0];
        treeMaxX = nodeX[0] + NODE_SIZE;
        treeMaxY = nodeY[0] + NODE_SIZE;

        for (int i = 0; i < n; i++) {
            if (!visible[i] || collapsed[i]) {
                continue;
            }
            var cs = children[i];
            if (cs.isEmpty()) {
                continue;
            }
            int childCursor = spanLeft[i];
            int yGap = nodes[i].kind() == CraftConfirmTreeSnapshot.KIND_REQUEST ? REQ_TO_OP_GAP : OP_TO_REQ_GAP;
            int childY = nodeY[i] + NODE_SIZE + yGap;
            for (int j = 0, cn = cs.size(); j < cn; j++) {
                int c = cs.getInt(j);
                spanLeft[c] = childCursor;
                nodeX[c] = childCursor + (subWidth[c] - NODE_SIZE) / 2;
                nodeY[c] = childY;
                childCursor += subWidth[c];

                if (nodeX[c] < treeMinX) {
                    treeMinX = nodeX[c];
                }
                if (nodeY[c] < treeMinY) {
                    treeMinY = nodeY[c];
                }
                if (nodeX[c] + NODE_SIZE > treeMaxX) {
                    treeMaxX = nodeX[c] + NODE_SIZE;
                }
                if (nodeY[c] + NODE_SIZE > treeMaxY) {
                    treeMaxY = nodeY[c] + NODE_SIZE;
                }
            }
        }
    }

    public void fitToView() {
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        if (!hasTree()) {
            this.zoom = 1.0f;
            this.panX = vw * 0.5f;
            this.panY = 18.0f;
            return;
        }
        float contentW = Math.max(1, treeMaxX - treeMinX);
        float contentH = Math.max(1, treeMaxY - treeMinY);
        float availW = Math.max(40, vw - 20);
        float availH = Math.max(40, vh - 36);
        this.zoom = Math.max(MIN_ZOOM, Math.min(1.25f, Math.min(availW / contentW, availH / contentH)));
        this.panX = (vw - contentW * zoom) * 0.5f - treeMinX * zoom;
        this.panY = 18.0f + Math.max(0f, (availH - contentH * zoom) * 0.35f) - treeMinY * zoom;
    }

    private void focusNode(int id) {
        int vw = getViewportWidth();
        int vh = getViewportHeight();
        if (this.zoom < 1.0f) {
            this.zoom = 1.15f;
        }
        this.panX = vw * 0.5f - (nodeX[id] + NODE_SIZE * 0.5f) * zoom;
        this.panY = vh * 0.5f - (nodeY[id] + NODE_SIZE * 0.5f) * zoom;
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
            dragging = false;
            dragStartX = lastDragX = mouseX;
            dragStartY = lastDragY = mouseY;
            pressedNodeId = hoveredNodeId;
            return true;
        }
        if (button == 1) {
            fitToView();
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        if (!dragging) {
            double dx = mouseX - dragStartX;
            double dy = mouseY - dragStartY;
            if (dx * dx + dy * dy <= DRAG_THRESHOLD_SQ) {
                return pressedNodeId >= 0 || isInside(mouseX, mouseY);
            }
            dragging = true;
        }
        panX += (float) (mouseX - lastDragX);
        panY += (float) (mouseY - lastDragY);
        lastDragX = mouseX;
        lastDragY = mouseY;
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        boolean wasDragging = dragging;
        int releasedOn = pressedNodeId;
        dragging = false;
        pressedNodeId = -1;
        if (!wasDragging && releasedOn >= 0 && releasedOn == hoveredNodeId) {
            toggleCollapse(releasedOn);
            return true;
        }
        return wasDragging;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isInside(mouseX, mouseY)) {
            return false;
        }
        if (Screen.hasShiftDown()) {
            panX += (float) (delta * 42.0);
            return true;
        }
        float oldZoom = zoom;
        float factor = delta > 0 ? 1.18f : 1.0f / 1.18f;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, oldZoom * factor));
        float localX = (float) (mouseX - getViewportAbsX());
        float localY = (float) (mouseY - getViewportAbsY());
        float ratio = zoom / oldZoom;
        panX = localX - (localX - panX) * ratio;
        panY = localY - (localY - panY) * ratio;
        return true;
    }

    private void toggleCollapse(int id) {
        if (id < 0 || id >= nodes.length || children[id].isEmpty()) {
            return;
        }
        collapsed[id] = !collapsed[id];
        rebuildLayout();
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
        if (mouseX >= btnExpandAllX && mouseX < btnExpandAllX + btnExpandAllW) {
            expandAll();
            return true;
        }
        if (btnHideAvailW > 0 && mouseX >= btnHideAvailX && mouseX < btnHideAvailX + btnHideAvailW) {
            hideAvailable();
            return true;
        }
        if (btnNextW > 0 && mouseX >= btnNextX && mouseX < btnNextX + btnNextW) {
            jumpToSearchMatch(true);
            return true;
        }
        if (btnPrevW > 0 && mouseX >= btnPrevX && mouseX < btnPrevX + btnPrevW) {
            jumpToSearchMatch(false);
            return true;
        }
        return false;
    }

    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, boolean screenSpace) {
        ensureLabels();
        Font font = Minecraft.getInstance().font;
        hoveredNodeId = -1;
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

        if (!hasTree()) {
            int textW = font.width(cachedEmptyText);
            guiGraphics.drawString(font, cachedEmptyText, drawX + (vw - textW) / 2, drawY + vh / 2 - 4, 0xFF9AA0A6,
                    false);
            drawToolbar(guiGraphics, font, absX, absY, drawX, drawY, vw, mouseX, mouseY);
            return;
        }

        int toolbarLeft = btnPrevW > 0 ? btnPrevX
                : (btnHideAvailW > 0 ? btnHideAvailX : btnExpandAllX);
        boolean overToolbar = mouseY >= btnY && mouseY < btnY + BTN_H && mouseX >= toolbarLeft - 4;
        if (isInside(mouseX, mouseY) && !overToolbar) {
            float worldX = (mouseX - absX - panX) / zoom;
            float worldY = (mouseY - absY - panY) / zoom;
            for (int i = nodes.length - 1; i >= 0; i--) {
                if (!visible[i]) {
                    continue;
                }
                if (worldX >= nodeX[i] && worldX < nodeX[i] + NODE_SIZE
                        && worldY >= nodeY[i] && worldY < nodeY[i] + NODE_SIZE) {
                    hoveredNodeId = i;
                    int sx = absX + Math.round(panX + nodeX[i] * zoom);
                    int sy = absY + Math.round(panY + nodeY[i] * zoom);
                    int sw = Math.max(1, Math.round(NODE_SIZE * zoom));
                    var node = nodes[i];
                    hoveredStack = new StackWithBounds(new GenericStack(node.what(), Math.max(1L, node.amount())),
                            new Rect2i(sx, sy, sw, sw));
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

        drawScrollIndicators(guiGraphics, drawX, drawY, vw, vh);

        if (cachedTruncatedNotice != null) {
            guiGraphics.drawString(font, cachedTruncatedNotice, drawX + 4, drawY + 3, 0xFFFFD166, true);
        }

        drawToolbar(guiGraphics, font, absX, absY, drawX, drawY, vw, mouseX, mouseY);
        guiGraphics.drawString(font, cachedHintText, drawX + 4, drawY + vh - 10, 0xFF7F8694, false);
    }

    private void drawTreeContent(GuiGraphics g, Font font, boolean screenshotMode) {
        int n = nodes.length;
        // 1. GTNH 3-pass lines: normal (0) -> blocked/hasMissing (1) -> direct missing (2)
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 1; i < n; i++) {
                if (!visible[i]) {
                    continue;
                }
                var node = nodes[i];
                int layer = node.isMissing() ? 2 : (node.hasMissing() ? 1 : 0);
                if (layer != pass) {
                    continue;
                }
                int p = node.parentIndex();
                if (p < 0 || !visible[p]) {
                    continue;
                }
                int px = nodeX[p] + NODE_SIZE / 2;
                int py = nodeY[p] + NODE_SIZE;
                int cx = nodeX[i] + NODE_SIZE / 2;
                int cy = nodeY[i];
                int midY = (py + cy) / 2;
                int color = layer == 2 ? LINE_MISSING : (layer == 1 ? LINE_BLOCKED : LINE_NORMAL);
                drawSegment(g, px, py, px, midY, color);
                drawSegment(g, px, midY, cx, midY, color);
                drawSegment(g, cx, midY, cx, cy, color);
            }
        }

        // 2. Draw visible nodes
        var mc = Minecraft.getInstance();
        var pose = g.pose();
        for (int i = 0; i < n; i++) {
            if (!visible[i]) {
                continue;
            }
            var node = nodes[i];
            int x = nodeX[i];
            int y = nodeY[i];
            byte kind = node.kind();

            int bg = switch (kind) {
                case CraftConfirmTreeSnapshot.KIND_CRAFT -> SLOT_BG_CRAFT;
                case CraftConfirmTreeSnapshot.KIND_STORED -> SLOT_BG_STORED;
                case CraftConfirmTreeSnapshot.KIND_EMITTER -> SLOT_BG_EMITTER;
                case CraftConfirmTreeSnapshot.KIND_MISSING -> SLOT_BG_MISSING;
                default -> SLOT_BG_REQUEST;
            };

            int border;
            if (!screenshotMode && i == hoveredNodeId) {
                border = BORDER_HOVER;
            } else if (!screenshotMode && i == activeMatchNodeId) {
                border = BORDER_ACTIVE_MATCH;
            } else if (!screenshotMode && isSearchMatch[i]) {
                border = BORDER_MATCH;
            } else if (node.isMissing()) {
                border = BORDER_MISSING;
            } else if (node.hasMissing()) {
                border = BORDER_BLOCKED;
            } else {
                border = switch (kind) {
                    case CraftConfirmTreeSnapshot.KIND_CRAFT -> BORDER_CRAFT;
                    case CraftConfirmTreeSnapshot.KIND_STORED -> BORDER_STORED;
                    case CraftConfirmTreeSnapshot.KIND_EMITTER -> BORDER_EMITTER;
                    case CraftConfirmTreeSnapshot.KIND_MISSING -> BORDER_MISSING;
                    default -> BORDER_REQUEST;
                };
            }

            if (kind == CraftConfirmTreeSnapshot.KIND_REQUEST) {
                g.fill(x, y, x + NODE_SIZE, y + NODE_SIZE, bg);
                g.renderOutline(x, y, NODE_SIZE, NODE_SIZE, border);
                AEKeyRendering.drawInGui(mc, g, x + 3, y + 3, node.what());
            } else {
                // Operation slot with inner inset frame so Request vs Operation layers read distinctly at a glance
                g.fill(x + 1, y + 1, x + NODE_SIZE - 1, y + NODE_SIZE - 1, bg);
                g.renderOutline(x + 1, y + 1, NODE_SIZE - 2, NODE_SIZE - 2, border);
                if (kind == CraftConfirmTreeSnapshot.KIND_CRAFT) {
                    AEKeyRendering.drawInGui(mc, g, x + 3, y + 3, node.what());
                    if (node.isSharedRef()) {
                        drawTinyText(g, font, pose, "↗", x + 2, y + 2, 0xFF88DDFF);
                    }
                } else if (kind == CraftConfirmTreeSnapshot.KIND_STORED) {
                    drawCenteredGlyph(g, font, badgeStored, x, y, 0xFF88F0A0);
                } else if (kind == CraftConfirmTreeSnapshot.KIND_EMITTER) {
                    drawCenteredGlyph(g, font, badgeEmitter, x, y, 0xFFD9A6FF);
                } else {
                    drawCenteredGlyph(g, font, "!", x, y, 0xFFFF7777);
                }
            }

            // Bottom-right 0.5x compact amount (GTNH drawSmallStackCount style)
            String txt = countText[i];
            int tw = font.width(txt);
            int txtColor = kind == CraftConfirmTreeSnapshot.KIND_MISSING ? 0xFFFF9999 : 0xFFFFFFFF;
            pose.pushPose();
            pose.translate(x + NODE_SIZE - 2 - tw * 0.5f, y + NODE_SIZE - 6, 200f);
            pose.scale(0.5f, 0.5f, 1.0f);
            g.drawString(font, txt, 0, 0, txtColor, true);
            pose.popPose();

            // Collapsed indicator underneath the node
            if (collapsed[i] && !children[i].isEmpty()) {
                int cx = x + NODE_SIZE / 2;
                g.fill(cx - 3, y + NODE_SIZE + 1, cx + 4, y + NODE_SIZE + 3, 0xFF88CCFF);
                g.fill(cx - 1, y + NODE_SIZE + 3, cx + 2, y + NODE_SIZE + 4, 0xFF88CCFF);
            }
        }
    }

    private static void drawCenteredGlyph(GuiGraphics g, Font font, String glyph, int x, int y, int color) {
        int gw = font.width(glyph);
        g.drawString(font, glyph, x + (NODE_SIZE - gw) / 2, y + 4, color, true);
    }

    private static void drawTinyText(GuiGraphics g, Font font, com.mojang.blaze3d.vertex.PoseStack pose, String text,
            int x, int y, int color) {
        pose.pushPose();
        pose.translate(x, y, 200f);
        pose.scale(0.5f, 0.5f, 1.0f);
        g.drawString(font, text, 0, 0, color, true);
        pose.popPose();
    }

    private void drawScrollIndicators(GuiGraphics g, int drawX, int drawY, int vw, int vh) {
        float contentW = Math.max(1f, (treeMaxX - treeMinX) * zoom);
        float contentH = Math.max(1f, (treeMaxY - treeMinY) * zoom);
        if (contentW > vw) {
            float ratio = Math.max(0f, Math.min(1f, (-panX - treeMinX * zoom) / Math.max(1f, contentW - vw)));
            int barW = Math.max(16, Math.min(vw - 20, Math.round(vw * (vw / contentW))));
            int barX = drawX + 2 + Math.round(ratio * (vw - 6 - barW));
            g.fill(barX, drawY + vh - 2, barX + barW, drawY + vh - 1, SCROLLBAR_COLOR);
        }
        if (contentH > vh) {
            float ratio = Math.max(0f, Math.min(1f, (-panY - treeMinY * zoom) / Math.max(1f, contentH - vh)));
            int barH = Math.max(16, Math.min(vh - 20, Math.round(vh * (vh / contentH))));
            int barY = drawY + 2 + Math.round(ratio * (vh - 6 - barH));
            g.fill(drawX + vw - 2, barY, drawX + vw - 1, barY + barH, SCROLLBAR_COLOR);
        }
    }

    private void drawToolbar(GuiGraphics g, Font font, int absX, int absY, int drawX, int drawY, int vw, int mouseX,
            int mouseY) {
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

        btnExpandAllW = font.width(labelExpandAll) + 6;
        btnExpandAllX = btnFitX - btnExpandAllW - BTN_GAP;
        drawMiniButton(g, font, drawX + (btnExpandAllX - absX), drawBtnY, btnExpandAllW, labelExpandAll, false,
                isOver(mouseX, mouseY, btnExpandAllX, btnY, btnExpandAllW, BTN_H));

        int leftEdge = btnExpandAllX;
        if (snapshot.hasAnyMissing()) {
            btnHideAvailW = font.width(labelHideAvail) + 6;
            btnHideAvailX = leftEdge - btnHideAvailW - BTN_GAP;
            drawMiniButton(g, font, drawX + (btnHideAvailX - absX), drawBtnY, btnHideAvailW, labelHideAvail, true,
                    isOver(mouseX, mouseY, btnHideAvailX, btnY, btnHideAvailW, BTN_H));
            leftEdge = btnHideAvailX;
        } else {
            btnHideAvailW = 0;
        }

        if (!matchCountLabel.isEmpty()) {
            String nextTxt = matchCountLabel + " >";
            btnNextW = font.width(nextTxt) + 6;
            btnNextX = leftEdge - btnNextW - BTN_GAP;
            drawMiniButton(g, font, drawX + (btnNextX - absX), drawBtnY, btnNextW, nextTxt, true,
                    isOver(mouseX, mouseY, btnNextX, btnY, btnNextW, BTN_H));

            btnPrevW = font.width("<") + 6;
            btnPrevX = btnNextX - btnPrevW - 2;
            drawMiniButton(g, font, drawX + (btnPrevX - absX), drawBtnY, btnPrevW, "<", true,
                    isOver(mouseX, mouseY, btnPrevX, btnY, btnPrevW, BTN_H));
        } else {
            btnNextW = 0;
            btnPrevW = 0;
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
        var lines = new ArrayList<Component>(AEKeyRendering.getTooltip(node.what()));
        String formatted = node.what().formatAmount(node.amount(), AmountFormat.FULL);
        switch (node.kind()) {
            case CraftConfirmTreeSnapshot.KIND_REQUEST -> {
                lines.add(ExtendedLangs.CraftingTreeTipRequest.text(formatted).withStyle(ChatFormatting.AQUA));
                if (node.isMissing()) {
                    lines.add(ExtendedLangs.CraftingTreeTipMissingDirect.text().withStyle(ChatFormatting.RED));
                } else if (node.hasMissing()) {
                    lines.add(ExtendedLangs.CraftingTreeTipBlocked.text().withStyle(ChatFormatting.GOLD));
                }
            }
            case CraftConfirmTreeSnapshot.KIND_CRAFT -> {
                lines.add(ExtendedLangs.CraftingTreeTipCraft.text(node.amount()).withStyle(ChatFormatting.AQUA));
                if (node.isSharedRef()) {
                    lines.add(ExtendedLangs.CraftingTreeTipSharedRef.text().withStyle(ChatFormatting.GRAY));
                }
            }
            case CraftConfirmTreeSnapshot.KIND_STORED -> lines
                    .add(ExtendedLangs.CraftingTreeTipStored.text(formatted).withStyle(ChatFormatting.GREEN));
            case CraftConfirmTreeSnapshot.KIND_EMITTER -> lines
                    .add(ExtendedLangs.CraftingTreeTipEmitter.text(formatted).withStyle(ChatFormatting.LIGHT_PURPLE));
            case CraftConfirmTreeSnapshot.KIND_MISSING -> lines
                    .add(ExtendedLangs.CraftingTreeTipMissing.text(formatted).withStyle(ChatFormatting.RED));
            default -> {
            }
        }
        if (!children[hoveredNodeId].isEmpty()) {
            lines.add(ExtendedLangs.CraftingTreeConfirmCollapseHint.text().withStyle(ChatFormatting.DARK_GRAY));
        }
        return lines;
    }

    @Nullable
    public StackWithBounds getHoveredStack() {
        return hoveredStack;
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

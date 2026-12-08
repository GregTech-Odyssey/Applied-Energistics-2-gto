package com.gto.ae.client.gui.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.GlobalPos;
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
 * Interactive pan/zoom DAG renderer for live crafting jobs inside {@code CraftingCPUScreen}.
 */
public final class CraftingTreeRenderer {

    private static final int CARD_WIDTH = 86;
    private static final int CARD_BODY_HEIGHT = 26;
    private static final int CHIP_HEIGHT = 13;
    private static final int CARD_HEIGHT = CARD_BODY_HEIGHT + CHIP_HEIGHT;
    private static final int H_GAP = 14;
    private static final int V_GAP = 22;
    private static final float MIN_ZOOM = 0.4f;
    private static final float MAX_ZOOM = 2.0f;

    private static final int BG_VIEWPORT = 0xFF1A1A1E;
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
    private static final int CHIP_BG_HOVER = 0xFF36506B;

    private final AEBaseScreen<?> screen;
    private final Consumer<GlobalPos> onHighlightTarget;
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
    private String[] nodeTopText = new String[0];
    private int[] nodeTopColor = new int[0];
    private String[] nodeBottomText = new String[0];
    private int[] nodeBottomColor = new int[0];
    private String[] chipLabel = new String[0];
    private final AEKeyLongMap<AEKey> waiting = new AEKeyLongMap<>();
    private final AEKeyIntMap<AEKey> outputProducerCount = new AEKeyIntMap<>();
    private final AEKeyObjectMap<AEKey, String> lowerNameCache = new AEKeyObjectMap<>();

    private float panX;
    private float panY;
    private float zoom = 1.0f;
    private boolean dragging;
    private double lastDragX;
    private double lastDragY;
    private String searchTerm = "";

    private int hoveredNodeId = -1;
    private boolean hoveredChip;
    @Nullable
    private StackWithBounds hoveredStack;

    public CraftingTreeRenderer(AEBaseScreen<?> screen, Consumer<GlobalPos> onHighlightTarget, int relX, int relY,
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

    public void setSearchTerm(String term) {
        this.searchTerm = term == null ? "" : term.strip().toLowerCase(Locale.ROOT);
    }

    public boolean hasJob() {
        return jobId != null && nodes.length > 0;
    }

    public void applySnapshot(CraftingTreeSnapshot snapshot) {
        boolean sameJob = snapshot.jobId != null && snapshot.jobId.equals(this.jobId);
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
        this.nodeTopText = new String[n];
        this.nodeTopColor = new int[n];
        this.nodeBottomText = new String[n];
        this.nodeBottomColor = new int[n];
        this.chipLabel = new String[n];
        this.outputProducerCount.clear();

        for (int i = 0; i < n; i++) {
            var node = snapshot.nodes.get(i);
            this.nodes[i] = node;
            this.remaining[i] = node.remainingExecutions();
            this.submitted[i] = node.submittedExecutions();
            this.nodeMachines[i] = node.machines();
            int prev = this.outputProducerCount.getAmount(node.primaryOutput());
            this.outputProducerCount.set(node.primaryOutput(), prev + 1);
            if (prev == 0) {
                this.primaryWaitingOwner[i] = true;
            }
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

        layoutNodes();
        if (!sameJob) {
            resetCamera();
        }
    }

    public void applyDelta(CraftingTreeDelta delta) {
        if (this.jobId == null || !this.jobId.equals(delta.jobId)) {
            return;
        }
        for (int i = 0, n = delta.nodeIds.size(); i < n; i++) {
            int id = delta.nodeIds.getInt(i);
            if (id >= 0 && id < this.remaining.length) {
                this.remaining[id] = delta.remainingExecutions.getLong(i);
                this.submitted[id] = delta.submittedExecutions.getLong(i);
                refreshNodeLabels(id);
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
        }
        for (int i = 0, mn = delta.machineNodeIds.size(); i < mn; i++) {
            int id = delta.machineNodeIds.getInt(i);
            if (id >= 0 && id < this.nodeMachines.length) {
                this.nodeMachines[id] = delta.machineUpdates.get(i);
                refreshChipLabel(id);
            }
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

    private void layoutNodes() {
        int n = nodes.length;
        this.nodeX = new int[n];
        this.nodeY = new int[n];
        if (n == 0) {
            return;
        }

        int[] depth = new int[n];
        for (int i = 0; i < n; i++) {
            depth[i] = -1;
        }

        var queue = new IntArrayList(n);
        if (rootNodeIds.length > 0) {
            for (int rootId : rootNodeIds) {
                if (rootId >= 0 && rootId < n && depth[rootId] == -1) {
                    depth[rootId] = 0;
                    queue.add(rootId);
                }
            }
        }
        if (queue.isEmpty()) {
            int[] inDegree = new int[n];
            for (int i = 0; i < n; i++) {
                for (int childId : nodes[i].childNodeIds()) {
                    if (childId >= 0 && childId < n) {
                        inDegree[childId]++;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                if (inDegree[i] == 0) {
                    depth[i] = 0;
                    queue.add(i);
                }
            }
            if (queue.isEmpty()) {
                depth[0] = 0;
                queue.add(0);
            }
        }

        int head = 0;
        int maxDepth = 0;
        while (head < queue.size()) {
            int u = queue.getInt(head++);
            int nextDepth = depth[u] + 1;
            int[] children = nodes[u].childNodeIds();
            for (int v : children) {
                if (v >= 0 && v < n && depth[v] == -1) {
                    depth[v] = nextDepth;
                    if (nextDepth > maxDepth) {
                        maxDepth = nextDepth;
                    }
                    queue.add(v);
                }
            }
        }

        // Place any disconnected nodes in a trailing layer so nothing is dropped.
        for (int i = 0; i < n; i++) {
            if (depth[i] == -1) {
                depth[i] = maxDepth + 1;
            }
        }
        int layerCount = 0;
        for (int i = 0; i < n; i++) {
            if (depth[i] + 1 > layerCount) {
                layerCount = depth[i] + 1;
            }
        }

        var layers = new IntArrayList[layerCount];
        for (int d = 0; d < layerCount; d++) {
            layers[d] = new IntArrayList();
        }
        for (int i = 0; i < n; i++) {
            layers[depth[i]].add(i);
        }

        int strideX = CARD_WIDTH + H_GAP;
        int strideY = CARD_HEIGHT + V_GAP;
        for (int d = 0; d < layerCount; d++) {
            var layer = layers[d];
            int count = layer.size();
            int totalWidth = count * CARD_WIDTH + (count - 1) * H_GAP;
            int startX = -totalWidth / 2;
            int y = d * strideY;
            for (int idx = 0; idx < count; idx++) {
                int id = layer.getInt(idx);
                nodeX[id] = startX + idx * strideX;
                nodeY[id] = y;
            }
        }
    }

    public void resetCamera() {
        this.zoom = 1.0f;
        this.panX = width * 0.5f;
        this.panY = 18.0f;
    }

    public boolean isInside(double mouseX, double mouseY) {
        int absX = screen.getGuiLeft() + relX;
        int absY = screen.getGuiTop() + relY;
        return mouseX >= absX && mouseX < absX + width && mouseY >= absY && mouseY < absY + height;
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!isInside(mouseX, mouseY)) {
            return false;
        }
        if (button == 0) {
            if (hoveredNodeId >= 0 && hoveredChip && hoveredNodeId < nodeMachines.length) {
                var machines = nodeMachines[hoveredNodeId];
                if (machines != null && !machines.isEmpty()) {
                    if (Screen.hasShiftDown()) {
                        for (int i = 0, mn = machines.size(); i < mn; i++) {
                            onHighlightTarget.accept(machines.get(i).pos());
                        }
                    } else {
                        onHighlightTarget.accept(machines.get(0).pos());
                    }
                    return true;
                }
            }
            dragging = true;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (button == 1) {
            resetCamera();
            return true;
        }
        return false;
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
        float localX = (float) (mouseX - (screen.getGuiLeft() + relX));
        float localY = (float) (mouseY - (screen.getGuiTop() + relY));
        float ratio = zoom / oldZoom;
        panX = localX - (localX - panX) * ratio;
        panY = localY - (localY - panY) * ratio;
        return true;
    }

    /**
     * Renders the tree inside the screen's foreground coordinate space (origin at guiLeft, guiTop).
     */
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        hoveredNodeId = -1;
        hoveredChip = false;
        hoveredStack = null;

        int absX = screen.getGuiLeft() + relX;
        int absY = screen.getGuiTop() + relY;

        guiGraphics.fill(relX, relY, relX + width, relY + height, BG_VIEWPORT);
        guiGraphics.renderOutline(relX, relY, width, height, BORDER_VIEWPORT);

        if (!hasJob()) {
            var emptyText = ExtendedLangs.CraftingTreeEmpty.text();
            int textW = font.width(emptyText);
            guiGraphics.drawString(font, emptyText, relX + (width - textW) / 2, relY + height / 2 - 4, 0xFF9AA0A6,
                    false);
            return;
        }

        // Hit-test hovered node in world space before drawing so edges can highlight.
        if (isInside(mouseX, mouseY)) {
            float worldX = (mouseX - absX - panX) / zoom;
            float worldY = (mouseY - absY - panY) / zoom;
            for (int i = nodes.length - 1; i >= 0; i--) {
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

        guiGraphics.enableScissor(absX + 1, absY + 1, absX + width - 1, absY + height - 1);
        var pose = guiGraphics.pose();
        pose.pushPose();
        pose.translate(relX + panX, relY + panY, 0);
        pose.scale(zoom, zoom, 1.0f);

        // 1. Draw dependency edges (parent bottom -> child top)
        for (int i = 0; i < nodes.length; i++) {
            int[] children = nodes[i].childNodeIds();
            if (children.length == 0) {
                continue;
            }
            int px = nodeX[i] + CARD_WIDTH / 2;
            int py = nodeY[i] + (nodeMachines[i].isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT);
            for (int childId : children) {
                if (childId < 0 || childId >= nodes.length) {
                    continue;
                }
                int cx = nodeX[childId] + CARD_WIDTH / 2;
                int cy = nodeY[childId];
                int midY = (py + cy) / 2;
                int color = (i == hoveredNodeId || childId == hoveredNodeId) ? EDGE_HIGHLIGHT : EDGE_NORMAL;
                drawSegment(guiGraphics, px, py, px, midY, color);
                drawSegment(guiGraphics, px, midY, cx, midY, color);
                drawSegment(guiGraphics, cx, midY, cx, cy, color);
            }
        }

        // 2. Draw step cards
        var mc = Minecraft.getInstance();
        for (int i = 0; i < nodes.length; i++) {
            var node = nodes[i];
            int x = nodeX[i];
            int y = nodeY[i];
            long rem = remaining[i];
            long sub = submitted[i];
            long waitAmt = waiting.getAmount(node.primaryOutput());
            boolean active = waitAmt > 0 || (rem > 0 && sub > 0);
            boolean queued = rem > 0;
            boolean matchesSearch = matchesSearch(node.primaryOutput());

            int bg = active ? CARD_BG_ACTIVE : (queued ? CARD_BG_QUEUED : CARD_BG_DONE);
            int border = i == hoveredNodeId ? CARD_BORDER_HOVER
                    : (matchesSearch ? CARD_BORDER_MATCH
                            : (active ? CARD_BORDER_ACTIVE : (queued ? CARD_BORDER_QUEUED : CARD_BORDER_DONE)));

            var machines = nodeMachines[i];
            int cardH = machines.isEmpty() ? CARD_BODY_HEIGHT : CARD_HEIGHT;
            guiGraphics.fill(x, y, x + CARD_WIDTH, y + CARD_BODY_HEIGHT, bg);

            if (!machines.isEmpty()) {
                var primaryChip = machines.get(0);
                int chipBg = (i == hoveredNodeId && hoveredChip) ? CHIP_BG_HOVER
                        : (primaryChip.targetKind() == CraftingTreeSnapshot.KIND_MACHINE ? CHIP_BG_MACHINE
                                : CHIP_BG_PROVIDER);
                guiGraphics.fill(x, y + CARD_BODY_HEIGHT, x + CARD_WIDTH, y + cardH, chipBg);
                guiGraphics.fill(x + 1, y + CARD_BODY_HEIGHT, x + CARD_WIDTH - 1, y + CARD_BODY_HEIGHT + 1,
                        BORDER_VIEWPORT);

                if (primaryChip.icon() != null) {
                    pose.pushPose();
                    pose.translate(x + 3, y + CARD_BODY_HEIGHT + 2, 0);
                    pose.scale(0.5625f, 0.5625f, 1.0f);
                    AEKeyRendering.drawInGui(mc, guiGraphics, 0, 0, primaryChip.icon());
                    pose.popPose();
                }
                int chipTextColor = primaryChip.targetKind() == CraftingTreeSnapshot.KIND_MACHINE ? 0xFFAAD4FF
                        : 0xFFE6D29A;
                guiGraphics.drawString(font, chipLabel[i], x + 15, y + CARD_BODY_HEIGHT + 3, chipTextColor, false);
            }

            guiGraphics.renderOutline(x, y, CARD_WIDTH, cardH, border);

            AEKeyRendering.drawInGui(mc, guiGraphics, x + 4, y + 5, node.primaryOutput());

            int textX = x + 23;
            guiGraphics.drawString(font, nodeTopText[i], textX, y + 4, nodeTopColor[i], false);
            guiGraphics.drawString(font, nodeBottomText[i], textX, y + 14, nodeBottomColor[i], false);
        }

        pose.popPose();
        guiGraphics.disableScissor();

        // Status banners (truncated / legacy) at top-left of viewport
        int bannerY = relY + 3;
        if (truncated) {
            var notice = ExtendedLangs.CraftingTreeTruncated.text(nodes.length, totalNodeCount)
                    .withStyle(ChatFormatting.GOLD);
            guiGraphics.drawString(font, notice, relX + 4, bannerY, 0xFFFFD166, true);
            bannerY += 10;
        }
        if ((flags & CraftingTreeSnapshot.FLAG_LEGACY_INCOMPLETE) != 0) {
            var notice = ExtendedLangs.CraftingTreeLegacy.text().withStyle(ChatFormatting.YELLOW);
            guiGraphics.drawString(font, notice, relX + 4, bannerY, 0xFFFFE066, true);
        }

        // Subtle control hint at bottom-left
        var hint = ExtendedLangs.CraftingTreeControlsHint.text();
        guiGraphics.drawString(font, hint, relX + 4, relY + height - 10, 0xFF7F8694, false);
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
                var bp = chip.pos().pos();
                lines.add(ExtendedLangs.CraftingTreeChipSubmissions
                        .text(chip.submittedExecutions(), bp.getX(), bp.getY(), bp.getZ())
                        .withStyle(ChatFormatting.GRAY));
            }
            lines.add(ExtendedLangs.CraftingTreeChipClickHint.text().withStyle(ChatFormatting.DARK_GRAY));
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

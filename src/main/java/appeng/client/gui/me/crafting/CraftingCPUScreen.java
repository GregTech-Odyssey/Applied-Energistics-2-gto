/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.client.gui.me.crafting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.time.DurationFormatUtils;
import org.lwjgl.glfw.GLFW;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import appeng.api.config.CpuSelectionMode;
import appeng.api.config.CraftingCpuHeight;
import appeng.api.config.Settings;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.StackWithBounds;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.style.TiledBackground;
import appeng.client.gui.widgets.AETextField;
import appeng.client.gui.widgets.Scrollbar;
import appeng.client.gui.widgets.ServerSettingToggleButton;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.client.gui.widgets.ToggleButton;
import appeng.core.localization.GuiText;
import appeng.integration.modules.emi.IStackInteractionScreen;
import appeng.menu.me.crafting.CraftingCPUMenu;
import appeng.menu.me.crafting.CraftingStatus;
import appeng.menu.me.crafting.CraftingStatusEntry;

import com.gto.ae.client.gui.crafting.CraftingTreeRenderer;
import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.crafting.tree.CraftingTreeDelta;
import com.gto.ae.crafting.tree.CraftingTreeSnapshot;

/**
 * This screen shows the current crafting job that a crafting CPU is working on (if any).
 */
public class CraftingCPUScreen<T extends CraftingCPUMenu> extends AEBaseScreen<T> implements IStackInteractionScreen {

    private static final int ROW_HEIGHT = 23;
    private static final int BASE_ROWS = 6;
    private static final int HEADER_HEIGHT = 19;
    private static final int MIN_ROWS = 2;

    private final CraftingStatusTableRenderer table;
    private final CraftingTreeRenderer treeRenderer;
    private final ToggleButton treeModeButton;
    private boolean treeMode;

    private final Button cancel;

    private final Scrollbar scrollbar;
    private final AETextField searchField;
    private final CraftingScreenTitle dialogTitle;

    private final SettingToggleButton<CpuSelectionMode> schedulingModeButton;

    private final TiledBackground background;

    private int visibleRows;
    private boolean layoutApplied;

    private CraftingStatus status;
    private final CraftingMaterialSearch<CraftingStatusEntry> materialSearch = new CraftingMaterialSearch<>(
            CraftingStatusEntry::getWhat);

    public CraftingCPUScreen(T menu, Inventory playerInventory, Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);

        var background = style.getBackground();
        if (background == null) {
            throw new IllegalStateException("Screen " + getClass() + " requires a background image to be resizable");
        }
        this.background = new TiledBackground(background, HEADER_HEIGHT, ROW_HEIGHT, BASE_ROWS);

        this.table = new CraftingStatusTableRenderer(this, 9, 19);
        this.treeRenderer = new CraftingTreeRenderer(this, menu::highlightTreeTarget, 9, 19, 203,
                BASE_ROWS * ROW_HEIGHT);

        this.scrollbar = widgets.addScrollBar("scrollbar", Scrollbar.BIG);

        this.dialogTitle = new CraftingScreenTitle(Minecraft.getInstance().font,
                style.getColor(PaletteColor.DEFAULT_TEXT_COLOR).toARGB());
        widgets.add("dialogTitle", dialogTitle);
        setTextHidden(TEXT_ID_DIALOG_TITLE, true);

        this.searchField = widgets.addTextField("materialSearch", true);
        searchField.setPlaceholder(GuiText.SearchPlaceholder.text());
        searchField.setTooltipMessage(List.of(
                ExtendedLangs.SearchCraftingMaterials.text(),
                ExtendedLangs.SearchHoveredEmiItem.text()));
        searchField.setMaxLength(100);
        searchField.setResponder(term -> {
            materialSearch.setSearchTerm(term);
            treeRenderer.setSearchTerm(term);
            scrollbar.setCurrentScroll(0);
        });

        this.cancel = this.widgets.addButton("cancel", GuiText.Cancel.text(), menu::cancelCrafting);

        this.schedulingModeButton = new ServerSettingToggleButton<>(Settings.CPU_SELECTION_MODE,
                CpuSelectionMode.ANY);

        this.treeModeButton = new ToggleButton(Icon.VIEW_MODE_CRAFTING, Icon.VIEW_MODE_ALL, this::setTreeMode);
        this.treeModeButton.setTooltipOn(List.of(
                ExtendedLangs.CraftingGridMode.text(),
                ExtendedLangs.CraftingGridModeHint.text()));
        this.treeModeButton.setTooltipOff(List.of(
                ExtendedLangs.CraftingTreeMode.text(),
                ExtendedLangs.CraftingTreeModeHint.text()));
        this.addToLeftToolbar(this.treeModeButton);

        // Purely a client-side layout preference, so it is offered on the crafting status screen as well.
        this.addToLeftToolbar(new SettingToggleButton<>(Settings.CRAFTING_CPU_HEIGHT,
                config.getCraftingCpuHeight(), this::toggleHeight));

        // This screen is reused for the crafting status in Terminals, where it should not show the CPU config button
        if (menu.allowConfiguration()) {
            this.addToLeftToolbar(this.schedulingModeButton);
        }
    }

    @Override
    protected void init() {
        this.applySize();
        super.init();
    }

    /**
     * Computes the dialog size for the configured row count and hands it to the widgets that depend on it.
     * <p>
     * Must not be called only from {@link #init()}: GTOCore replaces that method with a mixin whose
     * {@code super.init()} goes straight to {@code AEBaseScreen}, so the body above never runs on the real screen. It
     * is therefore also called from {@link #updateBeforeRender()} via {@link #relayoutIfResized()}.
     */
    private void applySize() {
        this.visibleRows = this.getVisibleRows();
        this.imageHeight = this.background.getHeight(this.visibleRows);
        this.table.setRows(this.visibleRows);
        this.treeRenderer.setSize(Math.max(120, this.imageWidth - 18), this.visibleRows * ROW_HEIGHT);
        this.scrollbar.setHeight(this.visibleRows * ROW_HEIGHT - 1);
    }

    private void setTreeMode(boolean active) {
        this.treeMode = active;
        if (!active) {
            this.treeRenderer.setExpanded(false);
        }
        this.treeModeButton.setState(active);
        this.scrollbar.setVisible(!active);
        this.menu.setTreeViewActive(active);
    }

    /**
     * Rebuilds the widget layout when the configured size no longer matches what is on screen, which happens on first
     * display, when the button is pressed and when the window is resized.
     */
    private void relayoutIfResized() {
        if (this.layoutApplied && this.getVisibleRows() == this.visibleRows) {
            return;
        }
        // Size first: init() lays the widgets out from imageHeight, and that value has to be final by then.
        this.applySize();
        this.clearWidgets();
        this.init();
        this.layoutApplied = true;
    }

    /**
     * The dialog height the style was authored for, i.e. with {@link #BASE_ROWS} rows.
     */
    protected final int getBaseImageHeight() {
        return this.background.getHeight(BASE_ROWS);
    }

    /**
     * SHORT keeps the historic 6 rows, FULL uses whatever fits the window, and TALL sits in between. TALL has to beat
     * SHORT even on small windows, where {@code maxRows} barely exceeds the base rows and a plain 2/3 fraction would
     * round back down to 6 and make the button look broken.
     */
    private int getVisibleRows() {
        var maxRows = Math.max(MIN_ROWS,
                Math.floorDiv(height - 2 * config.getTerminalMargin() - this.getBaseImageHeight(), ROW_HEIGHT)
                        + BASE_ROWS);
        return switch (config.getCraftingCpuHeight()) {
            case SHORT -> Math.min(BASE_ROWS, maxRows);
            case TALL -> Math.min(maxRows, (BASE_ROWS + maxRows + 1) / 2);
            case FULL -> maxRows;
        };
    }

    private void toggleHeight(SettingToggleButton<CraftingCpuHeight> button, boolean backwards) {
        var next = button.getNextValue(backwards);
        config.setCraftingCpuHeight(next);
        button.set(next);
        // The next frame picks the new size up through relayoutIfResized() and re-runs the layout.
    }

    @Override
    public void drawBG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX, int mouseY,
            float partialTicks) {
        this.background.draw(guiGraphics, offsetX, offsetY, this.visibleRows);
    }

    @Override
    protected void updateBeforeRender() {
        super.updateBeforeRender();

        // init() is wrapped by other mods (see relayoutIfResized), so the size is re-checked here every frame.
        this.relayoutIfResized();

        // Update the dialog title with an ETA if possible
        Component title = this.getGuiDisplayName(GuiText.CraftingStatus.text());
        if (status != null) {
            final long elapsedTime = status.getElapsedTime();
            final double remainingItems = status.getRemainingItemCount();
            final double startItems = status.getStartItemCount();
            final long eta = (long) (elapsedTime / Math.max(1d, startItems - remainingItems)
                    * remainingItems);

            if (eta > 0 && !getVisualEntries().isEmpty()) {
                final long etaInMilliseconds = TimeUnit.MILLISECONDS.convert(eta, TimeUnit.NANOSECONDS);
                final String etaTimeText = DurationFormatUtils.formatDuration(etaInMilliseconds,
                        GuiText.ETAFormat.getLocal());
                title = title.copy().append(" - " + etaTimeText);
            }
        }
        // Mention that items can't be stored if applicable
        if (menu.isCantStoreItems()) {
            title = title.copy().append(" - ").append(GuiText.CantStoreItems.text().withStyle(ChatFormatting.RED));
        }
        dialogTitle.setMessage(title);

        final int size = materialSearch.filter(getVisualEntries()).size();
        scrollbar.setVisible(!treeMode);
        scrollbar.setRange(0, this.table.getScrollableRows(size), 1);

        this.treeModeButton.setState(this.treeMode);
        this.schedulingModeButton.set(this.menu.getSchedulingMode());
    }

    private List<CraftingStatusEntry> getVisualEntries() {
        return this.status != null ? status.getEntries() : Collections.emptyList();
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float btn) {
        this.cancel.active = !getVisualEntries().isEmpty();

        boolean expandedTree = treeMode && this.treeRenderer.isExpanded();
        super.render(guiGraphics, expandedTree ? -1000 : mouseX, expandedTree ? -1000 : mouseY, btn);

        if (expandedTree) {
            this.treeRenderer.render(guiGraphics, mouseX, mouseY, true);
            var lines = this.treeRenderer.getTooltip(mouseX, mouseY);
            if (lines != null && !lines.isEmpty()) {
                drawTooltipWithHeader(guiGraphics, mouseX, mouseY, lines);
            }
        }
    }

    @Override
    public void drawFG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX, int mouseY) {
        super.drawFG(guiGraphics, offsetX, offsetY, mouseX, mouseY);

        if (treeMode && !this.treeRenderer.isExpanded()) {
            this.treeRenderer.render(guiGraphics, mouseX, mouseY, false);
        } else if (!treeMode && status != null) {
            this.table.render(guiGraphics, mouseX, mouseY, materialSearch.filter(status.getEntries()),
                    scrollbar.getCurrentScroll());
        }
    }

    @Override
    protected void renderTooltip(GuiGraphics guiGraphics, int x, int y) {
        if (treeMode && this.treeRenderer.isExpanded()) {
            return;
        }
        if (treeMode) {
            var lines = this.treeRenderer.getTooltip(x, y);
            if (lines != null && !lines.isEmpty()) {
                drawTooltipWithHeader(guiGraphics, x, y, lines);
                return;
            }
        }
        super.renderTooltip(guiGraphics, x, y);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (treeMode && this.treeRenderer.isExpanded() && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.treeRenderer.setExpanded(false);
            return true;
        }
        if (treeMode && searchField.isFocused()
                && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            if (this.treeRenderer.jumpToSearchMatch(!hasShiftDown())) {
                return true;
            }
        }
        if (!searchField.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_G) {
                setTreeMode(!treeMode);
                return true;
            }
            if (treeMode && keyCode == GLFW.GLFW_KEY_F) {
                this.treeRenderer.setExpanded(!this.treeRenderer.isExpanded());
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double xCoord, double yCoord, int btn) {
        if (treeMode && this.treeRenderer.mouseClicked(xCoord, yCoord, btn)) {
            this.searchField.setFocused(false);
            this.setFocused(null);
            return true;
        }
        if (treeMode && this.treeRenderer.isExpanded()) {
            this.treeRenderer.setExpanded(false);
            return true;
        }
        return super.mouseClicked(xCoord, yCoord, btn);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (treeMode && (this.treeRenderer.mouseReleased(mouseX, mouseY, button) || this.treeRenderer.isExpanded())) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (treeMode && (this.treeRenderer.mouseDragged(mouseX, mouseY, button) || this.treeRenderer.isExpanded())) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double wheelDelta) {
        if (treeMode && (this.treeRenderer.mouseScrolled(x, y, wheelDelta) || this.treeRenderer.isExpanded())) {
            return true;
        }
        return super.mouseScrolled(x, y, wheelDelta);
    }

    @org.jetbrains.annotations.Nullable
    @Override
    public StackWithBounds getStackUnderMouse(double mouseX, double mouseY) {
        var hovered = treeMode ? treeRenderer.getHoveredStack() : table.getHoveredStack();
        if (hovered != null) {
            return hovered;
        }
        return super.getStackUnderMouse(mouseX, mouseY);
    }

    public void postTreeSnapshot(CraftingTreeSnapshot snapshot) {
        this.treeRenderer.applySnapshot(snapshot);
    }

    public void postTreeDelta(CraftingTreeDelta delta) {
        this.treeRenderer.applyDelta(delta);
    }

    @Override
    public List<Rect2i> getExclusionZones() {
        var zones = super.getExclusionZones();
        zones.add(searchField.getTooltipArea());
        if (treeMode && this.treeRenderer.isExpanded()) {
            zones.add(this.treeRenderer.getExpandedViewportRect());
        }
        return zones;
    }

    @Override
    protected boolean searchForEmiItem(String itemName) {
        fillSearchField(searchField, itemName);
        return true;
    }

    public void postUpdate(CraftingStatus status) {
        Long2ObjectMap<CraftingStatusEntry> entries;
        if (this.status == null || status.isFullStatus()) {
            // Start from scratch.
            // We can't just reuse the status because we have to filter out deleted entries.
            entries = new Long2ObjectLinkedOpenHashMap<>();
        } else {
            // Merge the status entries.
            entries = new Long2ObjectLinkedOpenHashMap<>(this.status.getEntries().size());
            for (CraftingStatusEntry entry : this.status.getEntries()) {
                entries.put(entry.getSerial(), entry);
            }
        }

        for (CraftingStatusEntry entry : status.getEntries()) {
            if (entry.isDeleted()) {
                entries.remove(entry.getSerial());
                continue;
            }

            CraftingStatusEntry existingEntry = entries.get(entry.getSerial());
            if (existingEntry != null) {
                entries.put(entry.getSerial(), new CraftingStatusEntry(
                        existingEntry.getSerial(),
                        existingEntry.getWhat(),
                        entry.getStoredAmount(),
                        entry.getActiveAmount(),
                        entry.getPendingAmount()));
            } else {
                entries.put(entry.getSerial(), entry);
            }
        }

        List<CraftingStatusEntry> sortedEntries = new ArrayList<>(entries.values());
        Collections.sort(sortedEntries);
        this.status = new CraftingStatus(
                true,
                status.getElapsedTime(),
                status.getRemainingItemCount(),
                status.getStartItemCount(),
                sortedEntries);
    }

}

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

import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import dev.emi.emi.config.SidebarType;
import dev.emi.emi.runtime.EmiFavorites;
import dev.emi.emi.screen.EmiScreenManager;

import appeng.api.stacks.GenericStack;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.StackWithBounds;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.client.gui.widgets.IconButton;
import appeng.client.gui.widgets.Scrollbar;
import appeng.client.gui.widgets.ToggleButton;
import appeng.core.AEConfig;
import appeng.core.localization.GuiText;
import appeng.integration.modules.emi.EmiStackHelper;
import appeng.integration.modules.emi.IStackInteractionScreen;
import appeng.menu.me.crafting.CraftConfirmMenu;
import appeng.menu.me.crafting.CraftingPlanSummary;
import appeng.menu.me.crafting.CraftingPlanSummaryEntry;

import com.gto.ae.client.gui.IconsExtended;
import com.gto.ae.client.gui.crafting.CraftConfirmTreeRenderer;
import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.crafting.tree.CraftConfirmTreeSnapshot;

/**
 * This screen shows the computed crafting plan and allows the player to select a CPU on which it should be scheduled
 * for crafting.
 */
public class CraftConfirmScreen extends AEBaseScreen<CraftConfirmMenu> implements IStackInteractionScreen {

    private final CraftConfirmTableRenderer table;
    private final CraftConfirmTreeRenderer treeRenderer;
    private final ToggleButton treeModeButton;
    private boolean treeMode;

    private final Button start;
    private final Button startWithFollow;
    private final Button selectCPU;
    private final Button gto$addMissing;
    private final Scrollbar scrollbar;
    private final AETextField searchField;
    private final CraftingScreenTitle dialogTitle;
    private final NumberFormat byteFormat = NumberFormat.getCompactNumberInstance(Locale.US, NumberFormat.Style.SHORT);
    private long displayedCpuBytes = -1;
    private String formattedCpuBytes = "";
    @Nullable
    private CraftingPlanSummary displayedPlan;
    private final CraftingMaterialSearch<CraftingPlanSummaryEntry> materialSearch = new CraftingMaterialSearch<>(
            CraftingPlanSummaryEntry::getWhat);

    public CraftConfirmScreen(CraftConfirmMenu menu, Inventory playerInventory, Component title,
            ScreenStyle style) {
        super(menu, playerInventory, title, style);
        this.table = new CraftConfirmTableRenderer(this, 9, 19);
        this.treeRenderer = new CraftConfirmTreeRenderer(this, 9, 19, Math.max(120, this.imageWidth - 18), 5 * 23);
        byteFormat.setMaximumFractionDigits(1);
        byteFormat.setRoundingMode(RoundingMode.DOWN);

        this.scrollbar = widgets.addScrollBar("scrollbar", Scrollbar.BIG);

        this.dialogTitle = new CraftingScreenTitle(Minecraft.getInstance().font,
                style.getColor(PaletteColor.DEFAULT_TEXT_COLOR).toARGB());
        dialogTitle.setMessage(GuiText.CraftingPlan.text(GuiText.CalculatingWait.text()));
        widgets.add("dialogTitle", dialogTitle);
        setTextHidden(TEXT_ID_DIALOG_TITLE, true);

        this.searchField = widgets.addTextField("materialSearch", true);
        this.searchField.setPlaceholder(GuiText.SearchPlaceholder.text());
        this.searchField.setTooltipMessage(List.of(
                ExtendedLangs.SearchCraftingMaterials.text(),
                ExtendedLangs.SearchHoveredEmiItem.text()));
        this.searchField.setMaxLength(100);
        this.searchField.setResponder(term -> {
            materialSearch.setSearchTerm(term);
            treeRenderer.setSearchTerm(term);
            scrollbar.setCurrentScroll(0);
        });

        this.start = widgets.addButton("start", GuiText.Start.text(), this::start);
        this.start.active = false;
        this.startWithFollow = widgets.addButton("startWithFollow", ExtendedLangs.CraftStartWithFollow.text(),
                () -> menu.startJob(true));
        this.startWithFollow.setTooltip(Tooltip.create(ExtendedLangs.CraftStartWithFollowDesc.text()));
        this.startWithFollow.active = false;

        this.selectCPU = widgets.addButton("selectCpu", getNextCpuButtonLabel(), this::selectNextCpu);
        this.selectCPU.active = false;

        widgets.addButton("cancel", GuiText.Cancel.text(), menu::goBack);

        this.treeModeButton = new ToggleButton(
                Icon.VIEW_MODE_CRAFTING,
                Icon.VIEW_MODE_ALL,
                this::setTreeMode);
        this.treeModeButton.setTooltipOn(List.of(
                ExtendedLangs.CraftingGridMode.text(),
                ExtendedLangs.CraftingGridModeHint.text()));
        this.treeModeButton.setTooltipOff(List.of(
                ExtendedLangs.CraftingTreeMode.text(),
                ExtendedLangs.CraftingTreeModeHint.text()));
        addToLeftToolbar(this.treeModeButton);

        gto$addMissing = addToLeftToolbar(IconButton.simple(IconsExtended.MANUAL_PIN, this::gto$addMissing));
        gto$addMissing.setMessage(ExtendedLangs.CraftAddMissingToEmi.text().append("\n")
                .append(ExtendedLangs.CraftAddMissingToEmiDesc.text()));
        gto$addMissing.visible = false;
    }

    @Override
    protected void updateBeforeRender() {
        super.updateBeforeRender();

        var errorResult = menu.submitError.result();
        if (errorResult != null && errorResult.errorCode() != null) {
            switchToScreen(new CraftErrorScreen(this, errorResult.errorCode(), errorResult.errorDetail()));
            return;
        }

        this.selectCPU.setMessage(getNextCpuButtonLabel());

        CraftingPlanSummary plan = menu.getPlan();
        boolean planIsStartable;
        if (plan == null) {
            planIsStartable = false;
        } else {
            boolean simulationButAllowMissing = AEConfig.instance().isAllowMissingCraftingJobs() && plan.isSimulation();
            start.setMessage(simulationButAllowMissing ? ExtendedLangs.CraftMissingStart.text() : GuiText.Start.text());
            start.setTooltip(Tooltip.create(
                    simulationButAllowMissing ? ExtendedLangs.CraftMissingStartDesc.text() : GuiText.Start.text()));

            planIsStartable = !plan.isSimulation() || simulationButAllowMissing;
        }
        this.start.active = !this.menu.hasNoCPU() && planIsStartable;
        this.startWithFollow.active = this.start.active;
        this.selectCPU.active = planIsStartable;
        this.gto$addMissing.visible = plan != null && plan.isSimulation();

        // Show additional status about the selected CPU and plan when the planning is done
        if (plan != displayedPlan) {
            displayedPlan = plan;
            Component planDetails = GuiText.CalculatingWait.text();
            if (plan != null) {
                planDetails = GuiText.BytesUsed.text(byteFormat.format(plan.getUsedBytes()));
            }
            dialogTitle.setMessage(GuiText.CraftingPlan.text(planDetails));
        }
        Component cpuDetails = Component.empty();
        if (plan != null) {
            if (plan.isSimulation()) {
                cpuDetails = GuiText.PartialPlan.text();
            } else if (this.menu.getCpuAvailableBytes() > 0) {
                long cpuBytes = this.menu.getCpuAvailableBytes();
                if (cpuBytes != displayedCpuBytes) {
                    displayedCpuBytes = cpuBytes;
                    formattedCpuBytes = byteFormat.format(cpuBytes);
                }
                cpuDetails = GuiText.ConfirmCraftCpuStatus.text(
                        formattedCpuBytes,
                        this.menu.getCpuCoProcessors());
            } else {
                cpuDetails = GuiText.ConfirmCraftNoCpu.text();
            }
        }

        setTextContent("cpu_status", cpuDetails);

        final int size = plan != null ? materialSearch.filter(plan.getEntries()).size() : 0;
        scrollbar.setVisible(!treeMode);
        scrollbar.setRange(0, this.table.getScrollableRows(size), 1);
        this.treeModeButton.setState(this.treeMode);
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

    public void postConfirmTree(CraftConfirmTreeSnapshot snapshot) {
        this.treeRenderer.applySnapshot(snapshot);
    }

    private Component getNextCpuButtonLabel() {
        if (this.menu.hasNoCPU()) {
            return GuiText.NoCraftingCPUs.text();
        }

        Component cpuName;
        if (this.menu.cpuName == null) {
            cpuName = GuiText.Automatic.text();
        } else {
            cpuName = this.menu.cpuName;
        }

        return GuiText.SelectedCraftingCPU.text(cpuName);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float btn) {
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
    public void drawFG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX,
            int mouseY) {
        if (treeMode && !this.treeRenderer.isExpanded()) {
            this.treeRenderer.render(guiGraphics, mouseX, mouseY, false);
            return;
        }
        CraftingPlanSummary plan = menu.getPlan();
        if (!treeMode && plan != null) {
            this.table.render(guiGraphics, mouseX, mouseY, materialSearch.filter(plan.getEntries()),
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

    @org.jetbrains.annotations.Nullable
    @Override
    public StackWithBounds getStackUnderMouse(double mouseX, double mouseY) {
        var hovered = treeMode ? treeRenderer.getHoveredStack() : table.getHoveredStack();
        if (hovered != null) {
            return hovered;
        }
        return super.getStackUnderMouse(mouseX, mouseY);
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

    // Allow players to confirm a craft via the enter key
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
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                if (this.start.active) {
                    getMenu().startJob(startWithFollow.isFocused());
                }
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

    @Override
    protected boolean searchForEmiItem(String itemName) {
        fillSearchField(searchField, itemName);
        return true;
    }

    private void selectNextCpu() {
        getMenu().cycleSelectedCPU(!isHandlingRightClick());
    }

    private void start() {
        getMenu().startJob(false);
    }

    private void gto$addMissing(Button button) {
        var plan = menu.getPlan();
        if (plan == null) {
            return;
        }
        plan.getEntries().forEach(entry -> {
            if (entry.getMissingAmount() > 0) {
                EmiFavorites.addFavorite(
                        EmiStackHelper.toEmiStack(
                                new GenericStack(entry.getWhat(), entry.getWhat().getAmountPerUnit())));
                EmiScreenManager.repopulatePanels(SidebarType.FAVORITES);
            }
        });
    }
}

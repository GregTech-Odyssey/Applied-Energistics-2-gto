/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2015, AlgorithmX2, All rights reserved.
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

package appeng.client.gui.me.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.ultramega.ae2insertexportcard.AE2InsertExportCard;
import com.ultramega.ae2insertexportcard.registry.ModItems;
import com.ultramega.ae2insertexportcard.screen.UpgradeItemButton;
import com.ultramega.ae2insertexportcard.util.UpgradeType;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.AE2wtlibSlotSemantics;

import appeng.api.config.ActionItems;
import appeng.api.config.KeyTypeSelection;
import appeng.api.config.Setting;
import appeng.api.config.Settings;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.config.TypeFilter;
import appeng.api.config.ViewItems;
import appeng.api.implementations.blockentities.IMEChest;
import appeng.api.storage.AEKeyFilter;
import appeng.api.util.IConfigManager;
import appeng.client.Point;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.AESubScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.style.Blitter;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.style.TerminalStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.client.gui.widgets.ActionButton;
import appeng.client.gui.widgets.ISortSource;
import appeng.client.gui.widgets.KeyTypeSelectionButton;
import appeng.client.gui.widgets.ScrollableUpgradesPanel;
import appeng.client.gui.widgets.Scrollbar;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.client.gui.widgets.TabButton;
import appeng.client.gui.widgets.ToggleButton;
import appeng.client.gui.widgets.ToolboxPanel;
import appeng.core.AEConfig;
import appeng.core.definitions.AEItems;
import appeng.core.localization.GuiText;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.ConfigValuePacket;
import appeng.core.sync.packets.SwitchGuisPacket;
import appeng.helpers.WirelessTerminalMenuHost;
import appeng.integration.abstraction.ItemListMod;
import appeng.items.storage.ViewCellItem;
import appeng.menu.SlotSemantics;
import appeng.menu.me.common.GridInventoryEntry;
import appeng.menu.me.common.MEStorageMenu;
import appeng.menu.me.crafting.CraftingStatusMenu;
import appeng.util.IConfigManagerListener;
import appeng.util.Platform;
import appeng.util.prioritylist.IPartitionList;

import com.gto.ae.client.gui.IconsExtended;
import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.core.sync.packets.SetKeyTypeSelectionPacket;
import com.gto.ae.hooks.gui.menu.IRepoSlot;

public class MEStorageScreen<C extends MEStorageMenu>
        extends AEBaseScreen<C> implements ISortSource, IConfigManagerListener {

    private static final String TEXT_ID_ENTRIES_SHOWN = "entriesShown";

    private static final int MIN_ROWS = 2;

    private static String rememberedSearch = "";
    private final TerminalStyle style;
    protected final Repo repo;
    private final List<ItemStack> currentViewCells = new ArrayList<>();
    private final IConfigManager configSrc;
    private final boolean supportsViewCells;
    private TabButton craftingStatusBtn;
    private final AETextField searchField;
    private int rows = 0;
    private SettingToggleButton<ViewItems> viewModeToggle;
    private KeyTypeSelectionButton filterTypesButton;
    private SettingToggleButton<SortOrder> sortByToggle;
    private final SettingToggleButton<SortDir> sortDirToggle;
    private final ToggleButton manualPinnedRowToggle;
    private final ToggleButton freezeUpdatesToggle;
    private static final ResourceLocation INSERT_CARD_TEXTURE = new ResourceLocation(AE2InsertExportCard.MOD_ID,
            "textures/item/insert_card.png");
    private static final ResourceLocation EXPORT_CARD_TEXTURE = new ResourceLocation(AE2InsertExportCard.MOD_ID,
            "textures/item/export_card.png");

    @Nullable
    private UpgradeItemButton insertCardButton;
    @Nullable
    private UpgradeItemButton exportCardButton;
    private int currentMouseX = 0;
    private int currentMouseY = 0;
    private final Scrollbar scrollbar;

    public MEStorageScreen(C menu, Inventory playerInventory,
            Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);

        this.style = style.getTerminalStyle();
        if (this.style == null) {
            throw new IllegalStateException(
                    "Cannot construct screen " + getClass() + " without a terminalStyles setting");
        }

        this.searchField = widgets.addTextField("search");
        this.searchField.setPlaceholder(GuiText.SearchPlaceholder.text());

        this.scrollbar = widgets.addScrollBar("scrollbar", Scrollbar.BIG);
        this.repo = new Repo(scrollbar, this);
        this.repo.setShowManualPinnedRow(config.isShowManualPinnedRow());
        menu.setClientRepo(this.repo);
        this.repo.setUpdateViewListener(this::updateScrollbar);
        updateScrollbar();

        this.searchField.setResponder(this::setSearchText);

        this.imageWidth = this.style.getScreenWidth();
        this.imageHeight = this.style.getScreenHeight(0);

        this.configSrc = this.menu.getConfigManager();
        this.menu.setGui(this);

        List<Slot> viewCellSlots = menu.getSlots(SlotSemantics.VIEW_CELL);
        this.supportsViewCells = !viewCellSlots.isEmpty();

        List<ScrollableUpgradesPanel.SlotGroup> sideGroups = new ArrayList<>(3);
        List<Slot> upgradeSlots = menu.getSlots(SlotSemantics.UPGRADE);
        if (!upgradeSlots.isEmpty()) {
            sideGroups.add(ScrollableUpgradesPanel.SlotGroup.ofUpgrades(upgradeSlots, menu.getHost()));
        }
        List<Slot> singularitySlots = menu.getSlots(AE2wtlibSlotSemantics.SINGULARITY);
        if (!singularitySlots.isEmpty()) {
            sideGroups.add(new ScrollableUpgradesPanel.SlotGroup(
                    singularitySlots,
                    ScrollableUpgradesPanel.constantTooltip(
                            AEItems.QUANTUM_ENTANGLED_SINGULARITY.asItem().getDescription())));
        }
        if (this.supportsViewCells) {
            sideGroups.add(new ScrollableUpgradesPanel.SlotGroup(
                    viewCellSlots,
                    ScrollableUpgradesPanel.constantTooltip(GuiText.TerminalViewCellsTooltip.text())));
        }
        if (!sideGroups.isEmpty()) {
            String panelId = style.getWidget("viewCells") != null ? "viewCells" : "upgrades";
            this.widgets.add(panelId, new ScrollableUpgradesPanel(sideGroups));
        }

        if (this.style.isSupportsAutoCrafting()) {
            this.craftingStatusBtn = new TabButton(Icon.CRAFT_HAMMER,
                    GuiText.CraftingStatus.text(), btn -> showCraftingStatus());
            this.widgets.add("craftingStatus", this.craftingStatusBtn);
        }

        this.manualPinnedRowToggle = this.addToLeftToolbar(new ToggleButton(
                IconsExtended.MANUAL_PIN,
                IconsExtended.MANUAL_PIN_OFF,
                this::toggleManualPinnedRowVisibility));
        this.manualPinnedRowToggle.setTooltipOn(List.of(
                ExtendedLangs.TerminalManualPinnedRow.text(),
                ExtendedLangs.TerminalManualPinnedRowShown.text()));
        this.manualPinnedRowToggle.setTooltipOff(List.of(
                ExtendedLangs.TerminalManualPinnedRow.text(),
                ExtendedLangs.TerminalManualPinnedRowHidden.text()));

        // Same icon convention as the facility management terminal: the icon shows what pressing the button does, so
        // an open lock while frozen means "press to unfreeze" and a closed lock while live means "press to freeze".
        this.freezeUpdatesToggle = this.addToLeftToolbar(new ToggleButton(
                IconsExtended.VIEW_UNLOCKED,
                IconsExtended.VIEW_LOCKED,
                this::toggleFreezeUpdates));
        this.freezeUpdatesToggle.setTooltipOn(List.of(
                ExtendedLangs.TerminalFreezeUpdates.text(),
                ExtendedLangs.TerminalFreezeUpdatesOn.text()));
        this.freezeUpdatesToggle.setTooltipOff(List.of(
                ExtendedLangs.TerminalFreezeUpdates.text(),
                ExtendedLangs.TerminalFreezeUpdatesOff.text()));

        if (this.style.isSortable()) {
            this.sortByToggle = this.addToLeftToolbar(new SettingToggleButton<>(Settings.SORT_BY,
                    getSortBy(), Platform::isSortOrderAvailable, this::toggleServerSetting));
        }

        // Toggling between craftable/stored items only makes sense if the terminal supports auto-crafting
        if (this.style.isSupportsAutoCrafting()) {
            this.viewModeToggle = this.addToLeftToolbar(new SettingToggleButton<>(
                    Settings.VIEW_MODE, getSortDisplay(), this::toggleServerSetting));
        }

        if (this.menu.canConfigureTypeFilter()) {
            this.filterTypesButton = this.addToLeftToolbar(new KeyTypeSelectionButton(
                    getKeyTypeSelection(),
                    type -> this.menu.supportsKeyTypeForFilter(type),
                    selection -> {
                        this.menu.setKeyTypeSelection(selection);
                        NetworkHandler.instance().sendToServer(new SetKeyTypeSelectionPacket(selection));
                        this.repo.updateView();
                    }));
        }

        this.addToLeftToolbar(this.sortDirToggle = new SettingToggleButton<>(
                Settings.SORT_DIRECTION, getSortDir(), this::toggleServerSetting));

        this.addToLeftToolbar(new ActionButton(ActionItems.TERMINAL_SETTINGS, this::showSettings));

        appeng.api.config.TerminalStyle terminalStyle = config.getTerminalStyle();
        this.addToLeftToolbar(
                new SettingToggleButton<>(Settings.TERMINAL_STYLE, terminalStyle, this::toggleTerminalStyle));

        if (menu.getToolbox().isPresent()) {
            this.widgets.add("toolbox", new ToolboxPanel(style, menu.getToolbox().getName()));
        }

        // Restore previous search term
        if ((menu.isReturnedFromSubScreen() || config.isRememberLastSearch()) && rememberedSearch != null
                && !rememberedSearch.isEmpty()) {
            this.searchField.setValue(rememberedSearch);
            this.searchField.selectAll();
            setSearchText(rememberedSearch);
        }

        // Clear external search on open if configured, but not upon returning from a sub-screen
        if (!menu.isReturnedFromSubScreen() && config.isUseExternalSearch() && config.isClearExternalSearchOnOpen()) {
            ItemListMod.setSearchText("");
        }

        if (menu.getHost() instanceof WirelessTerminalMenuHost) {
            this.insertCardButton = new UpgradeItemButton(
                    btn -> menu.ae2InsertExportCard$openMenu(UpgradeType.INSERT),
                    INSERT_CARD_TEXTURE);
            this.insertCardButton.setMessage(Component.translatable(ModItems.INSERT_CARD.get().getDescriptionId()));
            this.addToLeftToolbar(this.insertCardButton);

            this.exportCardButton = new UpgradeItemButton(
                    btn -> menu.ae2InsertExportCard$openMenu(UpgradeType.EXPORT),
                    EXPORT_CARD_TEXTURE);
            this.exportCardButton.setMessage(Component.translatable(ModItems.EXPORT_CARD.get().getDescriptionId()));
            this.addToLeftToolbar(this.exportCardButton);
        }
    }

    private void showSettings() {
        switchToScreen(new TerminalSettingsScreen<>(this));
    }

    @Nullable
    protected IPartitionList createPartitionList(List<ItemStack> viewCells) {
        return ViewCellItem.createFilter(AEKeyFilter.none(), viewCells);
    }

    private boolean shouldCraftOnClick(GridInventoryEntry entry) {
        if (entry == null) {
            return false;
        }
        // Always auto-craft when viewing only craftable items
        if (isViewOnlyCraftable()) {
            return true;
        }

        // Otherwise only craft if there are no stored items
        return entry.getStoredAmount() == 0 && entry.isCraftable();
    }

    private void updateScrollbar() {
        scrollbar.setHeight(this.rows * style.getRow().getSrcHeight() - 2);
        int totalRows = this.repo.getTotalDisplayRows();
        scrollbar.setRange(0, totalRows - this.rows, Math.max(1, this.rows / 6));
    }

    private void showCraftingStatus() {
        NetworkHandler.instance().sendToServer(SwitchGuisPacket.openSubMenu(CraftingStatusMenu.TYPE));
    }

    @Override
    public void init() {
        var availableHeight = height - 2 * AEConfig.instance().getTerminalMargin();
        this.rows = Math.max(MIN_ROWS, config.getTerminalStyle().getRows(style.getPossibleRows(availableHeight)));

        // Size the menu according to the number of rows we decided to have
        this.imageHeight = style.getScreenHeight(rows);

        // Re-create the ME slots since the number of rows could have changed
        List<Slot> slots = this.menu.slots;
        slots.removeIf(slot -> slot instanceof RepoSlot);

        int repoIndex = 0;
        for (int row = 0; row < this.rows; row++) {
            for (int col = 0; col < style.getSlotsPerRow(); col++) {
                Point pos = style.getSlotPos(row, col);

                slots.add(new RepoSlot(this.repo, repoIndex++, pos.getX(), pos.getY()));
            }
        }

        super.init();

        if (shouldAutoFocus()) {
            setInitialFocus(this.searchField);
        }

        this.updateScrollbar();
    }

    @Override
    protected void updateBeforeRender() {
        super.updateBeforeRender();

        repo.setPaused(hasShiftDown());
        manualPinnedRowToggle.setState(repo.isShowManualPinnedRow());
        freezeUpdatesToggle.setState(menu.isViewFrozen());
        if (this.filterTypesButton != null) {
            var selected = getKeyTypeSelection();
            if (!selected.equals(this.filterTypesButton.getSelection())) {
                this.filterTypesButton.set(selected);
                this.repo.updateView();
            }
        }
        updateSearch();

        // Override the dialog title found in the screen JSON with the user-supplied name
        if (!this.title.getString().isEmpty()) {
            setTextContent(TEXT_ID_DIALOG_TITLE, this.title);
        } else if (this.menu.getTarget() instanceof IMEChest) {
            // ME Chest uses Item Terminals, but overrides the title
            setTextContent(TEXT_ID_DIALOG_TITLE, GuiText.Chest.text());
        }

        if (this.insertCardButton != null) {
            this.insertCardButton.setVisibility(menu.getHost().getInstalledUpgrades(ModItems.INSERT_CARD.get()) > 0);
            this.exportCardButton.setVisibility(menu.getHost().getInstalledUpgrades(ModItems.EXPORT_CARD.get()) > 0);
        }
    }

    private void updateSearch() {
        if (config.isUseExternalSearch()) {
            this.searchField.setVisible(false);
            var externalSearchText = ItemListMod.getSearchText();
            if (!Objects.equals(repo.getSearchString(), externalSearchText)) {
                setSearchText(externalSearchText);
            }

            var allEntries = repo.getAllEntries().size() + repo.getSyntheticPinnedEntryCount();
            var visibleEntries = repo.size();
            if (allEntries != visibleEntries) {
                setTextHidden(TEXT_ID_ENTRIES_SHOWN, false);
                setTextContent(TEXT_ID_ENTRIES_SHOWN, GuiText.ShowingOf.text(visibleEntries, allEntries));
            } else {
                setTextHidden(TEXT_ID_ENTRIES_SHOWN, true);
            }
        } else {
            this.searchField.setVisible(true);
            setTextHidden(TEXT_ID_ENTRIES_SHOWN, true);

            // This can change due to changes in the search settings sub-screen
            this.searchField.setTooltipMessage(List.of(
                    GuiText.SearchTooltip.text(),
                    GuiText.SearchTooltipModId.text(),
                    GuiText.SearchTooltipTag.text(),
                    GuiText.SearchTooltipToolTips.text(),
                    GuiText.SearchTooltipItemId.text(),
                    ExtendedLangs.SearchHoveredEmiItem.text()));

            // Sync the search text both ways but make the direction depend on which search has the focus
            if (config.isSyncWithExternalSearch()) {
                if (searchField.isFocused()) {
                    var searchText = searchField.getValue();
                    if (!Objects.equals(searchText, ItemListMod.getSearchText())) {
                        ItemListMod.setSearchText(searchText);
                    }
                } else if (ItemListMod.hasSearchFocus()) {
                    var externalSearchText = ItemListMod.getSearchText();
                    if (!Objects.equals(externalSearchText, searchField.getValue())) {
                        searchField.setValue(externalSearchText);
                    }
                }
            }
        }
    }

    @Override
    protected <P extends AEBaseScreen<C>> void onReturnFromSubScreen(AESubScreen<C, P> subScreen) {
        if (subScreen instanceof TerminalSettingsScreen<?>) {
            this.reinitalize();
            if (!config.isUseExternalSearch()) {
                setSearchText(searchField.getValue());
            }
        }
    }

    @Override
    public void drawFG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX,
            int mouseY) {
        this.currentMouseX = mouseX;
        this.currentMouseY = mouseY;

        // Render the pinned row decorations
        if (repo.hasPinnedRow()) {
            renderPinnedRowDecorations(guiGraphics);
        }

        // Show the number of active crafting jobs
        if (this.craftingStatusBtn != null && menu.activeCraftingJobs != -1) {
            // The stack size renderer expects a 16x16 slot, while the button is normally
            // bigger
            int x = this.craftingStatusBtn.getX() + (this.craftingStatusBtn.getWidth() - 18) / 2;
            int y = this.craftingStatusBtn.getY() + (this.craftingStatusBtn.getHeight() - 18) / 2;

            StackSizeRenderer.renderSizeLabel(guiGraphics, font, x - this.leftPos, y - this.topPos,
                    String.valueOf(menu.activeCraftingJobs));
        }
    }

    private void renderPinnedRowDecorations(GuiGraphics guiGraphics) {
        for (Slot slot : menu.slots) {
            if (slot instanceof IRepoSlot repoSlot) {
                repoSlot.renderDecoration(guiGraphics);
            }
        }
    }

    private void handleAltPinnedInteraction(RepoSlot repoSlot) {
        var entry = repoSlot.getEntry();
        if (entry == null || entry.getWhat() == null) {
            return;
        }

        var pinnedRowReason = repo.getPinnedRowReason(repoSlot.getRepoViewIndex());
        if (pinnedRowReason == PinnedKeys.PinReason.MANUAL) {
            PinnedKeys.unpin(entry.getWhat());
        } else if (pinnedRowReason == null) {
            PinnedKeys.pinKey(entry.getWhat(), PinnedKeys.PinReason.MANUAL);
        } else {
            return;
        }

        repo.rebuildView();
        updateScrollbar();
    }

    @Override
    public boolean mouseClicked(double xCoord, double yCoord, int btn) {
        // Right-clicking on the search field should clear it
        if (this.searchField.isMouseOver(xCoord, yCoord) && btn == 1) {
            this.searchField.setValue("");
            setSearchText("");
            // Don't return immediately to also grab focus.
        }

        if (hasAltDown()) {
            Slot slot = this.findSlot(xCoord, yCoord);
            if (slot instanceof RepoSlot repoSlot) {
                handleAltPinnedInteraction(repoSlot);
                return true;
            }
        }

        // handler for middle mouse button crafting in survival mode
        if (Minecraft.getInstance().options.keyPickItem.matchesMouse(btn)) {
            Slot slot = this.findSlot(xCoord, yCoord);
            if (slot instanceof IRepoSlot repoSlot && repoSlot.isCraftable()) {
                repoSlot.handleGridInventoryEntryMouseClick(menu, btn, ClickType.CLONE,
                        shouldCraftOnClick(repoSlot.getEntry()));
                return true;
            }
        }

        return super.mouseClicked(xCoord, yCoord, btn);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double wheelDelta) {
        if (wheelDelta != 0 && hasShiftDown()) {
            if (this.findSlot(x, y) instanceof IRepoSlot repoSlot) {
                repoSlot.mouseScrolled(menu, wheelDelta);
                return true;
            }
        }
        return super.mouseScrolled(x, y, wheelDelta);
    }

    @Override
    protected void slotClicked(Slot slot, int slotIdx, int mouseButton, ClickType clickType) {
        if (slot instanceof IRepoSlot repoSlot) {
            repoSlot.handleGridInventoryEntryMouseClick(menu, mouseButton, clickType,
                    shouldCraftOnClick(repoSlot.getEntry()));
            return;
        }

        super.slotClicked(slot, slotIdx, mouseButton, clickType);
    }

    @Override
    public void removed() {
        super.removed();
        storeState();

        // Mark any keys as pruneable that were pinned due to crafting, but are no longer pending
        // they will be removed the next time the screen is opened fresh
        for (var entry : repo.getPinnedEntries(PinnedKeys.PinReason.CRAFTING)) {
            var info = PinnedKeys.getPinInfo(entry.getWhat());
            if (info != null && info.reason == PinnedKeys.PinReason.CRAFTING
                    && !PendingCraftingJobs.hasPendingJob(entry.getWhat())) {
                info.canPrune = true;
            }
        }
    }

    @Override
    public void drawBG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX,
            int mouseY, float partialTicks) {

        int y = offsetY;
        style.getHeader().dest(offsetX, y).blit(guiGraphics);
        y += style.getHeader().getSrcHeight();

        // To draw the first/last row, we need to at least draw 2
        int rowsToDraw = Math.max(2, this.rows);
        for (int x = 0; x < rowsToDraw; x++) {
            Blitter row = style.getRow();
            if (x == 0) {
                row = style.getFirstRow();
            } else if (x + 1 == rowsToDraw) {
                row = style.getLastRow();
            }
            row.dest(offsetX, y).blit(guiGraphics);
            y += style.getRow().getSrcHeight();
        }

        style.getBottom().dest(offsetX, y).blit(guiGraphics);

        // Draw the overlay for the pinned rows
        for (int row = 0; row < repo.getPinnedRowCount(); row++) {
            Point rowPos = style.getSlotPos(row, 0);
            Blitter.texture("guis/terminal.png")
                    .src(0, 204, 162, 18)
                    .dest(offsetX + rowPos.getX() - 1, offsetY + rowPos.getY() - 1)
                    .blit(guiGraphics);
        }

        if (this.searchField != null) {
            this.searchField.render(guiGraphics, mouseX, mouseY, partialTicks);
        }

    }

    @Override
    public void renderSlot(GuiGraphics guiGraphics, Slot s) {
        if (s instanceof IRepoSlot repoSlot) {
            repoSlot.renderSlot(guiGraphics, repo, config.isUseLargeFonts(), isViewOnlyCraftable());
            return;
        }

        super.renderSlot(guiGraphics, s);
    }

    /**
     * @return True if the terminal should only show craftable items.
     */
    protected final boolean isViewOnlyCraftable() {
        return viewModeToggle != null && viewModeToggle.getCurrentValue() == ViewItems.CRAFTABLE;
    }

    @Override
    protected void renderTooltip(@NotNull GuiGraphics guiGraphics, int x, int y) {
        if (this.hoveredSlot instanceof IRepoSlot repoSlot) {
            repoSlot.renderTooltip(
                    menu, guiGraphics,
                    x, y,
                    this::drawTooltip,
                    (g, x1, y1, lines) -> renderKeyTooltipThroughItemAPI(g, repoSlot.getEntry().getWhat(), x1, y1,
                            lines),
                    isViewOnlyCraftable());
            return;
        }

        super.renderTooltip(guiGraphics, x, y);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (character == ' ' && this.searchField.isFocused() && this.searchField.getValue().isEmpty()) {
            return true;
        }

        return super.charTyped(character, modifiers);
    }

    private boolean shouldAutoFocus() {
        return config.isAutoFocusSearch()
                && !config.isUseExternalSearch();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int p_keyPressed_3_) {
        if (this.searchField.isFocused() && keyCode == GLFW.GLFW_KEY_ENTER) {
            this.searchField.setFocused(false);
            this.setFocused(null);
            return true;
        }

        return super.keyPressed(keyCode, scanCode, p_keyPressed_3_);
    }

    @Override
    protected boolean searchForEmiItem(String itemName) {
        if (config.isUseExternalSearch()) {
            ItemListMod.setSearchText(itemName);
            setSearchText(itemName);
        } else {
            fillSearchField(searchField, itemName);
        }
        return true;
    }

    private boolean isHovered() {
        return isHovering(0, 0, this.imageWidth, this.imageHeight, currentMouseX, currentMouseY);
    }

    @Override
    public void containerTick() {
        this.repo.setPower(this.menu.isPowered());

        if (this.supportsViewCells) {
            List<ItemStack> viewCells = this.menu.getViewCells();
            if (!this.currentViewCells.equals(viewCells)) {
                this.currentViewCells.clear();
                this.currentViewCells.addAll(viewCells);
                this.repo.setPartitionList(createPartitionList(viewCells));
            }
        }

        super.containerTick();
    }

    @Override
    public SortOrder getSortBy() {
        return this.configSrc.getSetting(Settings.SORT_BY);
    }

    @Override
    public SortDir getSortDir() {
        return this.configSrc.getSetting(Settings.SORT_DIRECTION);
    }

    @Override
    public ViewItems getSortDisplay() {
        return this.configSrc.getSetting(Settings.VIEW_MODE);
    }

    @Override
    public TypeFilter getTypeFilter() {
        return this.configSrc.getSetting(Settings.TYPE_FILTER);
    }

    @Override
    public KeyTypeSelection getKeyTypeSelection() {
        return this.menu.getKeyTypeSelection();
    }

    @Override
    public void onSettingChanged(IConfigManager manager, Setting<?> setting) {
        if (this.sortByToggle != null) {
            this.sortByToggle.set(getSortBy());
        }

        if (this.sortDirToggle != null) {
            this.sortDirToggle.set(getSortDir());
        }

        if (this.viewModeToggle != null) {
            this.viewModeToggle.set(getSortDisplay());
        }

        if (this.filterTypesButton != null) {
            this.filterTypesButton.set(getKeyTypeSelection());
        }

        this.repo.updateView();
    }

    private void toggleTerminalStyle(SettingToggleButton<appeng.api.config.TerminalStyle> btn, boolean backwards) {
        appeng.api.config.TerminalStyle next = btn.getNextValue(backwards);
        config.setTerminalStyle(next);
        btn.set(next);
        this.reinitalize();
    }

    private <SE extends Enum<SE>> void toggleServerSetting(SettingToggleButton<SE> btn, boolean backwards) {
        SE next = btn.getNextValue(backwards);
        NetworkHandler.instance().sendToServer(new ConfigValuePacket(btn.getSetting(), next));
        btn.set(next);
    }

    private void setSearchText(String text) {
        repo.setSearchString(text);
        repo.updateView();
        updateScrollbar();
    }

    private void toggleManualPinnedRowVisibility(boolean state) {
        config.setShowManualPinnedRow(state);
        repo.setShowManualPinnedRow(state);
        repo.rebuildView();
        updateScrollbar();
    }

    private void toggleFreezeUpdates(boolean state) {
        // Update the local state right away, the server confirms it with the next sync
        this.menu.viewFrozen = state;
        this.menu.setViewFrozen(state);
    }

    private void reinitalize() {
        storeState();
        new ArrayList<>(this.children()).forEach(this::removeWidget);
        this.init();
    }

    /**
     * Store current terminal state, so it can be restored by the next constructor call of {@link MEStorageScreen}. Call
     * this manually if you need to store state before switching screens without explicitly removing the previous
     * screen.
     */
    public void storeState() {
        rememberedSearch = this.searchField.getValue();
    }
}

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

package appeng.client.gui.me.patternaccess;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

import com.google.common.collect.HashMultimap;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import appeng.api.config.Settings;
import appeng.api.config.ShowPatternProviders;
import appeng.api.config.TerminalStyle;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyIntMap;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AETextField;
import appeng.client.gui.widgets.Scrollbar;
import appeng.client.gui.widgets.ServerSettingToggleButton;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.client.gui.widgets.ToggleButton;
import appeng.client.guidebook.document.LytRect;
import appeng.client.guidebook.render.SimpleRenderContext;
import appeng.core.AEConfig;
import appeng.core.AppEng;
import appeng.core.localization.GuiText;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.InventoryActionPacket;
import appeng.helpers.InventoryAction;
import appeng.menu.implementations.PatternAccessTermMenu;

import com.gto.ae.api.config.ExtendedSettings;
import com.gto.ae.client.gui.IconsExtended;
import com.gto.ae.client.gui.widgets.ExpandableToggleButton;
import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.menu.ShowMolecularAssembler;

public class PatternAccessTermScreen<C extends PatternAccessTermMenu> extends AEBaseScreen<C> {
    private static final Logger LOGGER = LoggerFactory.getLogger(PatternAccessTermScreen.class);

    private static final int GUI_WIDTH = 195;
    private static final int GUI_TOP_AND_BOTTOM_PADDING = 54;

    private static final int GUI_PADDING_X = 8;
    private static final int GUI_PADDING_Y = 6;

    private static final int GUI_HEADER_HEIGHT = 17;
    private static final int GUI_FOOTER_HEIGHT = 99;
    private static final int COLUMNS = 9;

    /**
     * Additional margin in pixel for a text row inside the scrolling box.
     */
    private static final int PATTERN_PROVIDER_NAME_MARGIN_X = 2;

    /**
     * The maximum length for the string of a text row in pixel.
     */
    private static final int TEXT_MAX_WIDTH = 155;
    private static final int TEXT_SCROLL_PAUSE_MS = 500;
    private static final int TEXT_SCROLL_PIXELS_PER_SECOND = 30;

    /**
     * Height of a table-row in pixels.
     */
    private static final int ROW_HEIGHT = 18;

    /**
     * Size of a slot in both x and y dimensions in pixel, most likely always the same as ROW_HEIGHT.
     */
    private static final int SLOT_SIZE = ROW_HEIGHT;

    // Bounding boxes of key areas in the UI texture.
    // The upper part of the UI, anything above the scrollable area (incl. its top border)
    private static final Rect2i HEADER_BBOX = new Rect2i(0, 0, GUI_WIDTH, GUI_HEADER_HEIGHT);
    // Background for a text row in the scroll-box.
    // Spans across the whole texture including the right and left borders including the scrollbar.
    // Covers separate textures for the top, middle and bottoms rows for more customization.
    private static final Rect2i ROW_TEXT_TOP_BBOX = new Rect2i(0, 17, GUI_WIDTH, ROW_HEIGHT);
    private static final Rect2i ROW_TEXT_MIDDLE_BBOX = new Rect2i(0, 53, GUI_WIDTH, ROW_HEIGHT);
    private static final Rect2i ROW_TEXT_BOTTOM_BBOX = new Rect2i(0, 89, GUI_WIDTH, ROW_HEIGHT);
    // Background for a inventory row in the scroll-box.
    // Spans across the whole texture including the right and left borders including the scrollbar.
    // Covers separate textures for the top, middle and bottoms rows for more customization.
    private static final Rect2i ROW_INVENTORY_TOP_BBOX = new Rect2i(0, 35, GUI_WIDTH, ROW_HEIGHT);
    private static final Rect2i ROW_INVENTORY_MIDDLE_BBOX = new Rect2i(0, 71, GUI_WIDTH, ROW_HEIGHT);
    private static final Rect2i ROW_INVENTORY_BOTTOM_BBOX = new Rect2i(0, 107, GUI_WIDTH, ROW_HEIGHT);
    // This is the lower part of the UI, anything below the scrollable area (incl. its bottom border)
    private static final Rect2i FOOTER_BBOX = new Rect2i(0, 125, GUI_WIDTH, GUI_FOOTER_HEIGHT);

    private static final Comparator<PatternContainerGroup> GROUP_COMPARATOR = Comparator
            .comparing(group -> group.name().getString().toLowerCase(Locale.ROOT));

    private final Long2ObjectOpenHashMap<PatternContainerRecord> byId = new Long2ObjectOpenHashMap<>();
    // Used to show multiple pattern providers with the same name under a single header
    private final HashMultimap<PatternContainerGroup, PatternContainerRecord> byGroup = HashMultimap.create();
    private final ArrayList<PatternContainerGroup> groups = new ArrayList<>();
    private final ArrayList<Row> rows = new ArrayList<>();
    private PatternContainerGroup scrollingGroup;
    private long scrollingGroupHoverStart;

    private final Map<String, Set<Object>> cachedSearches = new WeakHashMap<>();
    private final Scrollbar scrollbar;
    private final AETextField searchField;
    private final ExpandableToggleButton<ShowMolecularAssembler> gtolib$showMolecularAssembler;
    private final ToggleButton gto$duplicateFilterButton;
    private final ToggleButton gto$invalidFilterButton;
    private final ToggleButton gto$batchMoveButton;
    private boolean gto$filterDuplicates;
    private boolean gto$filterInvalid;
    private boolean gto$batchMoveMode;
    private boolean gto$hasRevisions;
    private final AEKeyIntMap<AEKey> gto$outputCounts = new AEKeyIntMap<>();
    private final LongArrayList gto$selectedContainers = new LongArrayList();
    private final IntArrayList gto$selectedSlots = new IntArrayList();

    private boolean refreshPending;
    private int visibleRows = 0;

    private final ServerSettingToggleButton<ShowPatternProviders> showPatternProviders;

    public PatternAccessTermScreen(C menu, Inventory playerInventory,
            Component title, ScreenStyle style) {
        super(menu, playerInventory, title, style);
        this.scrollbar = widgets.addScrollBar("scrollbar", Scrollbar.BIG);
        this.imageWidth = GUI_WIDTH;

        // Add a terminalstyle button
        TerminalStyle terminalStyle = AEConfig.instance().getTerminalStyle();
        this.addToLeftToolbar(
                new SettingToggleButton<>(Settings.TERMINAL_STYLE, terminalStyle, this::toggleTerminalStyle));

        showPatternProviders = new ServerSettingToggleButton(Settings.TERMINAL_SHOW_PATTERN_PROVIDERS,
                ShowPatternProviders.VISIBLE);

        this.addToLeftToolbar(showPatternProviders);

        this.searchField = widgets.addTextField("search");
        this.searchField.setResponder(str -> this.refreshList());
        this.searchField.setPlaceholder(GuiText.SearchPlaceholder.text());
        this.searchField.setTooltipMessage(
                Collections.singletonList(ExtendedLangs.SearchHoveredEmiItem.text()));
        gtolib$showMolecularAssembler = new ExpandableToggleButton<>(
                ExtendedSettings.TERMINAL_SHOW_MOLECULAR_ASSEMBLERS,
                ShowMolecularAssembler.ALL,
                ExpandableToggleButton::sendToServer, ExpandableToggleButton.LayoutDirection.LEFT);
        this.addToLeftToolbar(gtolib$showMolecularAssembler);

        this.gto$duplicateFilterButton = new ToggleButton(
                IconsExtended.FILTER_BOTH,
                IconsExtended.FILTER_NONE,
                ExtendedLangs.PatternFilterDuplicates.text(),
                ExtendedLangs.PatternFilterDuplicatesDesc.text(),
                state -> {
                    this.gto$filterDuplicates = state;
                    this.cachedSearches.clear();
                    this.refreshList();
                });
        this.addToLeftToolbar(this.gto$duplicateFilterButton);

        this.gto$invalidFilterButton = new ToggleButton(
                IconsExtended.WORLING_STATUS_BUSY,
                IconsExtended.WORLING_STATUS_NONE,
                ExtendedLangs.PatternFilterInvalid.text(),
                ExtendedLangs.PatternFilterInvalidDesc.text(),
                state -> {
                    this.gto$filterInvalid = state;
                    this.cachedSearches.clear();
                    this.refreshList();
                });
        this.addToLeftToolbar(this.gto$invalidFilterButton);

        this.gto$batchMoveButton = new ToggleButton(
                IconsExtended.ENCODING_TO_INVENTORY,
                IconsExtended.VIEW_UNLOCKED,
                ExtendedLangs.PatternBatchMove.text(),
                ExtendedLangs.PatternBatchMoveDesc.text(),
                state -> {
                    if (state && !gto$hasRevisions) {
                        menu.getPlayer().displayClientMessage(ExtendedLangs.PatternBatchMoveUnavailable.text(), false);
                        return;
                    }
                    this.gto$batchMoveMode = state;
                    if (!state) {
                        this.gto$clearSelection();
                    }
                });
        this.addToLeftToolbar(this.gto$batchMoveButton);
    }

    @Override
    public void init() {
        this.visibleRows = Math.max(2, config.getTerminalStyle().getRows(
                (this.height - GUI_HEADER_HEIGHT - GUI_FOOTER_HEIGHT - GUI_TOP_AND_BOTTOM_PADDING) / ROW_HEIGHT));
        // Render inventory in correct place.
        this.imageHeight = GUI_HEADER_HEIGHT + GUI_FOOTER_HEIGHT + this.visibleRows * ROW_HEIGHT;

        super.init();

        // Auto focus search field
        this.setInitialFocus(this.searchField);

        // numLines may have changed, recalculate scroll bar.
        this.resetScrollbar();
    }

    @Override
    public void drawFG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX,
            int mouseY) {

        this.menu.slots.removeIf(slot -> slot instanceof PatternSlot);

        int textColor = style.getColor(PaletteColor.DEFAULT_TEXT_COLOR).toARGB();

        final int scrollLevel = scrollbar.getCurrentScroll();
        boolean showSelection = this.gto$batchMoveMode && !this.gto$selectedSlots.isEmpty();
        boolean scrollingGroupHovered = false;
        int i = 0;
        for (; i < this.visibleRows; ++i) {
            if (scrollLevel + i < this.rows.size()) {
                var row = this.rows.get(scrollLevel + i);
                if (row instanceof SlotsRow(PatternContainerRecord container, int offset, int slots)) {
                    // Note: We have to shift everything after the header up by 1 to avoid black line duplication.
                    for (int col = 0; col < slots; col++) {
                        var slot = new PatternSlot(
                                container,
                                offset + col,
                                col * SLOT_SIZE + GUI_PADDING_X,
                                (i + 1) * SLOT_SIZE);
                        this.menu.slots.add(slot);

                        // Indicate invalid, duplicate, and batch-selected patterns
                        var pattern = container.getInventory().getStackInSlot(offset + col);
                        if (!pattern.isEmpty()) {
                            var output = container.primaryOutputs[offset + col];
                            if (output == null) {
                                guiGraphics.fill(
                                        slot.x,
                                        slot.y,
                                        slot.x + 16,
                                        slot.y + 16,
                                        0x7fff0000);
                            } else if (this.gto$outputCounts.getInt(output) > 1) {
                                guiGraphics.fill(
                                        slot.x,
                                        slot.y,
                                        slot.x + 16,
                                        slot.y + 16,
                                        0x55ffaa00);
                            }
                        }
                        if (showSelection && this.gto$isSelected(container.getServerId(), offset + col)) {
                            guiGraphics.fill(
                                    slot.x,
                                    slot.y,
                                    slot.x + 16,
                                    slot.y + 16,
                                    0x663399ff);
                        }
                    }
                } else if (row instanceof GroupHeaderRow(PatternContainerGroup group)) {
                    if (group.icon() != null) {
                        var renderContext = new SimpleRenderContext(LytRect.empty(), guiGraphics);
                        renderContext.renderItem(
                                group.icon().getReadOnlyStack(),
                                GUI_PADDING_X + PATTERN_PROVIDER_NAME_MARGIN_X,
                                GUI_PADDING_Y + GUI_HEADER_HEIGHT + i * ROW_HEIGHT,
                                8,
                                8);
                    }

                    final int rows = this.byGroup.get(group).size();

                    FormattedText displayName;
                    if (rows > 1) {
                        displayName = Component.empty()
                                .append(group.name())
                                .append(Component.literal(" (" + rows + ')'));
                    } else {
                        displayName = group.name();
                    }

                    int textX = GUI_PADDING_X + PATTERN_PROVIDER_NAME_MARGIN_X + 10;
                    int textY = GUI_PADDING_Y + GUI_HEADER_HEIGHT + i * ROW_HEIGHT;
                    int textWidth = TEXT_MAX_WIDTH - 10;
                    int fullTextWidth = font.width(displayName);
                    boolean hovered = getHoveredLineIndex(mouseX, mouseY) == scrollLevel + i;

                    if (fullTextWidth > textWidth && hovered) {
                        scrollingGroupHovered = true;
                        if (!group.equals(scrollingGroup)) {
                            scrollingGroup = group;
                            scrollingGroupHoverStart = Util.getMillis();
                        }

                        int scrollOffset = getTextScrollOffset(fullTextWidth - textWidth);
                        var text = Language.getInstance().getVisualOrder(displayName);
                        guiGraphics.enableScissor(offsetX + textX, offsetY + textY,
                                offsetX + textX + textWidth, offsetY + textY + font.lineHeight);
                        guiGraphics.drawString(font, text, textX - scrollOffset, textY, textColor, false);
                        guiGraphics.disableScissor();
                    } else {
                        var text = Language.getInstance().getVisualOrder(
                                this.font.substrByWidth(displayName, textWidth));
                        guiGraphics.drawString(font, text, textX, textY, textColor, false);
                    }
                }
            }
        }
        if (!scrollingGroupHovered) {
            scrollingGroup = null;
        }
    }

    private int getTextScrollOffset(int maxOffset) {
        long travelTime = Math.max(1, maxOffset * 1000L / TEXT_SCROLL_PIXELS_PER_SECOND);
        long cycleTime = TEXT_SCROLL_PAUSE_MS * 2L + travelTime * 2L;
        long elapsed = (Util.getMillis() - scrollingGroupHoverStart) % cycleTime;
        if (elapsed < TEXT_SCROLL_PAUSE_MS) {
            return 0;
        }
        elapsed -= TEXT_SCROLL_PAUSE_MS;
        if (elapsed < travelTime) {
            return (int) (maxOffset * elapsed / travelTime);
        }
        elapsed -= travelTime;
        if (elapsed < TEXT_SCROLL_PAUSE_MS) {
            return maxOffset;
        }
        elapsed -= TEXT_SCROLL_PAUSE_MS;
        return maxOffset - (int) (maxOffset * elapsed / travelTime);
    }

    @Override
    protected void renderTooltip(@NotNull GuiGraphics guiGraphics, int x, int y) {
        // Draw line tooltip
        if (hoveredSlot == null) {
            var hoveredLineIndex = getHoveredLineIndex(x, y);
            if (hoveredLineIndex != -1) {
                var row = rows.get(hoveredLineIndex);
                if (row instanceof GroupHeaderRow(PatternContainerGroup group) && !group.tooltip().isEmpty()) {
                    guiGraphics.renderTooltip(font, group.tooltip(), Optional.empty(), x, y);
                    return;
                }
            }
        }
        super.renderTooltip(guiGraphics, x, y);
    }

    private int getHoveredLineIndex(int x, int y) {
        x = x - leftPos - GUI_PADDING_X;
        y = y - topPos - SLOT_SIZE; // Header is exactly one slot in size
        if (x < 0 || y < 0) {
            return -1;
        }
        if (x >= SLOT_SIZE * COLUMNS || y >= visibleRows * ROW_HEIGHT) {
            return -1;
        }

        var rowIndex = scrollbar.getCurrentScroll() + y / ROW_HEIGHT;
        if (rowIndex < 0 || rowIndex >= rows.size()) {
            return -1;
        }
        return rowIndex;
    }

    @Override
    public boolean mouseClicked(double xCoord, double yCoord, int btn) {
        if (btn == 1 && this.searchField.isMouseOver(xCoord, yCoord)) {
            this.searchField.setValue("");
            // Don't return immediately to also grab focus.
        }

        return super.mouseClicked(xCoord, yCoord, btn);
    }

    @Override
    protected void slotClicked(Slot slot, int slotIdx, int mouseButton, ClickType clickType) {
        if (slot instanceof PatternSlot machineSlot) {
            if (this.gto$batchMoveMode) {
                if (clickType == ClickType.PICKUP && mouseButton == 1) {
                    this.gto$clearSelection();
                    return;
                }
                if (clickType == ClickType.QUICK_MOVE && mouseButton == 0) {
                    this.gto$selectProviderPatterns(machineSlot.getMachineInv());
                    return;
                }
                if (clickType != ClickType.PICKUP || mouseButton != 0)
                    return;
                long serverId = machineSlot.getMachineInv().getServerId();
                var stack = machineSlot.getItem();
                if (stack.isEmpty()) {
                    if (!this.gto$selectedSlots.isEmpty()) {
                        boolean hasOtherContainer = false;
                        for (int i = 0, n = this.gto$selectedContainers.size(); i < n; i++) {
                            if (this.gto$selectedContainers.getLong(i) != serverId) {
                                hasOtherContainer = true;
                                break;
                            }
                        }
                        if (hasOtherContainer) {
                            int[] revisions = new int[gto$selectedSlots.size()];
                            for (int i = 0; i < revisions.length; i++) {
                                var record = byId.get(gto$selectedContainers.getLong(i));
                                int selectedSlot = gto$selectedSlots.getInt(i);
                                if (record == null || selectedSlot < 0 || selectedSlot >= record.revisions.length) {
                                    this.gto$clearSelection();
                                    return;
                                }
                                revisions[i] = record.revisions[selectedSlot];
                            }
                            this.menu.batchMovePatterns(
                                    serverId,
                                    this.gto$selectedContainers.toLongArray(),
                                    this.gto$selectedSlots.toIntArray(), revisions);
                            this.gto$clearSelection();
                        }
                    }
                } else if (machineSlot.getMachineInv().primaryOutputs[machineSlot.slot] != null) {
                    this.gto$toggleSelect(serverId, machineSlot.slot);
                } else {
                    menu.getPlayer().displayClientMessage(GuiText.InvalidPattern.text(), false);
                }
                return;
            }

            InventoryAction action = null;

            switch (clickType) {
                case PICKUP: // pickup / set-down.
                    action = mouseButton == 1 ? InventoryAction.SPLIT_OR_PLACE_SINGLE
                            : InventoryAction.PICKUP_OR_SET_DOWN;
                    break;
                case QUICK_MOVE:
                    action = mouseButton == 1 ? InventoryAction.PICKUP_SINGLE : InventoryAction.SHIFT_CLICK;
                    break;

                case CLONE: // creative dupe:
                    if (getPlayer().getAbilities().instabuild) {
                        action = InventoryAction.CREATIVE_DUPLICATE;
                    }

                    break;

                default:
                case THROW: // drop item:
            }

            if (action != null) {
                final InventoryActionPacket p = new InventoryActionPacket(action, machineSlot.slot,
                        machineSlot.getMachineInv().getServerId());
                NetworkHandler.instance().sendToServer(p);
            }

            return;
        }

        super.slotClicked(slot, slotIdx, mouseButton, clickType);
    }

    @Override
    public void drawBG(GuiGraphics guiGraphics, int offsetX, int offsetY, int mouseX,
            int mouseY, float partialTicks) {
        // Draw the top of the dialog
        blit(guiGraphics, offsetX, offsetY, HEADER_BBOX);

        final int scrollLevel = scrollbar.getCurrentScroll();

        int currentY = offsetY + GUI_HEADER_HEIGHT;

        // Draw the footer now so slots will draw on top of it
        blit(guiGraphics, offsetX, currentY + this.visibleRows * ROW_HEIGHT, FOOTER_BBOX);

        for (int i = 0; i < this.visibleRows; ++i) {
            // Draw the dialog background for this row
            // Skip 1 pixel for the first row in order to not over-draw on the top scrollbox border,
            // and do the same but for the bottom border on the last row
            boolean firstLine = i == 0;
            boolean lastLine = i == this.visibleRows - 1;

            // Draw the background for the slots in an inventory row
            Rect2i bbox = selectRowBackgroundBox(false, firstLine, lastLine);
            blit(guiGraphics, offsetX, currentY, bbox);
            if (scrollLevel + i < this.rows.size()) {
                var row = this.rows.get(scrollLevel + i);
                if (row instanceof SlotsRow slotsRow) {
                    bbox = selectRowBackgroundBox(true, firstLine, lastLine);
                    bbox.setWidth(GUI_PADDING_X + SLOT_SIZE * slotsRow.slots - 1);
                    blit(guiGraphics, offsetX, currentY, bbox);
                }
            }

            currentY += ROW_HEIGHT;
        }
    }

    private Rect2i selectRowBackgroundBox(boolean isInvLine, boolean firstLine, boolean lastLine) {
        if (isInvLine) {
            if (firstLine) {
                return ROW_INVENTORY_TOP_BBOX;
            } else if (lastLine) {
                return ROW_INVENTORY_BOTTOM_BBOX;
            } else {
                return ROW_INVENTORY_MIDDLE_BBOX;
            }
        } else if (firstLine) {
            return ROW_TEXT_TOP_BBOX;
        } else if (lastLine) {
            return ROW_TEXT_BOTTOM_BBOX;
        } else {
            return ROW_TEXT_MIDDLE_BBOX;
        }
    }

    @Override
    public boolean charTyped(char character, int key) {
        if (character == ' ' && this.searchField.getValue().isEmpty()) {
            return true;
        }
        return super.charTyped(character, key);
    }

    @Override
    protected boolean searchForEmiItem(String itemName) {
        fillSearchField(searchField, itemName);
        return true;
    }

    public void clear() {
        clear(false);
    }

    public void clear(boolean supportsRevisions) {
        this.byId.clear();
        gto$hasRevisions = supportsRevisions;
        gto$batchMoveMode = false;
        this.gto$clearSelection();
        this.gto$outputCounts.clear();
        // invalid caches on refresh
        this.cachedSearches.clear();
        this.refreshList();
    }

    public void postFullUpdate(long inventoryId,
            long sortBy,
            PatternContainerGroup group,
            int inventorySize,
            Int2ObjectMap<ItemStack> slots) {
        postFullUpdate(inventoryId, sortBy, group, inventorySize, slots, 0);
    }

    public void postFullUpdate(long inventoryId,
            long sortBy,
            PatternContainerGroup group,
            int inventorySize,
            Int2ObjectMap<ItemStack> slots, int revision) {
        gto$hasRevisions = revision != 0;
        if (!gto$hasRevisions) {
            gto$batchMoveMode = false;
            gto$clearSelection();
        }
        var record = new PatternContainerRecord(inventoryId, inventorySize, sortBy, group);
        var previous = this.byId.put(inventoryId, record);
        if (previous != null) {
            for (int i = this.gto$selectedContainers.size() - 1; i >= 0; i--) {
                if (this.gto$selectedContainers.getLong(i) == inventoryId) {
                    this.gto$selectedContainers.removeLong(i);
                    this.gto$selectedSlots.removeInt(i);
                }
            }
            for (var output : previous.primaryOutputs)
                gto$removeOutput(output);
        }
        gto$updateSlots(record, slots, revision);

        // invalid caches on refresh
        this.cachedSearches.clear();
        this.refreshList();
    }

    public void postIncrementalUpdate(long inventoryId,
            Int2ObjectMap<ItemStack> slots) {
        postIncrementalUpdate(inventoryId, slots, 0);
    }

    public void postIncrementalUpdate(long inventoryId,
            Int2ObjectMap<ItemStack> slots, int revision) {
        var record = byId.get(inventoryId);
        if (record == null) {
            LOGGER.warn("Ignoring incremental update for unknown inventory id {}", inventoryId);
            return;
        }

        gto$updateSlots(record, slots, revision);
        this.cachedSearches.clear();
        if (this.gto$filterDuplicates || this.gto$filterInvalid || !this.searchField.getValue().isEmpty()) {
            this.refreshPending = true;
        }
    }

    @Override
    public void updateBeforeRender() {
        super.updateBeforeRender();
        if (this.refreshPending) {
            this.refreshList();
        }
        this.showPatternProviders.set(menu.getShownProviders());
        this.gtolib$showMolecularAssembler.set(menu.gtolib$showMolecularAssembler);
        this.gto$duplicateFilterButton.setState(this.gto$filterDuplicates);
        this.gto$invalidFilterButton.setState(this.gto$filterInvalid);
        this.gto$batchMoveButton.setState(this.gto$batchMoveMode);
    }

    /**
     * Rebuilds the list of pattern providers.
     * <p>
     * Respects a search term if present (ignores case) and adding only matching patterns.
     */
    private void refreshList() {
        this.refreshPending = false;
        this.byGroup.clear();

        final String searchFilterLowerCase = this.searchField.getValue().toLowerCase();

        final Set<Object> cachedSearch = this.getCacheForSearchTerm(searchFilterLowerCase);
        final boolean rebuild = cachedSearch.isEmpty();

        for (PatternContainerRecord entry : this.byId.values()) {
            if (this.gto$filterDuplicates && !this.gto$hasDuplicatePattern(entry)) {
                continue;
            }
            if (this.gto$filterInvalid && !this.gto$hasInvalidPattern(entry)) {
                continue;
            }
            // ignore inventory if not doing a full rebuild or cache already marks it as miss.
            if (!rebuild && !cachedSearch.contains(entry)) {
                continue;
            }

            // Shortcut to skip any filter if search term is ""/empty
            boolean found = searchFilterLowerCase.isEmpty();

            // Search if the current inventory holds a pattern containing the search term.
            if (!found) {
                for (ItemStack itemStack : entry.getInventory()) {
                    found = this.itemStackMatchesSearchTerm(itemStack, searchFilterLowerCase);
                    if (found) {
                        break;
                    }
                }
            }

            // if found, filter skipped or machine name matching the search term, add it
            if (found || entry.getSearchName().contains(searchFilterLowerCase)) {
                this.byGroup.put(entry.getGroup(), entry);
                cachedSearch.add(entry);
            } else {
                cachedSearch.remove(entry);
            }
        }

        this.groups.clear();
        this.groups.addAll(this.byGroup.keySet());

        this.groups.sort(GROUP_COMPARATOR);

        this.rows.clear();
        this.rows.ensureCapacity(this.getMaxRows());

        for (var group : this.groups) {
            this.rows.add(new GroupHeaderRow(group));

            var containers = new ArrayList<>(this.byGroup.get(group));
            Collections.sort(containers);
            for (var container : containers) {
                // Wrap the container inventory slots
                var inventory = container.getInventory();
                for (var offset = 0; offset < inventory.size(); offset += COLUMNS) {
                    var slots = Math.min(inventory.size() - offset, COLUMNS);
                    var containerRow = new SlotsRow(container, offset, slots);
                    this.rows.add(containerRow);
                }
            }
        }

        // lines may have changed - recalculate scroll bar.
        this.resetScrollbar();
    }

    /**
     * Should be called whenever this.lines.size() or this.numLines changes.
     */
    private void resetScrollbar() {
        // Needs to take the border into account, so offset for 1 px on the top and bottom.
        scrollbar.setHeight(this.visibleRows * ROW_HEIGHT - 2);
        scrollbar.setRange(0, this.rows.size() - this.visibleRows, 2);
    }

    private boolean itemStackMatchesSearchTerm(ItemStack itemStack, String searchTerm) {
        if (itemStack.isEmpty()) {
            return false;
        }

        var pattern = PatternDetailsHelper.decodePattern(itemStack, minecraft.level, false);
        if (pattern == null) {
            return false;
        }

        for (var output : pattern.getOutputs()) {
            var displayName = output.what().getDisplayName().getString().toLowerCase();
            if (displayName.contains(searchTerm)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Tries to retrieve a cache for a with search term as keyword.
     * <p>
     * If this cache should be empty, it will populate it with an earlier cache if available or at least the cache for
     * the empty string.
     *
     * @param searchTerm the corresponding search
     * @return a Set matching a superset of the search term
     */
    private Set<Object> getCacheForSearchTerm(String searchTerm) {
        if (!this.cachedSearches.containsKey(searchTerm)) {
            this.cachedSearches.put(searchTerm, new HashSet<>());
        }

        final Set<Object> cache = this.cachedSearches.get(searchTerm);

        if (cache.isEmpty() && searchTerm.length() > 1) {
            cache.addAll(this.getCacheForSearchTerm(searchTerm.substring(0, searchTerm.length() - 1)));
        }

        return cache;
    }

    private void reinitialize() {
        this.children().removeAll(this.renderables);
        this.renderables.clear();
        this.init();
    }

    private void toggleTerminalStyle(SettingToggleButton<TerminalStyle> btn, boolean backwards) {
        TerminalStyle next = btn.getNextValue(backwards);
        AEConfig.instance().setTerminalStyle(next);
        btn.set(next);
        this.reinitialize();
    }

    /**
     * The max amount of unique names and each inv row. Not affected by the filtering.
     *
     * @return max amount of unique names and each inv row
     */
    private int getMaxRows() {
        return this.groups.size() + this.byId.size();
    }

    /**
     * A version of blit that lets us pass a source rectangle
     *
     * @see GuiGraphics#blit(ResourceLocation, int, int, int, int, int, int)
     */
    private void blit(GuiGraphics guiGraphics, int offsetX, int offsetY, Rect2i srcRect) {
        var texture = AppEng.makeId("textures/guis/patternaccessterminal.png");
        guiGraphics.blit(texture, offsetX, offsetY, srcRect.getX(), srcRect.getY(), srcRect.getWidth(),
                srcRect.getHeight());
    }

    private void gto$removeOutput(AEKey output) {
        if (output != null && gto$outputCounts.addTo(output, -1) == 1) {
            gto$outputCounts.removeInt(output);
        }
    }

    private void gto$updateSlots(PatternContainerRecord record, Int2ObjectMap<ItemStack> slots, int revision) {
        var level = Minecraft.getInstance().level;
        for (var it = Int2ObjectMaps.fastIterator(slots); it.hasNext();) {
            var entry = it.next();
            int slot = entry.getIntKey();
            if (slot < 0 || slot >= record.revisions.length)
                continue;
            var stack = entry.getValue();
            record.revisions[slot] = revision;
            gto$deselectSlot(record.getServerId(), slot);
            gto$removeOutput(record.primaryOutputs[slot]);
            record.getInventory().setItemDirect(slot, stack);
            var pattern = stack.isEmpty() ? null : PatternDetailsHelper.decodePattern(stack, level, false);
            var output = pattern == null ? null : pattern.getPrimaryOutput().what();
            record.primaryOutputs[slot] = output;
            if (output != null)
                gto$outputCounts.addTo(output, 1);
        }
    }

    private void gto$deselectSlot(long serverId, int slot) {
        for (int i = 0, n = this.gto$selectedSlots.size(); i < n; i++) {
            if (this.gto$selectedContainers.getLong(i) == serverId && this.gto$selectedSlots.getInt(i) == slot) {
                int last = n - 1;
                if (i != last) {
                    this.gto$selectedContainers.set(i, this.gto$selectedContainers.getLong(last));
                    this.gto$selectedSlots.set(i, this.gto$selectedSlots.getInt(last));
                }
                this.gto$selectedContainers.removeLong(last);
                this.gto$selectedSlots.removeInt(last);
                return;
            }
        }
    }

    private boolean gto$hasDuplicatePattern(PatternContainerRecord record) {
        for (var output : record.primaryOutputs) {
            if (output != null && gto$outputCounts.getInt(output) > 1)
                return true;
        }
        return false;
    }

    private boolean gto$hasInvalidPattern(PatternContainerRecord record) {
        var inv = record.getInventory();
        for (int i = 0; i < inv.size(); i++) {
            if (record.primaryOutputs[i] == null && !inv.getStackInSlot(i).isEmpty())
                return true;
        }
        return false;
    }

    private void gto$clearSelection() {
        this.gto$selectedContainers.clear();
        this.gto$selectedSlots.clear();
    }

    private boolean gto$isSelected(long serverId, int slot) {
        for (int i = 0, n = this.gto$selectedSlots.size(); i < n; i++) {
            if (this.gto$selectedContainers.getLong(i) == serverId && this.gto$selectedSlots.getInt(i) == slot) {
                return true;
            }
        }
        return false;
    }

    private void gto$toggleSelect(long serverId, int slot) {
        for (int i = 0, n = this.gto$selectedSlots.size(); i < n; i++) {
            if (this.gto$selectedContainers.getLong(i) == serverId && this.gto$selectedSlots.getInt(i) == slot) {
                int last = n - 1;
                if (i != last) {
                    this.gto$selectedContainers.set(i, this.gto$selectedContainers.getLong(last));
                    this.gto$selectedSlots.set(i, this.gto$selectedSlots.getInt(last));
                }
                this.gto$selectedContainers.removeLong(last);
                this.gto$selectedSlots.removeInt(last);
                return;
            }
        }
        if (this.gto$selectedSlots.size() >= PatternAccessTermMenu.MAX_BATCH_MOVE_COUNT) {
            this.gto$showSelectionLimit();
            return;
        }
        this.gto$selectedContainers.add(serverId);
        this.gto$selectedSlots.add(slot);
    }

    private void gto$showSelectionLimit() {
        menu.getPlayer().displayClientMessage(
                ExtendedLangs.PatternBatchMoveLimit.text(PatternAccessTermMenu.MAX_BATCH_MOVE_COUNT), false);
    }

    private void gto$selectProviderPatterns(PatternContainerRecord record) {
        long serverId = record.getServerId();
        int remaining = PatternAccessTermMenu.MAX_BATCH_MOVE_COUNT;
        for (int i = 0; i < gto$selectedContainers.size(); i++) {
            if (gto$selectedContainers.getLong(i) != serverId)
                remaining--;
        }
        for (var output : record.primaryOutputs) {
            if (output != null && --remaining < 0) {
                this.gto$showSelectionLimit();
                return;
            }
        }
        for (int i = 0; i < record.primaryOutputs.length; i++) {
            if (record.primaryOutputs[i] != null && !this.gto$isSelected(serverId, i)) {
                this.gto$selectedContainers.add(serverId);
                this.gto$selectedSlots.add(i);
            }
        }
    }

    sealed interface Row {
    }

    /**
     * A row containing a header for a group.
     */
    record GroupHeaderRow(PatternContainerGroup group) implements Row {
    }

    /**
     * A row containing slots for a subset of a pattern container inventory.
     */
    record SlotsRow(PatternContainerRecord container, int offset, int slots) implements Row {
    }
}

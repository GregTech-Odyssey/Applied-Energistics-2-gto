package com.ultramega.ae2insertexportcard.screen;

import java.util.ArrayList;
import java.util.List;

import com.ultramega.ae2insertexportcard.AE2InsertExportCard;
import com.ultramega.ae2insertexportcard.container.CardPlayerSlot;
import com.ultramega.ae2insertexportcard.container.UpgradeContainerMenu;
import com.ultramega.ae2insertexportcard.network.UpgradeUpdateMessage;
import com.ultramega.ae2insertexportcard.util.UpgradeType;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.upgrades.Upgrades;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.implementations.AESubScreen;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.ServerSettingToggleButton;
import appeng.client.gui.widgets.SettingToggleButton;
import appeng.client.gui.widgets.UpgradesPanel;
import appeng.core.definitions.AEItems;
import appeng.core.localization.GuiText;
import appeng.menu.SlotSemantics;
import appeng.menu.slot.FakeSlot;

public class UpgradeScreen extends AEBaseScreen<UpgradeContainerMenu> {
    private static final ResourceLocation CHECKMARK = new ResourceLocation(AE2InsertExportCard.MOD_ID,
            "textures/gui/checkmark.png");
    private static final ResourceLocation XMARK = new ResourceLocation(AE2InsertExportCard.MOD_ID,
            "textures/gui/xmark.png");
    private static final ResourceLocation MASS_SELECT = new ResourceLocation(AE2InsertExportCard.MOD_ID,
            "textures/gui/mass_select.png");

    private final UpgradeType type;
    private final int indexColor;
    private final int overlayColor;

    private final SettingToggleButton<FuzzyMode> fuzzyMode;

    private final int[] selectedInventorySlots;

    public UpgradeScreen(UpgradeType type, UpgradeContainerMenu containerMenu, Inventory playerInventory,
            Component title, ScreenStyle style) {
        super(containerMenu, playerInventory, title, style);
        this.type = type;
        this.indexColor = style.getColor(PaletteColor.DEFAULT_TEXT_COLOR).toARGB();
        this.overlayColor = style.getColor(PaletteColor.SELECTION_COLOR).toARGB();
        this.selectedInventorySlots = containerMenu.getSelectedInventorySlots();
        this.widgets.add("upgrades",
                new UpgradesPanel(menu.getSlots(SlotSemantics.UPGRADE), this::getCompatibleUpgrades));

        AESubScreen.addBackButton(menu, "back", widgets);

        this.fuzzyMode = new ServerSettingToggleButton<>(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
        addToLeftToolbar(this.fuzzyMode);
    }

    @Override
    protected void updateBeforeRender() {
        super.updateBeforeRender();

        this.fuzzyMode.set(menu.getFuzzyMode());
        this.fuzzyMode.setVisibility(menu.hasUpgrade(AEItems.FUZZY_CARD));
    }

    @Override
    public void drawBG(GuiGraphics graphics, int offsetX, int offsetY, int mouseX, int mouseY, float partialTicks) {
        super.drawBG(graphics, offsetX, offsetY, mouseX, mouseY, partialTicks);

        for (int i = 0; i < this.menu.slots.size(); i++) {
            Slot slot = this.menu.slots.get(i);

            int index = i - 18 - (type == UpgradeType.EXPORT ? 3 : 2);

            if (slot instanceof FakeSlot) {
                if (type != UpgradeType.INSERT) {
                    renderSlotHighlight(graphics, slot, true, i - 3 + 1);
                }
            } else if (i >= 18 && selectedInventorySlots.length > index) {
                if (selectedInventorySlots[index] >= 1) {
                    renderSlotHighlight(graphics, slot, true, selectedInventorySlots[index]);
                } else if (selectedInventorySlots[index] == 0) {
                    renderSlotHighlight(graphics, slot, false, -1);
                }
            }
        }

        renderMassSelect(graphics, leftPos + 8 + (16 * 10), topPos + 76);
    }

    @Override
    public boolean mouseClicked(double xCoord, double yCoord, int btn) {
        ItemStack itemstack = this.draggingItem.isEmpty() ? this.menu.getCarried() : this.draggingItem;
        if (itemstack.isEmpty() && !hasShiftDown()) {
            Slot slot = findSlot(xCoord, yCoord);
            if (slot instanceof CardPlayerSlot) {
                int slotId = slot.getSlotIndex();
                if (slotId >= 0 && slotId < selectedInventorySlots.length) {
                    if (btn == 0) {
                        increaseSelectedInventorySlot(type, slotId);
                        sendUpdate();
                        return true;
                    } else if (btn == 1) {
                        selectedInventorySlots[slotId] = 0;
                        sendUpdate();
                        return true;
                    }
                }
            }
        }

        return super.mouseClicked(xCoord, yCoord, btn);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        // Check mass select buttons
        boolean clickedStorage = isHovering(9 + (16 * 10), 77, 4, 5, mouseX, mouseY);
        boolean clickedHotbar = isHovering(9 + (16 * 10), 77 + (16 * 3) + 10, 4, 5, mouseX, mouseY);

        if (clickedStorage || clickedHotbar) {
            int start = clickedHotbar ? 0 : 9;
            int end = clickedHotbar ? 9 : 36;

            for (int i = start; i < end; i++) {
                if (button == 0) {
                    increaseSelectedInventorySlot(type, i);
                } else if (button == 1) {
                    selectedInventorySlots[i] = 0;
                }
            }
            sendUpdate();
        }

        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void increaseSelectedInventorySlot(UpgradeType type, int index) {
        if (type == UpgradeType.EXPORT) {
            if (selectedInventorySlots[index] >= 18) {
                selectedInventorySlots[index] = 0;
            } else {
                selectedInventorySlots[index] += 1;
            }
        } else {
            selectedInventorySlots[index] = selectedInventorySlots[index] == 0 ? 1 : 0;
        }
    }

    private void renderSlotHighlight(GuiGraphics graphics, Slot slot, boolean checked, int filterIndex) {
        int x = slot.x + leftPos;
        int y = slot.y + topPos;
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 300.0F);

        if (checked) {
            if (type == UpgradeType.INSERT) {
                graphics.blit(CHECKMARK, x, y, 0, 0, 16, 16, 16, 16);
            } else {
                var label = String.valueOf(filterIndex);
                boolean occupied = slot.hasItem();
                graphics.drawString(font, label, x + 16 - font.width(label), y,
                        occupied ? overlayColor : indexColor, occupied);
            }
        } else {
            graphics.blit(XMARK, x, y, 0, 0, 16, 16, 16, 16);
        }

        graphics.pose().popPose();
    }

    public static void renderMassSelect(GuiGraphics graphics, int x, int y) {
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 300.0F);

        graphics.blit(MASS_SELECT, x, y, 0, 0, 16, 16, 16, 16);
        graphics.blit(MASS_SELECT, x, y + (16 * 3) + 10, 0, 0, 16, 16, 16, 16);

        graphics.pose().popPose();
    }

    public void sendUpdate() {
        AE2InsertExportCard.NETWORK_HANDLER
                .sendToServer(new UpgradeUpdateMessage(type.getId(), selectedInventorySlots));
    }

    private List<Component> getCompatibleUpgrades() {
        var list = new ArrayList<Component>();
        list.add(GuiText.CompatibleUpgrades.text());
        list.addAll(Upgrades.getTooltipLinesForMachine(menu.getUpgrades().getUpgradableItem()));
        return list;
    }
}

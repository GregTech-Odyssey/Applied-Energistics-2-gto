package com.ultramega.ae2insertexportcard.item;

import com.ultramega.ae2insertexportcard.registry.ModItems;
import com.ultramega.ae2insertexportcard.util.UpgradeType;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.UpgradeInventories;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.helpers.WirelessTerminalMenuHost;
import appeng.util.ConfigInventory;
import appeng.util.ConfigManager;

public class UpgradeHost implements IConfigurableObject {
    public static final String NBT_SELECTED_INVENTORY_SLOTS = "SelectedInventorySlots";

    public final ConfigInventory filterConfig = ConfigInventory.configTypes(18, this::updateFilter);
    private final ConfigManager configManager;
    private final IUpgradeInventory upgrades;

    private final WirelessTerminalMenuHost host;
    private final int upgradeSlot;
    private final ItemStack upgradeStack;

    public UpgradeHost(UpgradeType type, int id, Inventory inventory, WirelessTerminalMenuHost host) {
        this.host = host;
        Item targetItem = type == UpgradeType.INSERT ? ModItems.INSERT_CARD.get() : ModItems.EXPORT_CARD.get();
        int foundSlot = -1;
        ItemStack foundStack = ItemStack.EMPTY;
        IUpgradeInventory hostUpgrades = host.getUpgrades();
        for (int i = 0; i < hostUpgrades.size(); i++) {
            ItemStack candidate = hostUpgrades.getStackInSlot(i);
            if (candidate.getItem() == targetItem) {
                foundSlot = i;
                foundStack = candidate;
                break;
            }
        }
        this.upgradeSlot = foundSlot;
        this.upgradeStack = foundStack;

        if (!upgradeStack.isEmpty()) {
            this.configManager = new ConfigManager((manager, settingName) -> {
                manager.writeToNBT(upgradeStack.getOrCreateTag());
                persistUpgrade();
            });
            this.upgrades = UpgradeInventories.forItem(upgradeStack, type == UpgradeType.EXPORT ? 3 : 2,
                    (stack, inv) -> persistUpgrade());

            CompoundTag tag = upgradeStack.getTag();
            FuzzyMode fzMode = parseFuzzyMode(tag != null ? tag.getString("fuzzy_mode") : "");
            this.configManager.registerSetting(Settings.FUZZY_MODE, fzMode);
            if (tag != null) {
                filterConfig.readFromChildTag(tag, "filterConfig");
            }
        } else {
            this.configManager = new ConfigManager((manager, settingName) -> {
            });
            this.configManager.registerSetting(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
            this.upgrades = UpgradeInventories.empty();
        }
    }

    private void persistUpgrade() {
        if (upgradeSlot >= 0 && !upgradeStack.isEmpty()) {
            host.getUpgrades().setItemDirect(upgradeSlot, upgradeStack);
        }
    }

    private void updateFilter() {
        if (upgradeSlot < 0 || upgradeStack.isEmpty()) {
            return;
        }
        filterConfig.writeToChildTag(upgradeStack.getOrCreateTag(), "filterConfig");
        persistUpgrade();
    }

    public void setSelectedInventorySlots(int[] selectedInventorySlots) {
        if (upgradeSlot < 0 || upgradeStack.isEmpty()) {
            return;
        }
        upgradeStack.getOrCreateTag().putIntArray(NBT_SELECTED_INVENTORY_SLOTS, selectedInventorySlots);
        persistUpgrade();
    }

    public int[] getSelectedInventorySlots() {
        CompoundTag tag = upgradeStack.getTag();
        if (tag != null && tag.contains(NBT_SELECTED_INVENTORY_SLOTS)) {
            int[] stored = tag.getIntArray(NBT_SELECTED_INVENTORY_SLOTS);
            if (stored.length == Inventory.INVENTORY_SIZE) {
                return stored.clone();
            }
        }
        return new int[Inventory.INVENTORY_SIZE];
    }

    private static FuzzyMode parseFuzzyMode(String name) {
        if (name.isEmpty()) {
            return FuzzyMode.IGNORE_ALL;
        }
        for (var mode : FuzzyMode.values()) {
            if (mode.name().equals(name)) {
                return mode;
            }
        }
        return FuzzyMode.IGNORE_ALL;
    }

    public IUpgradeInventory getUpgrades() {
        return upgrades;
    }

    @Override
    public IConfigManager getConfigManager() {
        return configManager;
    }
}

package de.mari_023.ae2wtlib;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.world.level.ItemLike;

import de.mari_023.ae2wtlib.wut.WUTHandler;

import appeng.api.upgrades.Upgrades;
import appeng.core.definitions.AEItems;
import appeng.core.localization.GuiText;

public class UpgradeHelper {
    private static boolean readyForUpgrades = false;
    private static final Map<ItemLike, Integer> upgrades = new HashMap<>();

    static void addUpgrades() {
        addToSingleTerminals(AEItems.ENERGY_CARD, 2);
        addUpgradeToAllTerminals(AE2wtlib.QUANTUM_BRIDGE_CARD, 1);

        Upgrades.add(AE2wtlib.MAGNET_CARD, AEItems.WIRELESS_CRAFTING_TERMINAL, 1);
        Upgrades.add(AE2wtlib.MAGNET_CARD, AE2wtlib.UNIVERSAL_TERMINAL, 1);

        readyForUpgrades = true;
        for (var upgrade : upgrades.entrySet()) {
            addUpgradeToAllTerminals(upgrade.getKey(), upgrade.getValue());
        }
    }

    static void addUniversalEnergyCards() {
        Upgrades.add(AEItems.ENERGY_CARD, AE2wtlib.UNIVERSAL_TERMINAL, WUTHandler.getUpgradeCardCount());
    }

    /**
     * @param upgradeCard  upgrade
     * @param maxSupported how many upgrades of this type a terminal can have, 0 for maximum
     */
    public static void addUpgradeToAllTerminals(ItemLike upgradeCard, int maxSupported) {
        if (readyForUpgrades) {
            Upgrades.add(upgradeCard, AE2wtlib.UNIVERSAL_TERMINAL,
                    maxSupported == 0 ? WUTHandler.getUpgradeCardCount() : maxSupported);
            addToSingleTerminals(upgradeCard, maxSupported == 0 ? 2 : maxSupported);
        } else
            upgrades.put(upgradeCard, maxSupported);
    }

    private static void addToSingleTerminals(ItemLike upgradeCard, int maxSupported) {
        for (var terminal : WUTHandler.wirelessTerminals.entrySet()) {
            var terminalItem = terminal.getValue().item();
            if (!(terminalItem instanceof ItemLike itemLike))
                continue;
            Upgrades.add(upgradeCard, itemLike, maxSupported, GuiText.WirelessTerminals.getTranslationKey());
        }
    }
}

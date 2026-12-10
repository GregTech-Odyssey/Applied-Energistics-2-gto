package de.mari_023.ae2wtlib.wct.magnet_card;

import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.AE2wtlib;
import de.mari_023.ae2wtlib.AE2wtlibConfig;
import de.mari_023.ae2wtlib.AE2wtlibTags;
import de.mari_023.ae2wtlib.Platform;
import de.mari_023.ae2wtlib.networking.ServerNetworkManager;
import de.mari_023.ae2wtlib.networking.s2c.RestockAmountPacket;
import de.mari_023.ae2wtlib.terminal.ItemWT;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKeyLongMap;
import appeng.api.stacks.KeyCounter;
import appeng.api.upgrades.IUpgradeableItem;
import appeng.api.upgrades.Upgrades;

public class MagnetHandler {
    public static void handle(ServerPlayer player, ItemStack terminal) {
        CraftingTerminalHandler handler = CraftingTerminalHandler.getCraftingTerminalHandler(player);
        if (!handler.tryMarkMagnetTick(getTick(player)))
            return;
        sendRestockAble(player, terminal, handler);
        handleMagnet(player, terminal, handler);
    }

    private static int getTick(ServerPlayer player) {
        if (player.getServer() == null)
            return -1;
        return player.getServer().getTickCount();
    }

    private static void sendRestockAble(ServerPlayer player, ItemStack terminal, CraftingTerminalHandler handler) {
        if (player.isCreative() || !ItemWT.getBoolean(terminal, AE2wtlibTags.RESTOCK) || !handler.inRange()
                || handler.getTargetGrid() == null) {
            clearClientRestock(player, handler);
            return;
        }
        sendRestockAble(player, handler);
    }

    private static void clearClientRestock(ServerPlayer player, CraftingTerminalHandler handler) {
        AEKeyLongMap<AEItemKey> lastSent = handler.getRestockAbleItems();
        if (!lastSent.isEmpty()) {
            lastSent.clear();
            ServerNetworkManager.sendToClient(player, new RestockAmountPacket(lastSent));
        }
    }

    private static void sendRestockAble(ServerPlayer player, CraftingTerminalHandler handler) {
        var grid = handler.getTargetGrid();
        if (grid == null) {
            clearClientRestock(player, handler);
            return;
        }
        KeyCounter storageList = grid.getStorageService().getCachedInventory();
        var inv = player.getInventory();
        int containerSize = inv.getContainerSize();
        AEKeyLongMap<AEItemKey> items = handler.getRestockScratch();
        items.clear();

        for (int i = 0; i < containerSize; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty())
                continue;
            AEItemKey key = AEItemKey.of(stack);
            if (key == null || items.contains(key))
                continue;
            items.set(key, storageList.get(key));
        }

        if (!sameAmounts(items, handler.getRestockAbleItems())) {
            handler.swapRestockBuffers();
            ServerNetworkManager.sendToClient(player, new RestockAmountPacket(handler.getRestockAbleItems()));
        }
    }

    private static boolean sameAmounts(AEKeyLongMap<AEItemKey> a, AEKeyLongMap<AEItemKey> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (var entry : a) {
            AEItemKey key = entry.getKey();
            if (!b.contains(key) || b.getAmount(key) != entry.getLongValue()) {
                return false;
            }
        }
        return true;
    }

    private static void handleMagnet(Player player, ItemStack terminal, CraftingTerminalHandler ctHandler) {
        if (player.isShiftKeyDown())
            return;
        if (!getMagnetMode(terminal).magnet())
            return;
        if (!getMagnetMode(ctHandler.getCraftingTerminal()).magnet())
            return;
        MagnetHost magnetHost = ctHandler.getMagnetHost();
        if (magnetHost == null)
            return;

        List<ItemEntity> entityItems = player.level().getEntitiesOfClass(ItemEntity.class,
                player.getBoundingBox().inflate(AE2wtlibConfig.INSTANCE.magnetCardRange()),
                EntitySelector.ENTITY_STILL_ALIVE);

        for (ItemEntity entityItemNearby : entityItems) {
            var item = AEItemKey.of(entityItemNearby.getItem());
            if (item == null)
                continue;
            if (magnetHost.getPickupFilter().matchesFilter(item,
                    magnetHost.getPickupMode())
                    && !Platform.preventRemoteMovement(entityItemNearby))
                entityItemNearby.playerTouch(player);
        }
    }

    public static void saveMagnetMode(ItemStack terminal, MagnetMode magnetSettings) {
        if (magnetSettings == MagnetMode.INVALID || magnetSettings == MagnetMode.NO_CARD)
            return;
        if (!(terminal.getItem() instanceof IUpgradeableItem upgradeableItem))
            return;
        if (!upgradeableItem.getUpgrades(terminal).isInstalled(AE2wtlib.MAGNET_CARD))
            return;
        terminal.getOrCreateTag().putByte(AE2wtlibTags.MAGNET_SETTINGS, magnetSettings.getId());
    }

    public static MagnetMode getMagnetMode(ItemStack terminal) {
        if (terminal.getItem() instanceof IUpgradeableItem upgradeableItem
                && Upgrades.getMaxInstallable(AE2wtlib.MAGNET_CARD, upgradeableItem) != 0) {
            if (upgradeableItem.getUpgrades(terminal).isInstalled(AE2wtlib.MAGNET_CARD)) {
                CompoundTag tag = terminal.getTag();
                return MagnetMode.fromByte(tag != null ? tag.getByte(AE2wtlibTags.MAGNET_SETTINGS) : 0);
            }
            return MagnetMode.NO_CARD;
        }
        return MagnetMode.INVALID;
    }
}

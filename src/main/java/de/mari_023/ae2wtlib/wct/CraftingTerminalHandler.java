package de.mari_023.ae2wtlib.wct;

import org.jetbrains.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.Platform;
import de.mari_023.ae2wtlib.terminal.WTMenuHost;
import de.mari_023.ae2wtlib.wct.magnet_card.MagnetHost;
import de.mari_023.ae2wtlib.wut.WUTHandler;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKeyLongMap;
import appeng.menu.locator.MenuLocator;

import com.gto.ae.hooks.WirelessSignalHooks;

public class CraftingTerminalHandler {

    // 双端彻底隔离，避免单人模式下客户端渲染线程与服务端线程共享同一实例；生命周期由玩家登出/替换/停服事件显式清理。
    private static final Reference2ObjectOpenHashMap<ServerPlayer, CraftingTerminalHandler> serverPlayers = new Reference2ObjectOpenHashMap<>();
    private static final Reference2ObjectOpenHashMap<Player, CraftingTerminalHandler> clientPlayers = new Reference2ObjectOpenHashMap<>();
    private final Player player;
    private ItemStack craftingTerminal = ItemStack.EMPTY;
    private WTMenuHost menuHost;
    private MenuLocator locator;
    private AEKeyLongMap<AEItemKey> restockAbleItems = new AEKeyLongMap<>();
    private AEKeyLongMap<AEItemKey> restockScratch = new AEKeyLongMap<>();
    private int lastMagnetTick = Integer.MIN_VALUE;
    private MagnetHost magnetHost;

    private CraftingTerminalHandler(Player player) {
        this.player = player;
    }

    public static CraftingTerminalHandler getCraftingTerminalHandler(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            CraftingTerminalHandler existing = serverPlayers.get(serverPlayer);
            if (existing != null && existing.player == serverPlayer) {
                return existing;
            }
            CraftingTerminalHandler handler = new CraftingTerminalHandler(serverPlayer);
            serverPlayers.put(serverPlayer, handler);
            return handler;
        }
        CraftingTerminalHandler existing = clientPlayers.get(player);
        if (existing != null && existing.player == player) {
            return existing;
        }
        CraftingTerminalHandler handler = new CraftingTerminalHandler(player);
        clientPlayers.put(player, handler);
        return handler;
    }

    public static void removePlayer(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayers.remove(serverPlayer);
        } else {
            clientPlayers.remove(player);
        }
    }

    public static void clearServerPlayers() {
        serverPlayers.clear();
    }

    public static void clearClientPlayers() {
        clientPlayers.clear();
    }

    public void invalidateCache() {
        craftingTerminal = ItemStack.EMPTY;
        menuHost = null;
        locator = null;
        restockAbleItems.clear();
        magnetHost = null;
    }

    public ItemStack getCraftingTerminal() {
        Inventory inv = player.getInventory();
        if ((!craftingTerminal.isEmpty()) && (inv.contains(craftingTerminal)
                || (Platform.trinketsPresent()
                        && Platform.isStillPresentTrinkets(player, craftingTerminal))))
            return craftingTerminal;

        if (getMenuHost() == null)
            craftingTerminal = ItemStack.EMPTY;
        else
            craftingTerminal = menuHost.getItemStack();

        return craftingTerminal;
    }

    @Nullable
    private WTMenuHost getMenuHost() {
        if (menuHost != null && menuHost.stillValid() && menuHost.rangeCheck()) {
            return menuHost;
        }

        locator = WUTHandler.findTerminal(player, "crafting");

        if (locator == null)
            menuHost = null;
        else
            menuHost = locator.locate(player, WTMenuHost.class);

        if (menuHost == null) {
            invalidateCache();
        }

        return menuHost;
    }

    @Nullable
    public MenuLocator getLocator() {
        if (getMenuHost() == null)
            return null;
        return locator;
    }

    @Nullable
    public WTMenuHost getCachedMenuHost() {
        return menuHost;
    }

    @Nullable
    public IGrid getTargetGrid() {
        if (menuHost == null)
            return null;
        final IGridNode n = menuHost.getActionableNode();

        if (n == null)
            return null;
        var grid = n.getGrid();
        if (!player.isCreative() && WirelessSignalHooks.get().isGridBlocked(player.level(), grid))
            return null;
        return grid;
    }

    public boolean inRange() {
        if (getMenuHost() == null)
            return false;
        if (!getMenuHost().rangeCheck())
            return false;
        if (!player.isCreative() && menuHost != null) {
            var node = menuHost.getActionableNode();
            if (node == null || WirelessSignalHooks.get().isBlocked(player.level(), node))
                return false;
        }
        return true;
    }

    public long getAccessibleAmount(ItemStack stack) {
        AEItemKey key = AEItemKey.of(stack);
        return stack.getCount() + (key == null ? 0L : Math.max(0L, restockAbleItems.getAmount(key)));
    }

    public boolean isRestockable(ItemStack stack) {
        if (restockAbleItems.isEmpty()) {
            return false;
        }
        AEItemKey key = AEItemKey.of(stack);
        return key != null && restockAbleItems.contains(key);
    }

    public AEKeyLongMap<AEItemKey> getRestockAbleItems() {
        return restockAbleItems;
    }

    public AEKeyLongMap<AEItemKey> getRestockScratch() {
        return restockScratch;
    }

    public void swapRestockBuffers() {
        AEKeyLongMap<AEItemKey> prev = restockAbleItems;
        restockAbleItems = restockScratch;
        restockScratch = prev;
    }

    public boolean tryMarkMagnetTick(int tick) {
        if (lastMagnetTick == tick) {
            return false;
        }
        lastMagnetTick = tick;
        return true;
    }

    public void setRestockAbleItems(AEKeyLongMap<AEItemKey> items) {
        restockAbleItems = items;
    }

    public void invalidateMagnetHost() {
        magnetHost = null;
    }

    @Nullable
    public MagnetHost getMagnetHost() {
        if (magnetHost == null) {
            if (getCraftingTerminal().isEmpty())
                return null;
            magnetHost = new MagnetHost(this);
        }
        return magnetHost;
    }
}

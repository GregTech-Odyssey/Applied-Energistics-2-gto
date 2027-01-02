package com.almostreliable.merequester.terminal;

import java.util.Comparator;
import java.util.IdentityHashMap;

import javax.annotation.Nullable;

import com.almostreliable.merequester.MERequester;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.RequesterBlockEntity;
import com.almostreliable.merequester.requester.abstraction.AbstractRequesterMenu;
import com.almostreliable.merequester.requester.abstraction.RequestTracker;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.menu.implementations.PatternAccessTermMenu;

/**
 * yoinked from {@link PatternAccessTermMenu}
 */
public class RequesterTerminalMenu extends AbstractRequesterMenu {

    public static final MenuType<RequesterTerminalMenu> TYPE = MenuTypeBuilder
            .create(RequesterTerminalMenu::new, RequesterTerminalPart.class)
            .build(MERequester.TERMINAL_ID);

    private final Long2ObjectOpenHashMap<RequestTracker> byId = new Long2ObjectOpenHashMap<>();
    private final IdentityHashMap<RequesterBlockEntity, RequestTracker> byRequester = new IdentityHashMap<>();

    protected RequesterTerminalMenu(MenuType<?> menuType, int id, Inventory playerInventory, Object host) {
        super(menuType, id, playerInventory, host);
    }

    @Override
    public void broadcastChanges() {
        if (isClientSide())
            return;
        super.broadcastChanges();

        IGrid grid = getGrid();
        if (grid == null) {
            if (!byRequester.isEmpty()) {
                byId.clear();
                byRequester.clear();
                Platform.sendClearData(getPlayer());
            }
            return;
        }

        if (membershipChanged(grid)) {
            sendFullUpdate(grid);
        } else {
            sendPartialUpdate();
        }
    }

    @Override
    protected ItemStack transferStackToMenu(ItemStack stack) {
        var grid = getGrid();
        if (grid == null)
            return stack;
        // sort the requesters like in the terminal to refer to the same slots
        var requesters = byRequester.keySet()
                .stream().sorted(Comparator.comparingLong(RequesterBlockEntity::getSortValue)).toList();

        // find the first available slot and put the stack there
        for (var requester : requesters) {
            if (!belongsToGrid(requester, grid))
                continue;
            var targetSlot = requester.getRequests().firstAvailableIndex();
            if (targetSlot == -1)
                continue;
            requester.getRequests().insertItem(targetSlot, stack, false);
            return stack;
        }
        return stack;
    }

    @Override
    protected void sendFullUpdate(@Nullable IGrid grid) {
        assert grid != null;
        byId.clear();
        byRequester.clear();

        // clear the current data on the client
        Platform.sendClearData(getPlayer());

        for (var node : grid.getMachineNodes(RequesterBlockEntity.class)) {
            if (!node.isActive())
                continue;
            var requester = (RequesterBlockEntity) node.getOwner();
            byRequester.put(requester, createTracker(requester));
        }

        for (var requestTracker : byRequester.values()) {
            byId.put(requestTracker.getId(), requestTracker);
            syncRequestTrackerFull(requestTracker);
        }
    }

    @Override
    protected void sendPartialUpdate() {
        for (var requestTracker : byRequester.values()) {
            syncRequestTrackerPartial(requestTracker);
        }
    }

    @Nullable
    @Override
    protected RequestTracker getRequestTracker(long id) {
        var tracker = byId.get(id);
        return tracker != null && belongsToGrid(tracker.getRequester(), getGrid()) ? tracker : null;
    }

    private static boolean belongsToGrid(RequesterBlockEntity requester, @Nullable IGrid grid) {
        // 两次菜单同步之间请求器可能卸载或切换网络。
        var node = requester.getMainNode();
        return node.isActive() && node.getGrid() == grid;
    }

    private boolean membershipChanged(IGrid grid) {
        int total = 0;
        // A requester has exactly one main node. Avoid rebuilding a deduplicated set on every broadcast.
        for (var node : grid.getMachineNodes(RequesterBlockEntity.class)) {
            if (!node.isActive())
                continue;
            RequestTracker requestTracker = byRequester.get(node.getOwner());
            if (requestTracker == null || requestTracker.nameChanged()) {
                return true;
            }
            total++;
        }
        return total != byRequester.size();
    }

    @Nullable
    private IGrid getGrid() {
        IActionHost host = getActionHost();
        if (host != null) {
            IGridNode agn = host.getActionableNode();
            if (agn != null && agn.isActive()) {
                return agn.getGrid();
            }
        }
        return null;
    }

}

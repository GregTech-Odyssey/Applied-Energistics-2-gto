package com.almostreliable.merequester.requester.abstraction;

import javax.annotation.Nullable;

import com.almostreliable.merequester.network.RequesterSyncPacket;
import com.almostreliable.merequester.platform.Platform;
import com.almostreliable.merequester.requester.RequesterBlockEntity;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import appeng.api.behaviors.ContainerItemStrategies;
import appeng.api.networking.IGrid;
import appeng.api.stacks.GenericStack;
import appeng.helpers.InventoryAction;
import appeng.menu.AEBaseMenu;

public abstract class AbstractRequesterMenu extends AEBaseMenu {

    // used to give requesters unique IDs
    private long idSerial = Long.MIN_VALUE;

    protected AbstractRequesterMenu(MenuType<?> menuType, int id, Inventory playerInventory, Object host) {
        super(menuType, id, playerInventory, host);
        createPlayerInventorySlots(playerInventory);
    }

    @Nullable
    private RequestTracker lookup(long id, int slot) {
        var tracker = getRequestTracker(id);
        if (tracker == null || slot < 0 || slot >= tracker.getServer().size())
            return null;
        return tracker;
    }

    @SuppressWarnings("UnstableApiUsage")
    @Override
    public void doAction(ServerPlayer player, InventoryAction action, int slot, long id) {
        var requestTracker = lookup(id, slot);
        if (requestTracker == null)
            return;
        var requestSlot = requestTracker.getServer().getSlotInv(slot);
        var requestStack = requestSlot.getStackInSlot(0);
        var carriedStack = getCarried();

        // the screen only has fake slots, so don't transfer anything to the player's inventory
        switch (action) {
            case PICKUP_OR_SET_DOWN ->
                requestSlot.setItemDirect(0, carriedStack.isEmpty() ? ItemStack.EMPTY : carriedStack.copy());
            case SPLIT_OR_PLACE_SINGLE -> {
                if (carriedStack.isEmpty()) {
                    requestSlot.setItemDirect(0, ItemStack.EMPTY);
                } else {
                    var copy = carriedStack.copy();
                    copy.setCount(1);
                    requestSlot.setItemDirect(0, copy);
                }
            }
            case SHIFT_CLICK -> requestSlot.setItemDirect(0, ItemStack.EMPTY);
            case EMPTY_ITEM -> {
                var emptyingAction = ContainerItemStrategies.getEmptyingAction(carriedStack);
                if (emptyingAction != null) {
                    requestSlot.insertItem(
                            0,
                            GenericStack.wrapInItemStack(emptyingAction.what(), emptyingAction.maxAmount()),
                            false);
                }
            }
            case CREATIVE_DUPLICATE -> {
                if (player.getAbilities().instabuild && carriedStack.isEmpty()) {
                    if (requestStack.isEmpty()) {
                        setCarried(ItemStack.EMPTY);
                    } else {
                        var stack = requestStack.copy();
                        stack.setCount(stack.getMaxStackSize());
                        setCarried(stack);
                    }
                }
            }
            default -> {
            }
        }
    }

    public void applyDragAndDrop(int requestIndex, long requesterId, ItemStack item) {
        var tracker = lookup(requesterId, requestIndex);
        if (tracker != null)
            tracker.getServer().setItemDirect(requestIndex, item);
    }

    public void updateRequesterState(long requesterId, int requestIndex, boolean state) {
        var requestTracker = lookup(requesterId, requestIndex);
        if (requestTracker == null)
            return;
        var request = requestTracker.getServer().get(requestIndex);
        request.updateState(state);
    }

    public void updateRequesterNumbers(long requesterId, int requestIndex, long amount, long batch) {
        var requestTracker = lookup(requesterId, requestIndex);
        if (requestTracker == null)
            return;
        var request = requestTracker.getServer().get(requestIndex);
        request.updateAmount(amount);
        request.updateBatch(batch);
    }

    protected abstract void sendFullUpdate(@Nullable IGrid grid);

    protected abstract void sendPartialUpdate();

    protected void syncRequestTrackerFull(RequestTracker requestTracker) {
        var server = requestTracker.getServer();
        sendRequests(requestTracker, -1L >>> (Long.SIZE - server.size()));
    }

    protected void syncRequestTrackerPartial(RequestTracker tracker) {
        var server = tracker.getServer();
        if (server.revision() == tracker.syncedRevision)
            return;
        long changed = 0;
        for (var i = 0; i < server.size(); i++) {
            var request = server.get(i);
            if (request.changedAfter(tracker.syncedRevision)) {
                changed |= 1L << i;
            }
        }
        sendRequests(tracker, changed);
    }

    private void sendRequests(RequestTracker tracker, long changed) {
        Platform.sendInventoryData(getPlayer(), RequesterSyncPacket.inventory(tracker.getId(), tracker.getName(),
                tracker.getSortBy(), tracker.getServer(), changed));
        tracker.syncedRevision = tracker.getServer().revision();
    }

    protected RequestTracker createTracker(RequesterBlockEntity requester) {
        RequestTracker requestTracker = new RequestTracker(requester, idSerial);
        idSerial++;
        return requestTracker;
    }

    @Nullable
    protected abstract RequestTracker getRequestTracker(long id);
}

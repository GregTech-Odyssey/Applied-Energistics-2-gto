package com.almostreliable.merequester.client;

import java.util.Collections;
import java.util.List;

import javax.annotation.Nullable;

import com.almostreliable.merequester.Utils;
import com.almostreliable.merequester.client.abstraction.RequestDisplay;
import com.almostreliable.merequester.client.abstraction.RequesterReference;
import com.almostreliable.merequester.platform.Platform;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import appeng.menu.slot.FakeSlot;

public class RequestSlot extends FakeSlot {

    private final RequestDisplay host;
    private final RequesterReference requesterReference;
    private final int slot;

    private boolean isLocked;

    public RequestSlot(RequestDisplay host, RequesterReference requesterReference, int slot, int x, int y) {
        super(requesterReference.getRequests(), slot);
        this.host = host;
        this.requesterReference = requesterReference;
        this.slot = slot;
        this.x = x;
        this.y = y;
    }

    @Override
    public void increase(ItemStack is) {
    }

    @Override
    public void decrease(ItemStack is) {
    }

    @Override
    public boolean hasItem() {
        // hide item tooltip when locked
        return !isLocked && super.hasItem();
    }

    @Nullable
    @Override
    public List<Component> getCustomTooltip(ItemStack carried) {
        if (isLocked) {
            return Collections.singletonList(Utils.translate("tooltip", "locked").withStyle(ChatFormatting.RED));
        }
        // custom tooltip for fluid containers
        var emptyingTooltip = host.getEmptyingTooltip(this, carried);
        if (emptyingTooltip == null)
            return super.getCustomTooltip(carried);
        return emptyingTooltip;
    }

    @Override
    public final int getMaxStackSize() {
        return 0;
    }

    public RequesterReference getRequesterReference() {
        return requesterReference;
    }

    public int getSlot() {
        return slot;
    }

    public boolean isLocked() {
        return isLocked;
    }

    public void setLocked(boolean locked) {
        isLocked = locked;
    }

    @Override
    public boolean canSetFilterTo(ItemStack stack) {
        return isLocked ? false : super.canSetFilterTo(stack);
    }

    @Override
    public void setFilterTo(ItemStack stack) {
        Platform.sendDragAndDrop(requesterReference.getRequesterId(), slot, stack);
    }
}

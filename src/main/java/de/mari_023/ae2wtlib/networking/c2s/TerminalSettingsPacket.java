package de.mari_023.ae2wtlib.networking.c2s;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.AE2wtlibTags;
import de.mari_023.ae2wtlib.networking.AE2wtlibPacket;
import de.mari_023.ae2wtlib.terminal.ItemWT;
import de.mari_023.ae2wtlib.terminal.WTMenuHost;
import de.mari_023.ae2wtlib.wct.magnet_card.MagnetHandler;

import appeng.menu.AEBaseMenu;
import appeng.menu.locator.MenuLocator;

public class TerminalSettingsPacket extends AE2wtlibPacket {

    public static final String NAME = "terminal_settings";

    private static final int FLAG_PICK_BLOCK = 1;
    private static final int FLAG_CRAFT_IF_MISSING = 1 << 1;
    private static final int FLAG_RESTOCK = 1 << 2;
    private static final int FLAG_MAGNET = 1 << 3;
    private static final int FLAG_PICKUP_TO_ME = 1 << 4;

    public TerminalSettingsPacket(FriendlyByteBuf buf) {
        super(buf);
    }

    public TerminalSettingsPacket(boolean pickBlock, boolean craftIfMissing, boolean restock, boolean magnet,
            boolean pickupToME) {
        super(createBuffer());
        int flags = 0;
        if (pickBlock)
            flags |= FLAG_PICK_BLOCK;
        if (craftIfMissing)
            flags |= FLAG_CRAFT_IF_MISSING;
        if (restock)
            flags |= FLAG_RESTOCK;
        if (magnet)
            flags |= FLAG_MAGNET;
        if (pickupToME)
            flags |= FLAG_PICKUP_TO_ME;
        buf.writeByte(flags);
    }

    @Override
    public void processPacketData(Player player) {
        if (!(player instanceof ServerPlayer))
            return;

        final AbstractContainerMenu containerMenu = player.containerMenu;
        if (!(containerMenu instanceof AEBaseMenu aeMenu))
            return;

        final MenuLocator locator = aeMenu.getLocator();
        if (locator == null)
            return;
        WTMenuHost host = locator.locate(player, WTMenuHost.class);
        if (host == null)
            return;

        int flags = buf.readByte() & 0xFF;
        ItemStack stack = host.getItemStack();
        ItemWT.setBoolean(stack, (flags & FLAG_PICK_BLOCK) != 0, AE2wtlibTags.PICK_BLOCK);
        ItemWT.setBoolean(stack, (flags & FLAG_CRAFT_IF_MISSING) != 0, AE2wtlibTags.CRAFT_IF_MISSING);
        ItemWT.setBoolean(stack, (flags & FLAG_RESTOCK) != 0, AE2wtlibTags.RESTOCK);
        var magnetMode = MagnetHandler.getMagnetMode(stack);
        MagnetHandler.saveMagnetMode(stack,
                magnetMode.set((flags & FLAG_MAGNET) != 0, (flags & FLAG_PICKUP_TO_ME) != 0));
    }

    @Override
    public String getPacketName() {
        return NAME;
    }
}

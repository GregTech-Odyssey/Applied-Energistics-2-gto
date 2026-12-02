package com.ultramega.ae2insertexportcard.network;

import java.util.function.Supplier;

import com.ultramega.ae2insertexportcard.container.UpgradeContainerMenu;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.network.NetworkEvent;

public class UpgradeUpdateMessage {
    private final int type;
    private final int[] selectedInventorySlots;

    public UpgradeUpdateMessage(int type, int[] selectedInventorySlots) {
        this.type = type;
        this.selectedInventorySlots = selectedInventorySlots;
    }

    public static UpgradeUpdateMessage decode(FriendlyByteBuf buf) {
        return new UpgradeUpdateMessage(buf.readInt(), buf.readVarIntArray(Inventory.INVENTORY_SIZE));
    }

    public static void encode(UpgradeUpdateMessage message, FriendlyByteBuf buf) {
        buf.writeInt(message.type);
        buf.writeVarIntArray(message.selectedInventorySlots);
    }

    public static void handle(UpgradeUpdateMessage message, Supplier<NetworkEvent.Context> ctx) {
        Player player = ctx.get().getSender();
        if (player != null && message.selectedInventorySlots.length == Inventory.INVENTORY_SIZE) {
            ctx.get().enqueueWork(() -> {
                if (player.containerMenu instanceof UpgradeContainerMenu containerMenu) {
                    containerMenu.updateSelectedInventorySlots(message.selectedInventorySlots);
                }
            });
        }

        ctx.get().setPacketHandled(true);
    }
}

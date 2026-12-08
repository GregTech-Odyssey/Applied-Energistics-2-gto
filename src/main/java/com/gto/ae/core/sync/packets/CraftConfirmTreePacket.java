package com.gto.ae.core.sync.packets;

import io.netty.buffer.Unpooled;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

import appeng.client.gui.me.crafting.CraftConfirmScreen;
import appeng.core.sync.BasePacket;

import com.gto.ae.crafting.tree.CraftConfirmTreeSnapshot;

public class CraftConfirmTreePacket extends BasePacket {

    private final int containerId;
    private final CraftConfirmTreeSnapshot snapshot;

    public CraftConfirmTreePacket(FriendlyByteBuf buffer) {
        this.containerId = buffer.readInt();
        this.snapshot = CraftConfirmTreeSnapshot.read(buffer);
    }

    public CraftConfirmTreePacket(int containerId, CraftConfirmTreeSnapshot snapshot) {
        this.containerId = containerId;
        this.snapshot = snapshot;

        var data = new FriendlyByteBuf(Unpooled.buffer());
        data.writeInt(getPacketID());
        data.writeInt(containerId);
        snapshot.write(data);
        configureWrite(data);
    }

    @Override
    public void clientPacketData(Player player) {
        if (player.containerMenu == null || player.containerMenu.containerId != containerId) {
            return;
        }
        if (Minecraft.getInstance().screen instanceof CraftConfirmScreen screen) {
            screen.postConfirmTree(snapshot);
        }
    }
}

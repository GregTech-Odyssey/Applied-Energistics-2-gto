package com.gto.ae.core.sync.packets;

import io.netty.buffer.Unpooled;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import appeng.api.config.IKeyTypeSelectionHost;
import appeng.api.config.KeyTypeSelection;
import appeng.core.sync.BasePacket;

public final class SetKeyTypeSelectionPacket extends BasePacket {
    private final KeyTypeSelection selection;

    public SetKeyTypeSelectionPacket(FriendlyByteBuf stream) {
        this.selection = new KeyTypeSelection(stream);
    }

    public SetKeyTypeSelectionPacket(KeyTypeSelection selection) {
        this.selection = selection;

        FriendlyByteBuf data = new FriendlyByteBuf(Unpooled.buffer());
        data.writeInt(this.getPacketID());
        selection.writeToPacket(data);
        this.configureWrite(data);
    }

    @Override
    public void serverPacketData(ServerPlayer player) {
        if (player.containerMenu instanceof IKeyTypeSelectionHost host && host.canConfigureKeyTypeSelection()) {
            host.setKeyTypeSelection(selection.withUnresolvedFrom(host.getKeyTypeSelection())
                    .filter(host::supportsKeyTypeForFilter));
        }
    }
}

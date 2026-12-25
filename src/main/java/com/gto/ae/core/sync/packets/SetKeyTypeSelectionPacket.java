package com.gto.ae.core.sync.packets;

import io.netty.buffer.Unpooled;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import appeng.api.config.IKeyTypeSelectionHost;
import appeng.api.config.KeyTypeSelection;
import appeng.core.sync.BasePacket;

public final class SetKeyTypeSelectionPacket extends BasePacket {
    private final KeyTypeSelection selection;
    private final boolean replaceMissing;

    public SetKeyTypeSelectionPacket(FriendlyByteBuf stream) {
        this.selection = new KeyTypeSelection(stream);
        this.replaceMissing = stream.readBoolean();
    }

    public SetKeyTypeSelectionPacket(KeyTypeSelection selection, boolean replaceMissing) {
        this.replaceMissing = replaceMissing;
        this.selection = selection;

        FriendlyByteBuf data = new FriendlyByteBuf(Unpooled.buffer());
        data.writeInt(this.getPacketID());
        selection.writeToPacket(data);
        data.writeBoolean(replaceMissing);
        this.configureWrite(data);
    }

    @Override
    public void serverPacketData(ServerPlayer player) {
        if (player.containerMenu instanceof IKeyTypeSelectionHost host && host.canConfigureKeyTypeSelection()) {
            var next = replaceMissing ? selection : selection.withUnresolvedFrom(host.getKeyTypeSelection());
            host.setKeyTypeSelection(next.filter(host::supportsKeyTypeForFilter));
        }
    }
}

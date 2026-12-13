package com.almostreliable.merequester.network;

import java.util.function.Supplier;

import net.minecraftforge.network.NetworkEvent;

public abstract class ServerToClientPacket<T> implements Packet<T> {

    @Override
    public void handle(T packet, Supplier<? extends NetworkEvent.Context> context) {
        var ctx = context.get();
        ctx.enqueueWork(() -> handlePacket(packet));
        ctx.setPacketHandled(true);
    }

    protected abstract void handlePacket(T packet);
}

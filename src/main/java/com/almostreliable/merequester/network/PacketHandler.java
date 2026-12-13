package com.almostreliable.merequester.network;

import java.util.Optional;

import com.almostreliable.merequester.Utils;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class PacketHandler {

    private static final ResourceLocation ID = Utils.getRL("network");
    private static final String PROTOCOL = "2";
    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder.named(ID)
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();

    private PacketHandler() {
    }

    @SuppressWarnings("ValueOfIncrementOrDecrementUsed")
    public static void init() {
        var packetId = -1;
        // server to client
        register(++packetId, RequesterSyncPacket.class, new RequesterSyncPacket(), NetworkDirection.PLAY_TO_CLIENT);
        // client to server
        register(++packetId, RequestUpdatePacket.class, new RequestUpdatePacket(), NetworkDirection.PLAY_TO_SERVER);
        register(++packetId, DragAndDropPacket.class, new DragAndDropPacket(), NetworkDirection.PLAY_TO_SERVER);
    }

    @SuppressWarnings("SameParameterValue")
    private static <T> void register(int packetId, Class<T> clazz, Packet<T> packet, NetworkDirection direction) {
        CHANNEL.registerMessage(packetId, clazz, packet::encode, packet::decode, packet::handle,
                Optional.of(direction));
    }
}

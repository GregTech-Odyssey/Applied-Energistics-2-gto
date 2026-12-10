package de.mari_023.ae2wtlib.networking;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

public class ClientNetworkManager {
    private static final Object2ObjectOpenHashMap<String, ServerNetworkManager.PacketDeserializer> CLIENT_PACKETS = new Object2ObjectOpenHashMap<>();

    static {
        ServerNetworkManager.setClientHandler(ClientNetworkManager::handleClientPacket);
    }

    public static void registerClientBoundPacket(String name, ServerNetworkManager.PacketDeserializer deserializer) {
        CLIENT_PACKETS.put(name, deserializer);
    }

    public static void sendToServer(AE2wtlibPacket packet) {
        ServerNetworkManager.CHANNEL.sendToServer(
                ServerNetworkManager.Envelope.fromBuffer(packet.getPacketName(), packet.getPacketBuffer()));
    }

    private static void handleClientPacket(String name, FriendlyByteBuf payload) {
        Player player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        var deserializer = CLIENT_PACKETS.get(name);
        if (deserializer != null) {
            deserializer.create(payload).processPacketData(player);
        }
    }
}

package de.mari_023.ae2wtlib.networking;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

import io.netty.buffer.Unpooled;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import de.mari_023.ae2wtlib.AE2wtlib;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

public class ServerNetworkManager {
    private static final String PROTOCOL = "1";
    static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(AE2wtlib.MOD_NAME, "network"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals);

    private static final Object2ObjectOpenHashMap<String, PacketDeserializer> SERVER_PACKETS = new Object2ObjectOpenHashMap<>();
    private static volatile BiConsumer<String, FriendlyByteBuf> clientHandler;

    static {
        CHANNEL.registerMessage(0, Envelope.class, Envelope::encode, Envelope::decode, Envelope::handle);
    }

    public static void registerServerBoundPacket(String name, PacketDeserializer deserializer) {
        SERVER_PACKETS.put(name, deserializer);
    }

    static void setClientHandler(BiConsumer<String, FriendlyByteBuf> handler) {
        clientHandler = handler;
    }

    public static void sendToClient(ServerPlayer player, AE2wtlibPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                Envelope.fromBuffer(packet.getPacketName(), packet.getPacketBuffer()));
    }

    @FunctionalInterface
    public interface PacketDeserializer {
        AE2wtlibPacket create(FriendlyByteBuf buf);
    }

    record Envelope(String name, byte[] payload) {
        static Envelope fromBuffer(String name, FriendlyByteBuf buf) {
            byte[] bytes = new byte[buf.readableBytes()];
            buf.getBytes(buf.readerIndex(), bytes);
            return new Envelope(name, bytes);
        }

        static void encode(Envelope msg, FriendlyByteBuf out) {
            out.writeUtf(msg.name);
            out.writeByteArray(msg.payload);
        }

        static Envelope decode(FriendlyByteBuf in) {
            String name = in.readUtf();
            byte[] bytes = in.readByteArray();
            return new Envelope(name, bytes);
        }

        static void handle(Envelope msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> {
                var buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(msg.payload));
                if (ctx.getDirection().getReceptionSide().isServer()) {
                    var sender = ctx.getSender();
                    if (sender == null) {
                        return;
                    }
                    var deserializer = SERVER_PACKETS.get(msg.name);
                    if (deserializer != null) {
                        deserializer.create(buf).processPacketData(sender);
                    }
                } else {
                    var handler = clientHandler;
                    if (handler != null) {
                        handler.accept(msg.name, buf);
                    }
                }
            });
            ctx.setPacketHandled(true);
        }
    }
}

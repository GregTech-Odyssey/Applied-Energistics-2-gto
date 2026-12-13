package com.almostreliable.merequester.network;

import javax.annotation.Nullable;

import com.almostreliable.merequester.client.abstraction.AbstractRequesterScreen;
import com.almostreliable.merequester.requester.Requests;
import com.almostreliable.merequester.requester.status.RequestStatus;

import net.minecraft.network.FriendlyByteBuf;

import appeng.api.stacks.AEKey;

public class RequesterSyncPacket extends ServerToClientPacket<RequesterSyncPacket> {

    private static final RequestStatus[] STATUSES = RequestStatus.values();
    private final long requesterId;
    private final String name;
    private final long sortBy;
    private final Slot[] slots;

    public record Slot(int index, boolean enabled, @Nullable AEKey key, long amount, long batch, RequestStatus status) {
    }

    private RequesterSyncPacket(long requesterId, String name, long sortBy, Slot[] slots) {
        this.requesterId = requesterId;
        this.name = name;
        this.sortBy = sortBy;
        this.slots = slots;
    }

    RequesterSyncPacket() {
        this(0, "", 0, new Slot[0]);
    }

    public static RequesterSyncPacket clearData() {
        return new RequesterSyncPacket();
    }

    public static RequesterSyncPacket inventory(long id, String name, long sortBy, Requests requests, long changed) {
        // 配置限定 1 到 64 槽。只在构造快照时用位图，网络只发送有变化的槽。
        var slots = new Slot[Long.bitCount(changed)];
        for (int i = 0; i < slots.length; i++) {
            int index = Long.numberOfTrailingZeros(changed);
            changed &= changed - 1;
            var request = requests.get(index);
            slots[i] = new Slot(index, request.getState(), request.getKey(), request.getAmount(),
                    request.getBatch(), request.getClientStatus());
        }
        return new RequesterSyncPacket(id, name, sortBy, slots);
    }

    @Override
    public void encode(RequesterSyncPacket packet, FriendlyByteBuf buffer) {
        buffer.writeByte(packet.slots.length);
        if (packet.slots.length == 0)
            return;
        buffer.writeLong(packet.requesterId);
        buffer.writeUtf(packet.name);
        buffer.writeLong(packet.sortBy);
        for (var slot : packet.slots) {
            buffer.writeByte(slot.index);
            buffer.writeBoolean(slot.enabled);
            AEKey.writeOptionalKey(buffer, slot.key);
            buffer.writeVarLong(slot.amount);
            buffer.writeVarLong(slot.batch);
            buffer.writeByte(slot.status.ordinal());
        }
    }

    @Override
    public RequesterSyncPacket decode(FriendlyByteBuf buffer) {
        int count = buffer.readUnsignedByte();
        if (count == 0)
            return clearData();
        var id = buffer.readLong();
        var name = buffer.readUtf();
        var sortBy = buffer.readLong();
        var slots = new Slot[count];
        for (int i = 0; i < count; i++) {
            slots[i] = new Slot(buffer.readUnsignedByte(), buffer.readBoolean(), AEKey.readOptionalKey(buffer),
                    buffer.readVarLong(), buffer.readVarLong(), STATUSES[buffer.readUnsignedByte()]);
        }
        return new RequesterSyncPacket(id, name, sortBy, slots);
    }

    @Override
    protected void handlePacket(RequesterSyncPacket packet) {
        AbstractRequesterScreen.receive(packet.requesterId, packet.name, packet.sortBy, packet.slots);
    }
}

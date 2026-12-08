package com.gto.ae.core.sync.packets;

import org.jetbrains.annotations.Nullable;

import io.netty.buffer.Unpooled;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

import appeng.client.gui.me.crafting.CraftingCPUScreen;
import appeng.core.sync.BasePacket;

import com.gto.ae.crafting.tree.CraftingTreeDelta;
import com.gto.ae.crafting.tree.CraftingTreeSnapshot;

public class CraftingTreePacket extends BasePacket {

    public static final byte MODE_EMPTY = 0;
    public static final byte MODE_FULL = 1;
    public static final byte MODE_DELTA = 2;

    private final int containerId;
    private final byte mode;
    @Nullable
    private final CraftingTreeSnapshot snapshot;
    @Nullable
    private final CraftingTreeDelta delta;

    public CraftingTreePacket(FriendlyByteBuf buffer) {
        this.containerId = buffer.readInt();
        this.mode = buffer.readByte();
        if (this.mode == MODE_FULL) {
            this.snapshot = CraftingTreeSnapshot.read(buffer);
            this.delta = null;
        } else if (this.mode == MODE_DELTA) {
            this.snapshot = null;
            this.delta = CraftingTreeDelta.read(buffer);
        } else {
            this.snapshot = CraftingTreeSnapshot.EMPTY;
            this.delta = null;
        }
    }

    public static CraftingTreePacket empty(int containerId) {
        return new CraftingTreePacket(containerId, MODE_EMPTY, CraftingTreeSnapshot.EMPTY, null);
    }

    public static CraftingTreePacket full(int containerId, CraftingTreeSnapshot snapshot) {
        return new CraftingTreePacket(containerId, MODE_FULL, snapshot, null);
    }

    public static CraftingTreePacket delta(int containerId, CraftingTreeDelta delta) {
        return new CraftingTreePacket(containerId, MODE_DELTA, null, delta);
    }

    private CraftingTreePacket(int containerId, byte mode, @Nullable CraftingTreeSnapshot snapshot,
            @Nullable CraftingTreeDelta delta) {
        this.containerId = containerId;
        this.mode = mode;
        this.snapshot = snapshot;
        this.delta = delta;

        var data = new FriendlyByteBuf(Unpooled.buffer());
        data.writeInt(getPacketID());
        data.writeInt(containerId);
        data.writeByte(mode);
        if (mode == MODE_FULL && snapshot != null) {
            snapshot.write(data);
        } else if (mode == MODE_DELTA && delta != null) {
            delta.write(data);
        }
        configureWrite(data);
    }

    @Override
    public void clientPacketData(Player player) {
        if (player.containerMenu == null || player.containerMenu.containerId != containerId) {
            return;
        }
        if (Minecraft.getInstance().screen instanceof CraftingCPUScreen<?> cpuScreen) {
            if (mode == MODE_DELTA && delta != null) {
                cpuScreen.postTreeDelta(delta);
            } else {
                cpuScreen.postTreeSnapshot(snapshot != null ? snapshot : CraftingTreeSnapshot.EMPTY);
            }
        }
    }
}

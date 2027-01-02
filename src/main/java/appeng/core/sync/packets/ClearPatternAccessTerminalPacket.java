package appeng.core.sync.packets;

import io.netty.buffer.Unpooled;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import appeng.core.sync.BasePacket;

/**
 * Clears all data from the pattern access terminal before a full reset.
 */
public class ClearPatternAccessTerminalPacket extends BasePacket {

    private final boolean supportsRevisions;

    public ClearPatternAccessTerminalPacket(FriendlyByteBuf stream) {
        supportsRevisions = stream.isReadable() && stream.readBoolean();
    }

    // api
    public ClearPatternAccessTerminalPacket() {
        this(false);
    }

    public ClearPatternAccessTerminalPacket(boolean supportsRevisions) {
        this.supportsRevisions = supportsRevisions;
        FriendlyByteBuf data = new FriendlyByteBuf(Unpooled.buffer(16));
        data.writeInt(this.getPacketID());
        data.writeBoolean(supportsRevisions);
        this.configureWrite(data);
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void clientPacketData(Player player) {
        var patternAccessTerminal = PatternAccessTerminalPacket.currentTerminal();
        if (patternAccessTerminal != null) {
            patternAccessTerminal.clear(supportsRevisions);
        }
    }
}

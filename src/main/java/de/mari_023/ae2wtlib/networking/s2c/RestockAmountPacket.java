package de.mari_023.ae2wtlib.networking.s2c;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

import de.mari_023.ae2wtlib.networking.AE2wtlibPacket;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;
import it.unimi.dsi.fastutil.objects.Reference2LongMap;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKeyLongMap;

public class RestockAmountPacket extends AE2wtlibPacket {

    public static final String NAME = "restock_amounts";

    public RestockAmountPacket(FriendlyByteBuf buf) {
        super(buf);
    }

    public RestockAmountPacket(AEKeyLongMap<AEItemKey> items) {
        super(createBuffer());
        buf.writeVarInt(items.size());
        for (Reference2LongMap.Entry<AEItemKey> entry : items) {
            entry.getKey().writeToPacket(buf);
            buf.writeVarLong(entry.getLongValue());
        }
    }

    @Override
    public void processPacketData(Player player) {
        CraftingTerminalHandler ctHandler = CraftingTerminalHandler.getCraftingTerminalHandler(player);
        int size = buf.readVarInt();
        AEKeyLongMap<AEItemKey> items = new AEKeyLongMap<>(size);
        for (int i = 0; i < size; i++) {
            AEItemKey key = AEItemKey.fromPacket(buf);
            long amount = buf.readVarLong();
            if (key != null) {
                items.set(key, amount);
            }
        }
        ctHandler.setRestockAbleItems(items);
    }

    @Override
    public String getPacketName() {
        return NAME;
    }
}

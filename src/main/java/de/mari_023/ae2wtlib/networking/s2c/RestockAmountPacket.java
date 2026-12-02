package de.mari_023.ae2wtlib.networking.s2c;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;

import de.mari_023.ae2wtlib.networking.AE2wtlibPacket;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;
import it.unimi.dsi.fastutil.objects.Reference2LongMap;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;

public class RestockAmountPacket extends AE2wtlibPacket {

    public static final String NAME = "restock_amounts";

    public RestockAmountPacket(FriendlyByteBuf buf) {
        super(buf);
    }

    public RestockAmountPacket(Reference2LongOpenHashMap<Item> items) {
        super(createBuffer());
        buf.writeVarInt(items.size());
        var it = items.reference2LongEntrySet().fastIterator();
        while (it.hasNext()) {
            Reference2LongMap.Entry<Item> entry = it.next();
            buf.writeVarInt(Item.getId(entry.getKey()));
            buf.writeVarLong(entry.getLongValue());
        }
    }

    @Override
    public void processPacketData(Player player) {
        CraftingTerminalHandler ctHandler = CraftingTerminalHandler.getCraftingTerminalHandler(player);
        int size = buf.readVarInt();
        Reference2LongOpenHashMap<Item> items = new Reference2LongOpenHashMap<>(size);
        for (int i = 0; i < size; i++) {
            items.put(Item.byId(buf.readVarInt()), buf.readVarLong());
        }
        ctHandler.setRestockAbleItems(items);
    }

    @Override
    public String getPacketName() {
        return NAME;
    }
}

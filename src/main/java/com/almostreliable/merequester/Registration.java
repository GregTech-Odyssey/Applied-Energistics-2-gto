package com.almostreliable.merequester;

import com.almostreliable.merequester.requester.RequesterBlock;
import com.almostreliable.merequester.requester.RequesterBlockEntity;
import com.almostreliable.merequester.terminal.RequesterTerminalPart;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import appeng.api.parts.PartModels;
import appeng.block.AEBaseBlockItem;
import appeng.blockentity.AEBaseBlockEntity;
import appeng.core.definitions.BlockDefinition;
import appeng.core.definitions.ItemDefinition;
import appeng.items.parts.PartItem;
import appeng.items.parts.PartModelsHelper;

public final class Registration {
    public static final BlockDefinition<RequesterBlock> REQUESTER;
    public static final ItemDefinition<PartItem<?>> TERMINAL;
    private static final BlockEntityType<RequesterBlockEntity> TYPE;

    static {
        var block = new RequesterBlock();
        REQUESTER = new BlockDefinition<>("ME Requester", Utils.getRL(MERequester.REQUESTER_ID), block,
                new AEBaseBlockItem(block, new Item.Properties()));
        TYPE = BlockEntityType.Builder.of(Registration::create, block).build(null);
        AEBaseBlockEntity.registerBlockEntityItem(TYPE, REQUESTER.asItem());
        block.setBlockEntity(RequesterBlockEntity.class, TYPE, null, null);
        PartModels.registerModels(PartModelsHelper.createModels(RequesterTerminalPart.class));
        TERMINAL = new ItemDefinition<>("ME Requester Terminal", Utils.getRL(MERequester.TERMINAL_ID),
                new PartItem<>(new Item.Properties(), RequesterTerminalPart.class, RequesterTerminalPart::new));
    }

    private Registration() {
    }

    private static RequesterBlockEntity create(BlockPos pos,
            BlockState state) {
        return new RequesterBlockEntity(TYPE, pos, state);
    }

    static void register(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.BLOCKS, REQUESTER.id(), REQUESTER::block);
        event.register(ForgeRegistries.Keys.ITEMS, REQUESTER.id(), REQUESTER::asItem);
        event.register(ForgeRegistries.Keys.ITEMS, TERMINAL.id(), TERMINAL::asItem);
        event.register(ForgeRegistries.Keys.BLOCK_ENTITY_TYPES, REQUESTER.id(), () -> TYPE);
    }
}

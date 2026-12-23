/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2015, AlgorithmX2, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.facade;

import java.util.ArrayList;
import java.util.Objects;

import net.minecraft.Util;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import appeng.api.implementations.items.IFacadeItem;
import appeng.api.parts.IFacadePart;
import appeng.api.parts.IPartCollisionHelper;
import appeng.api.parts.PartHelper;
import appeng.items.parts.FacadeItem;
import appeng.util.InteractionUtil;

import com.gto.ae.core.localization.ExtendedLangs;

public class FacadePart implements IFacadePart {
    private static final String NBT_SELECTED_PROP = "selectedProp";

    private final ItemStack facade;
    private final Direction side;

    public FacadePart(ItemStack facade, Direction side) {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(facade, "facade");
        this.facade = facade.copy();
        this.facade.setCount(1);
        this.side = side;
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        var player = event.getEntity();
        if (player.isSpectator() || !InteractionUtil.canWrenchRotate(player.getMainHandItem())) {
            return;
        }
        var level = event.getLevel();
        var host = PartHelper.getPartHost(level, event.getPos());
        if (host == null) {
            return;
        }
        var ray = InteractionUtil.getPlayerRay(player);
        var hit = level.getBlockState(event.getPos()).getShape(level, event.getPos()).clip(ray.getA(), ray.getB(),
                event.getPos());
        if (hit == null) {
            return;
        }
        var selected = host.selectPartWorld(hit.getLocation());
        if (!(selected.facade instanceof FacadePart facadePart)) {
            return;
        }
        BlockState state = facadePart.getBlockState();
        var properties = new ArrayList<Property<?>>(state.getProperties());
        if (properties.isEmpty()) {
            return;
        }
        event.setCanceled(true);
        if (level.isClientSide()) {
            return;
        }

        var tag = facadePart.facade.getOrCreateTag();
        String selectedName = tag.contains(NBT_SELECTED_PROP, Tag.TAG_STRING) ? tag.getString(NBT_SELECTED_PROP) : "";
        Property<?> currentProp = properties.get(0);
        int currentIndex = 0;
        for (int i = 0; i < properties.size(); i++) {
            if (properties.get(i).getName().equals(selectedName)) {
                currentProp = properties.get(i);
                currentIndex = i;
                break;
            }
        }

        if (InteractionUtil.isInAlternateUseMode(player)) {
            Property<?> nextProp = properties.get((currentIndex + 1) % properties.size());
            tag.putString(NBT_SELECTED_PROP, nextProp.getName());
            host.markForSave();
            player.displayClientMessage(
                    ExtendedLangs.FacadePropertySelected.text(nextProp.getName(),
                            getPropertyValueName(state, nextProp)),
                    true);
            return;
        }

        String nextValue = cyclePropertyValue(tag, state, currentProp);
        host.markForSave();
        host.markForUpdate();
        player.displayClientMessage(ExtendedLangs.FacadePropertyChanged.text(currentProp.getName(), nextValue), true);
    }

    private static <T extends Comparable<T>> String getPropertyValueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static <T extends Comparable<T>> String cyclePropertyValue(CompoundTag tag, BlockState state,
            Property<T> property) {
        T current = state.getValue(property);
        T next = Util.findNextInIterable(property.getPossibleValues(), current);
        String nextName = property.getName(next);
        CompoundTag props = tag.getCompound(FacadeItem.NBT_STATE_PROPS);
        if (next.equals(state.getBlock().defaultBlockState().getValue(property))) {
            props.remove(property.getName());
            if (props.isEmpty()) {
                tag.remove(FacadeItem.NBT_STATE_PROPS);
            } else {
                tag.put(FacadeItem.NBT_STATE_PROPS, props);
            }
        } else {
            props.putString(property.getName(), nextName);
            tag.put(FacadeItem.NBT_STATE_PROPS, props);
        }
        return nextName;
    }

    @Override
    public ItemStack getItemStack() {
        return this.facade;
    }

    @Override
    public void getBoxes(IPartCollisionHelper ch, boolean itemEntity) {
        if (itemEntity) {
            // the box is 15.9 for annihilation planes to pick up collision events.
            ch.addBox(0.0, 0.0, 15, 16.0, 16.0, 15.9);
        } else {
            // prevent weird snag behavior
            ch.addBox(0.0, 0.0, 15, 16.0, 16.0, 16.0);
        }
    }

    @Override
    public Direction getSide() {
        return this.side;
    }

    @Override
    public Item getItem() {
        var is = this.getTextureItem();
        if (is.isEmpty()) {
            return Items.AIR;
        }
        return is.getItem();
    }

    @Override
    public ItemStack getTextureItem() {
        final Item maybeFacade = this.facade.getItem();

        // AE Facade
        if (maybeFacade instanceof IFacadeItem facade) {

            return facade.getTextureItem(this.facade);
        }

        return ItemStack.EMPTY;
    }

    @Override
    public BlockState getBlockState() {
        final Item maybeFacade = this.facade.getItem();

        // AE Facade
        if (maybeFacade instanceof IFacadeItem facade) {

            return facade.getTextureBlockState(this.facade);
        }

        return Blocks.GLASS.defaultBlockState();
    }

}

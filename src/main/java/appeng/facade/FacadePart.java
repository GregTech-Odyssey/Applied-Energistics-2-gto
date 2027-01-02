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

import java.util.Objects;

import com.google.common.collect.Iterables;

import net.minecraft.Util;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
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
import appeng.api.util.DimensionalBlockPos;
import appeng.hooks.BlockAttackHook;
import appeng.items.parts.FacadeItem;
import appeng.util.InteractionUtil;
import appeng.util.Platform;

import com.gto.ae.core.localization.ExtendedLangs;

public class FacadePart implements IFacadePart {
    private final ItemStack facade;
    private final Direction side;
    // Synced facades are replaced as a whole. Only server-side edits change this state in place.
    private BlockState blockState;
    private int selectedProperty;

    public FacadePart(ItemStack facade, Direction side) {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(facade, "facade");
        this.facade = facade.copyWithCount(1);
        // Older facades stored the editing cursor on the dropped item.
        this.facade.removeTagKey("selectedProp");
        this.side = side;
        this.blockState = this.facade.getItem() instanceof IFacadeItem item
                ? item.getTextureBlockState(this.facade)
                : Blocks.GLASS.defaultBlockState();
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) {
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
        var properties = state.getProperties();
        if (properties.isEmpty()) {
            return;
        }
        // This event fires before vanilla checks spawn protection and the world border.
        if (!Platform.hasPermissions(new DimensionalBlockPos(level, event.getPos()), player)) {
            return;
        }
        event.setCanceled(true);
        if (level.isClientSide()) {
            BlockAttackHook.delayNextAttack();
            return;
        }

        boolean select = InteractionUtil.isInAlternateUseMode(player);
        if (select) {
            facadePart.selectedProperty = (facadePart.selectedProperty + 1) % properties.size();
        }
        var currentProp = Iterables.get(properties, facadePart.selectedProperty);
        if (select) {
            player.displayClientMessage(
                    ExtendedLangs.FacadePropertySelected.text(currentProp.getName(),
                            getPropertyValueName(state, currentProp)),
                    true);
            return;
        }

        String nextValue = facadePart.cyclePropertyValue(currentProp);
        host.markForSave();
        host.markForUpdate();
        player.displayClientMessage(ExtendedLangs.FacadePropertyChanged.text(currentProp.getName(), nextValue), true);
    }

    private static <T extends Comparable<T>> String getPropertyValueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private <T extends Comparable<T>> String cyclePropertyValue(Property<T> property) {
        var state = blockState;
        var tag = facade.getOrCreateTag();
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
        blockState = state.setValue(property, next);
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
        return blockState;
    }

}

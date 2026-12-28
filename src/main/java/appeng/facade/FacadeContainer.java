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

import java.util.Arrays;
import java.util.function.Consumer;

import org.apache.commons.lang3.StringUtils;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import appeng.api.implementations.items.IFacadeItem;
import appeng.api.parts.IFacadeContainer;
import appeng.api.parts.IFacadePart;
import appeng.api.parts.IPartHost;
import appeng.core.definitions.AEItems;
import appeng.items.parts.FacadeItem;
import appeng.parts.CableBusStorage;

public class FacadeContainer implements IFacadeContainer {

    /**
     * Key names to store facades
     */
    private static final String[] NBT_KEY_NAMES = Arrays.stream(Direction.values())
            .map(d -> "facade" + StringUtils.capitalize(d.getSerializedName()))
            .toArray(String[]::new);

    private final CableBusStorage storage;
    private final Consumer<Direction> changeCallback;

    public FacadeContainer(CableBusStorage cbs, Consumer<Direction> changeCallback) {
        this.storage = cbs;
        this.changeCallback = changeCallback;
    }

    @Override
    public boolean canAddFacade(IFacadePart a) {
        return this.getFacade(a.getSide()) == null;
    }

    @Override
    public boolean addFacade(IFacadePart a) {
        if (canAddFacade(a)) {
            this.storage.setFacade(a.getSide(), a);
            this.notifyChange(a.getSide());
            return true;
        }
        return false;
    }

    @Override
    public void removeFacade(IPartHost host, Direction side) {
        if (side != null && this.storage.getFacade(side) != null) {
            this.storage.removeFacade(side);
            this.notifyChange(side);
            if (host != null) {
                host.markForUpdate();
            }
        }
    }

    @Override
    public IFacadePart getFacade(Direction side) {
        return this.storage.getFacade(side);
    }

    @Override
    public void readFromNBT(CompoundTag c) {
        for (var side : Direction.values()) {
            this.storage.removeFacade(side);

            var tag = c.get(NBT_KEY_NAMES[side.ordinal()]);
            if (tag instanceof CompoundTag facadeTag) {
                var is = ItemStack.of(facadeTag);
                if (!is.isEmpty()) {
                    if (is.getItem() instanceof IFacadeItem facadeItem) {
                        this.storage.setFacade(side, facadeItem.createPartFromItemStack(is, side));
                    }
                }
            }
        }
    }

    @Override
    public void writeToNBT(CompoundTag c) {
        for (var side : Direction.values()) {
            if (this.storage.getFacade(side) != null) {
                var data = new CompoundTag();
                this.storage.getFacade(side).getItemStack().save(data);
                c.put(NBT_KEY_NAMES[side.ordinal()], data);
            }
        }
    }

    @Override
    public boolean readFromStream(FriendlyByteBuf out) {
        final int facadeSides = out.readUnsignedByte();
        final int stateSides = (facadeSides & 0x40) != 0 ? out.readUnsignedByte() : 0;

        boolean changed = false;

        for (var side : Direction.values()) {
            final int ix = 1 << side.ordinal();
            if ((facadeSides & ix) == ix) {
                final int id = out.readVarInt();

                final FacadeItem ifa = AEItems.FACADE.asItem();
                final ItemStack facade = ifa.createFromID(id);
                if ((stateSides & ix) != 0) {
                    var state = Block.stateById(out.readVarInt());
                    if (!facade.isEmpty() && state.getBlock() == Block.byItem(Item.byId(id))) {
                        var defaults = state.getBlock().defaultBlockState();
                        var props = new CompoundTag();
                        for (var property : state.getProperties()) {
                            writeChangedProperty(props, state, defaults, property);
                        }
                        if (!props.isEmpty()) {
                            facade.getOrCreateTag().put(FacadeItem.NBT_STATE_PROPS, props);
                        }
                    }
                }
                var previous = this.storage.getFacade(side);
                if (facade.isEmpty()) {
                    changed |= previous != null;
                    this.storage.removeFacade(side);
                } else if (previous == null || !ItemStack.isSameItemSameTags(previous.getItemStack(), facade)) {
                    this.storage.setFacade(side, ifa.createPartFromItemStack(facade, side));
                    changed = true;
                }
            } else {
                changed = changed || this.storage.getFacade(side) != null;
                this.storage.removeFacade(side);
            }
        }

        return changed;
    }

    private static <T extends Comparable<T>> void writeChangedProperty(CompoundTag props, BlockState state,
            BlockState defaults, Property<T> property) {
        var value = state.getValue(property);
        if (!value.equals(defaults.getValue(property))) {
            props.putString(property.getName(), property.getName(value));
        }
    }

    @Override
    public void writeToStream(FriendlyByteBuf out) {
        int facadeSides = 0;
        int stateSides = 0;
        for (var side : Direction.values()) {
            var part = this.getFacade(side);
            if (part != null) {
                facadeSides |= 1 << side.ordinal();
                if (part.getItemStack().getTagElement(FacadeItem.NBT_STATE_PROPS) != null) {
                    stateSides |= 1 << side.ordinal();
                }
            }
        }
        // Six side bits leave bit 6 free to signal an optional block-state mask.
        out.writeByte(stateSides == 0 ? facadeSides : facadeSides | 0x40);
        if (stateSides != 0) {
            out.writeByte(stateSides);
        }

        for (var side : Direction.values()) {
            final IFacadePart part = this.getFacade(side);
            if (part != null) {
                final int itemID = Item.getId(part.getItem());
                out.writeVarInt(itemID);
                if ((stateSides & (1 << side.ordinal())) != 0) {
                    out.writeVarInt(Block.getId(part.getBlockState()));
                }
            }
        }
    }

    @Override
    public boolean isEmpty() {
        for (var side : Direction.values()) {
            if (this.storage.getFacade(side) != null) {
                return false;
            }
        }
        return true;
    }

    private void notifyChange(Direction side) {
        this.changeCallback.accept(side);
    }

}

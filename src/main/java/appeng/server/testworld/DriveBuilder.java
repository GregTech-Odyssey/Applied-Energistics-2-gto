package appeng.server.testworld;

import java.util.ArrayList;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.material.Fluid;

import appeng.api.config.Actionable;
import appeng.api.inventories.InternalInventory;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.core.definitions.AEItems;
import appeng.me.cells.BasicCellInventory;
import appeng.me.helpers.BaseActionSource;
import appeng.util.ConfigInventory;

/**
 * A helper class for quickly and succintly building the contents of a drive for test plots and tests.
 */
public class DriveBuilder {
    private final ArrayList<Supplier<ItemStack>> cells = new ArrayList<>(10);

    void populate(InternalInventory inventory) {
        for (var cell : cells) {
            inventory.addItems(cell.get());
        }
    }

    public CreativeCellBuilder addCreativeCell() {
        var cell = AEItems.ITEM_CELL_CREATIVE.stack();
        var configInv = AEItems.ITEM_CELL_CREATIVE.asItem().getConfigInventory(cell);
        cells.add(cell::copy);
        return new CreativeCellBuilder(configInv);
    }

    public ItemCellBuilder addItemCell64k() {
        var cell = new ItemCellBuilder(AEItems.ITEM_CELL_64K.stack());
        cells.add(cell::build);
        return cell;
    }

    public FluidCellBuilder addFluidCell64k() {
        var cell = new FluidCellBuilder(AEItems.FLUID_CELL_64K.stack());
        cells.add(cell::build);
        return cell;
    }

    public class CellBuilder {
        private final ItemStack template;
        private final ArrayList<GenericStack> contents = new ArrayList<>();

        CellBuilder(ItemStack template) {
            this.template = template;
        }

        public void add(GenericStack stack) {
            contents.add(stack);
        }

        public void add(AEKey what, long amount) {
            add(new GenericStack(what, amount));
        }

        ItemStack build() {
            var cell = template.copy();
            if (!contents.isEmpty()) {
                // Physical cells can depend on server state, which is unavailable during plot registration.
                var inv = BasicCellInventory.createInventory(cell, null);
                var source = new BaseActionSource();
                for (var stack : contents) {
                    if (inv.insert(stack.what(), stack.amount(), Actionable.MODULATE, source) != stack.amount()) {
                        throw new IllegalArgumentException("Couldn't insert " + stack.amount() + " of " + stack.what());
                    }
                }
            }
            return cell;
        }

        public DriveBuilder and() {
            return DriveBuilder.this;
        }
    }

    public class FluidCellBuilder extends CellBuilder {
        FluidCellBuilder(ItemStack template) {
            super(template);
        }

        public void addBuckets(Fluid fluid, double buckets) {
            add(AEFluidKey.of(fluid), (long) (buckets * AEFluidKey.AMOUNT_BUCKET));
        }
    }

    public class ItemCellBuilder extends CellBuilder {
        ItemCellBuilder(ItemStack template) {
            super(template);
        }

        public void add(ItemLike what, long amount) {
            add(AEItemKey.of(what.asItem()), amount);
        }
    }

    public class CreativeCellBuilder {
        private final ConfigInventory inv;

        public CreativeCellBuilder(ConfigInventory inv) {
            this.inv = inv;
        }

        public CreativeCellBuilder add(ItemLike item) {
            return add(AEItemKey.of(item.asItem()));
        }

        public CreativeCellBuilder add(Fluid fluid) {
            return add(AEFluidKey.of(fluid));
        }

        public CreativeCellBuilder add(@Nullable GenericStack stack) {
            if (stack != null) {
                add(stack.what());
            }
            return this;
        }

        public CreativeCellBuilder add(AEKey key) {
            inv.insert(key, 1, Actionable.MODULATE, new BaseActionSource());
            return this;
        }

        public DriveBuilder and() {
            return DriveBuilder.this;
        }
    }
}

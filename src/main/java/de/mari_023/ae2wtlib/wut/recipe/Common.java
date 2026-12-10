package de.mari_023.ae2wtlib.wut.recipe;

import java.util.Iterator;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingRecipe;

import de.mari_023.ae2wtlib.AE2wtlib;
import de.mari_023.ae2wtlib.wut.ItemWUT;

import appeng.api.config.Actionable;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.items.tools.powered.WirelessTerminalItem;
import appeng.items.tools.powered.powersink.AEBasePoweredItem;
import appeng.util.inv.AppEngInternalInventory;

public abstract class Common implements CraftingRecipe {
    /**
     * NBT keys from {@link AEBasePoweredItem}
     */
    private static final String CURRENT_POWER_NBT_KEY = "internalCurrentPower";
    private static final String MAX_POWER_NBT_KEY = "internalMaxPower";
    /**
     * NBT key used for {@link IUpgradeInventory}
     */
    private static final String TAG_UPGRADES = "upgrades";
    private static final String TAG_SINGULARITY = "singularity";
    private static final String TAG_VIEWCELLS = "viewcells";
    private static final int VIEWCELL_SLOTS = 5;

    protected final ItemStack outputStack = new ItemStack(AE2wtlib.UNIVERSAL_TERMINAL);
    protected final ResourceLocation id;

    protected Common(ResourceLocation id) {
        this.id = id;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width > 1 || height > 1;
    }

    // FIXME 1.19.4 REI check if this is still necessary
    public ItemStack getResultItem() {
        return outputStack;
    }

    @Override
    public ItemStack getResultItem(RegistryAccess registryAccess) {
        return outputStack;
    }

    @Override
    public ResourceLocation getId() {
        return id;
    }

    @Override
    public CraftingBookCategory category() {
        return CraftingBookCategory.EQUIPMENT;
    }

    protected static boolean canMerge(ItemStack first, ItemStack second, String... terminalNames) {
        if (!(first.getItem() instanceof WirelessTerminalItem itemFirst)
                || !(second.getItem() instanceof WirelessTerminalItem itemSecond)) {
            return false;
        }
        if (countInventoryItems(first, TAG_SINGULARITY) > 0 && countInventoryItems(second, TAG_SINGULARITY) > 0) {
            return false;
        }
        if (countInventoryItems(first, TAG_VIEWCELLS) + countInventoryItems(second, TAG_VIEWCELLS) > VIEWCELL_SLOTS) {
            return false;
        }

        IUpgradeInventory secondUpgrades = itemSecond.getUpgrades(second);
        boolean firstIsWut = first.getItem() instanceof ItemWUT;
        if (firstIsWut && secondUpgrades.isEmpty()) {
            return true;
        }
        if (!firstIsWut && itemFirst.getUpgrades(first).isEmpty() && secondUpgrades.isEmpty()) {
            return true;
        }

        ItemStack testWut = firstIsWut ? first.copy() : new ItemStack(AE2wtlib.UNIVERSAL_TERMINAL);
        CompoundTag testTag = testWut.getOrCreateTag();
        for (String terminalName : terminalNames) {
            testTag.putBoolean(terminalName, true);
        }
        IUpgradeInventory testUpgrades = ((ItemWUT) testWut.getItem()).getUpgrades(testWut);
        if (!firstIsWut) {
            for (ItemStack upgrade : itemFirst.getUpgrades(first)) {
                if (!testUpgrades.addItems(upgrade.copy()).isEmpty()) {
                    return false;
                }
            }
        }
        for (ItemStack upgrade : secondUpgrades) {
            if (!testUpgrades.addItems(upgrade.copy()).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static int countInventoryItems(ItemStack stack, String key) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(key, Tag.TAG_LIST)) {
            return 0;
        }
        return tag.getList(key, Tag.TAG_COMPOUND).size();
    }

    /**
     * merge a terminal into a wireless universal terminal
     *
     * @param wut          the wireless universal terminal a terminal should be added to
     * @param toMerge      the terminal to add
     * @param terminalName the name of the terminal to add
     * @return the upgraded wireless universal terminal
     */
    public static ItemStack mergeTerminal(ItemStack wut, ItemStack toMerge, String terminalName) {
        if (!(wut.getItem() instanceof ItemWUT itemWUT))
            return ItemStack.EMPTY;
        if (!(toMerge.getItem() instanceof WirelessTerminalItem itemWT))
            return ItemStack.EMPTY;

        // add upgrades to nbt
        CompoundTag wutTag = wut.getOrCreateTag();
        wutTag.putBoolean(terminalName, true);
        wut.setTag(wutTag);

        // merge upgrades, this also updates max energy
        Iterator<ItemStack> iterator = itemWT.getUpgrades(toMerge).iterator();
        IUpgradeInventory wutUpgrades = itemWUT.getUpgrades(wut);
        while (iterator.hasNext()) {
            wutUpgrades.addItems(iterator.next().copy());
        }

        // update max power
        itemWUT.onUpgradesChanged(wut, itemWUT.getUpgrades(wut));

        // merge power
        itemWUT.injectAEPower(wut, itemWT.getAECurrentPower(toMerge), Actionable.MODULATE);

        // merge nbt
        wutTag = wut.getOrCreateTag();
        CompoundTag rawToMergeTag = toMerge.getTag();
        CompoundTag toMergeTag = rawToMergeTag == null ? new CompoundTag() : rawToMergeTag.copy();
        // remove the keys that are already handled
        toMergeTag.remove(CURRENT_POWER_NBT_KEY);
        toMergeTag.remove(MAX_POWER_NBT_KEY);
        toMergeTag.remove(TAG_UPGRADES);
        if (wutTag.contains(TAG_VIEWCELLS, Tag.TAG_LIST) && toMergeTag.contains(TAG_VIEWCELLS, Tag.TAG_LIST)) {
            AppEngInternalInventory wutViewCells = new AppEngInternalInventory(VIEWCELL_SLOTS);
            AppEngInternalInventory mergeViewCells = new AppEngInternalInventory(VIEWCELL_SLOTS);
            wutViewCells.readFromNBT(wutTag, TAG_VIEWCELLS);
            mergeViewCells.readFromNBT(toMergeTag, TAG_VIEWCELLS);
            for (ItemStack cell : mergeViewCells) {
                wutViewCells.addItems(cell);
            }
            wutViewCells.writeToNBT(wutTag, TAG_VIEWCELLS);
            toMergeTag.remove(TAG_VIEWCELLS);
        }
        if (wutTag.contains(TAG_SINGULARITY, Tag.TAG_LIST)) {
            toMergeTag.remove(TAG_SINGULARITY);
        }
        wutTag.merge(toMergeTag);
        wut.setTag(wutTag);

        return wut;
    }
}

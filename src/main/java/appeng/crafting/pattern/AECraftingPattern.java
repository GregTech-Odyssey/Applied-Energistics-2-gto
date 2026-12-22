/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2021, TeamAppliedEnergistics, All rights reserved.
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

package appeng.crafting.pattern;

import java.lang.ref.WeakReference;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.NonNullList;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MilkBucketItem;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

import appeng.api.behaviors.ContainerItemStrategies;
import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.IPatternDetails.IInput;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyObjectMap;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.blockentity.crafting.IMolecularAssemblerSupportedPattern;
import appeng.menu.AutoCraftingMenu;

public class AECraftingPattern implements IPatternDetails, IMolecularAssemblerSupportedPattern {
    public static final int CRAFTING_GRID_DIMENSION = 3;
    public static final int CRAFTING_GRID_SLOTS = CRAFTING_GRID_DIMENSION * CRAFTING_GRID_DIMENSION;

    private static final int MAX_CACHE_ENTRIES = 32;
    private static final Object NO_REMAINDER = new Object();

    private final AEItemKey definition;
    public final boolean canSubstitute;
    public final boolean canSubstituteFluids;
    private final CraftingRecipe recipe;
    private final CraftingContainer testFrame;
    private final CraftingContainer specialRecipeTestFrame;
    private final GenericStack[] sparseInputs;
    private final int[] sparseToCompressed = new int[9];
    @Nullable
    private final AEItemKey[] fastGridKeys;
    private final Input[] inputs;
    private final ItemStack output;
    private final GenericStack[] outputsArray;
    /**
     * Per-slot bounded cache for isItemValid(...) results (including NBT keys).
     */
    private final SlotValidCache[] isValidCache = new SlotValidCache[CRAFTING_GRID_SLOTS];

    public AECraftingPattern(AEItemKey definition, Level level) {
        this.definition = definition;
        var tag = Objects.requireNonNull(definition.getTag());

        this.canSubstitute = CraftingPatternEncoding.canSubstitute(tag);
        this.canSubstituteFluids = CraftingPatternEncoding.canSubstituteFluids(tag);
        this.sparseInputs = CraftingPatternEncoding.getCraftingInputs(tag);

        // Find recipe
        var recipeId = CraftingPatternEncoding.getRecipeId(tag);
        this.recipe = level.getRecipeManager().byType(RecipeType.CRAFTING).get(recipeId);

        // Build frame and find output
        this.testFrame = new TransientCraftingContainer(new AutoCraftingMenu(), 3, 3);
        this.specialRecipeTestFrame = new TransientCraftingContainer(new AutoCraftingMenu(), 3, 3);
        for (int i = 0; i < 9; ++i) {
            if (sparseInputs[i] != null) {
                var itemKey = (AEItemKey) sparseInputs[i].what();
                testFrame.setItem(i, itemKey.toStack());
            }
        }
        if (!this.recipe.matches(testFrame, level)) {
            throw new IllegalStateException("The recipe " + recipe + " no longer matches the encoded input.");
        }

        this.output = this.recipe.assemble(testFrame, level.registryAccess());
        if (this.output.isEmpty()) {
            throw new IllegalStateException("The recipe " + recipeId + " produced an empty item stack result.");
        }
        this.outputsArray = new GenericStack[] { Objects.requireNonNull(GenericStack.fromItemStack(this.output)) };

        // Compress inputs
        var condensedInputs = AEPatternHelper.condenseStacks(sparseInputs);
        this.inputs = new Input[condensedInputs.length];
        for (int i = 0; i < 9; ++i) {
            sparseToCompressed[i] = -1;
        }
        for (int j = 0; j < condensedInputs.length; ++j) {
            var condensedInput = condensedInputs[j];

            for (int i = 0; i < 9; ++i) {
                if (sparseInputs[i] != null && sparseInputs[i].what().equals(condensedInput.what())) {
                    if (inputs[j] == null) {
                        inputs[j] = new Input(i, condensedInput);
                    }
                    sparseToCompressed[i] = j;
                }
            }
        }

        if (!canSubstitute && !canSubstituteFluids) {
            var keys = new AEItemKey[CRAFTING_GRID_SLOTS];
            boolean allItems = true;
            for (int i = 0; i < CRAFTING_GRID_SLOTS; ++i) {
                if (sparseInputs[i] != null) {
                    if (sparseInputs[i].what() instanceof AEItemKey itemKey) {
                        keys[i] = itemKey;
                    } else {
                        allItems = false;
                        break;
                    }
                }
            }
            this.fastGridKeys = allItems ? keys : null;
        } else {
            this.fastGridKeys = null;
        }
    }

    @Override
    public int hashCode() {
        return definition.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        return obj != null && obj.getClass() == getClass() && ((AECraftingPattern) obj).definition.equals(definition);
    }

    @Override
    public AEItemKey getDefinition() {
        return definition;
    }

    @Override
    public IInput[] getInputs() {
        return inputs;
    }

    @Override
    public GenericStack[] getOutputs() {
        return outputsArray;
    }

    /**
     * Gets the {@link Ingredient} from the actual used recipe for a given slot-index into {@link #sparseInputs}.
     * <p/>
     * Conversion is needed for two reasons: our sparse ingredients are always organized in a 3x3 grid, while Vanilla's
     * ingredient list will be condensed to the actual recipe's grid size. In addition, in our 3x3 grid, the user can
     * shift the actual recipe input to the right and down.
     */
    private Ingredient getRecipeIngredient(int slot) {

        if (recipe instanceof ShapedRecipe shapedRecipe) {

            return getShapedRecipeIngredient(slot, shapedRecipe.getWidth());
        } else {
            return getShapelessRecipeIngredient(slot);
        }
    }

    private Ingredient getShapedRecipeIngredient(int slot, int recipeWidth) {
        // Compute the offset of the user's input vs. crafting grid origin
        // Which is >0 if they have empty rows above or to the left of their input
        int topOffset = 0;
        if (sparseInputs[0] == null && sparseInputs[1] == null && sparseInputs[2] == null) {
            topOffset++; // First row is fully empty
            if (sparseInputs[3] == null && sparseInputs[4] == null && sparseInputs[5] == null) {
                topOffset++; // Second row is fully empty
            }
        }
        int leftOffset = 0;
        if (sparseInputs[0] == null && sparseInputs[3] == null && sparseInputs[6] == null) {
            leftOffset++; // First column is fully empty
            if (sparseInputs[1] == null && sparseInputs[4] == null && sparseInputs[7] == null) {
                leftOffset++; // Second column is fully empty
            }
        }

        // Compute the x,y of the slot, as-if the recipe was anchored to 0,0
        int slotX = slot % CRAFTING_GRID_DIMENSION - leftOffset;
        int slotY = slot / CRAFTING_GRID_DIMENSION - topOffset;

        // Compute the index into the recipe's ingredient list now
        int ingredientIndex = slotY * recipeWidth + slotX;

        NonNullList<Ingredient> ingredients = recipe.getIngredients();

        if (ingredientIndex < 0 || ingredientIndex > ingredients.size()) {
            return Ingredient.EMPTY;
        }

        return ingredients.get(ingredientIndex);
    }

    private Ingredient getShapelessRecipeIngredient(int slot) {
        // We map the list of *filled* sparse inputs to the shapeless (ergo unordered)
        // ingredients. While these do not actually correspond to each other,
        // since both lists have the same length, the mapping is at least stable.
        int ingredientIndex = 0;
        for (int i = 0; i < slot; i++) {
            if (sparseInputs[i] != null) {
                ingredientIndex++;
            }
        }

        NonNullList<Ingredient> ingredients = recipe.getIngredients();
        if (ingredientIndex < ingredients.size()) {
            return ingredients.get(ingredientIndex);
        }

        return Ingredient.EMPTY;
    }

    /**
     * Return the fluid stack for the passed slot, or null if no fluid stack is accepted in the given slot.
     */
    @Nullable
    public GenericStack getValidFluid(int slot) {
        int compressed = sparseToCompressed[slot];

        if (compressed != -1) {
            var itemOrFluid = inputs[compressed].possibleInputs[0];

            if (itemOrFluid.what() instanceof AEFluidKey) {
                return itemOrFluid;
            }
        }

        return null;
    }

    @Override
    public boolean isItemValid(int slot, AEItemKey key, Level level) {
        if (!canSubstitute) {
            return sparseInputs[slot] == null && key == null
                    || sparseInputs[slot] != null && sparseInputs[slot].what().equals(key);
        }

        if (key == null) {
            return sparseInputs[slot] == null;
        }

        // Server execution and asynchronous planning share the pattern, including its test frame.
        synchronized (testFrame) {
            var cached = getTestResult(slot, key, level);
            if (cached != null)
                return cached;
            var previous = testFrame.getItem(slot);
            try {
                testFrame.setItem(slot, key.toStack());
                boolean valid = recipe.matches(testFrame, level)
                        && ItemStack.matches(output, recipe.assemble(testFrame, level.registryAccess()));
                setTestResult(slot, key, level, valid);
                return valid;
            } finally {
                testFrame.setItem(slot, previous);
            }
        }
    }

    @Override
    public boolean isSlotEnabled(int slot) {
        return sparseInputs[slot] != null;
    }

    private ItemStack getRecipeRemainder(int slot, AEItemKey key) {
        var previous = testFrame.getItem(slot);
        try {
            testFrame.setItem(slot, key.toStack());
            return recipe.getRemainingItems(testFrame).get(slot);
        } finally {
            testFrame.setItem(slot, previous);
        }
    }

    /**
     * Retrieve a previous result of testing whether <code>what</code> is a valid ingredient for <code>slot</code>.
     *
     * @return null if the result is unknown, otherwise indicates whether the key is valid or not.
     */
    @Nullable
    private Boolean getTestResult(int slot, AEItemKey what, Level level) {
        if (what == null) {
            return null;
        }
        var cache = isValidCache[slot];
        return cache == null ? null : cache.get(what, level);
    }

    private void setTestResult(int slot, AEItemKey what, Level level, boolean result) {
        if (what == null) {
            return;
        }
        var cache = isValidCache[slot];
        if (cache == null) {
            cache = isValidCache[slot] = new SlotValidCache();
        }
        cache.put(what, level, result);
    }

    public GenericStack[] getSparseInputs() {
        return sparseInputs;
    }

    public GenericStack[] getSparseOutputs() {
        return outputsArray;
    }

    public boolean canSubstitute() {
        return canSubstitute;
    }

    public boolean canSubstituteFluids() {
        return canSubstituteFluids;
    }

    private int getCompressedIndexFromSparse(int sparse) {
        return sparseToCompressed[sparse];
    }

    private boolean matchesFastGrid(KeyCounter[] table, AEItemKey[] fastKeys) {
        if (table.length != inputs.length) {
            return false;
        }
        for (int i = 0; i < inputs.length; ++i) {
            var input = inputs[i];
            var list = table[i];
            if (list.size() != 1 || list.get(fastKeys[input.slot]) != input.multiplier) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void fillCraftingGrid(KeyCounter[] table, CraftingGridAccessor gridAccessor) {
        var fastKeys = this.fastGridKeys;
        // Check all compressed inputs before consuming any so the fallback sees the original table.
        if (fastKeys != null && matchesFastGrid(table, fastKeys)) {
            for (int sparseIndex = 0; sparseIndex < CRAFTING_GRID_SLOTS; ++sparseIndex) {
                var itemKey = fastKeys[sparseIndex];
                if (itemKey != null) {
                    gridAccessor.set(sparseIndex, itemKey.toStack());
                    table[sparseToCompressed[sparseIndex]].remove(itemKey, 1);
                }
            }
            return;
        }

        for (int sparseIndex = 0; sparseIndex < 9; ++sparseIndex) {
            int inputId = getCompressedIndexFromSparse(sparseIndex);
            if (inputId != -1) {
                var list = table[inputId];

                // Try substituting with a fluid, if allowed and available
                var validFluid = getValidFluid(sparseIndex);
                if (validFluid != null) {
                    var validFluidKey = validFluid.what();
                    var amount = list.get(validFluidKey);
                    int requiredAmount = (int) validFluid.amount();
                    if (amount >= requiredAmount) {
                        gridAccessor.set(sparseIndex,
                                GenericStack.wrapInItemStack(validFluidKey, requiredAmount));
                        list.remove(validFluidKey, requiredAmount);
                        continue;
                    }
                }

                // Try falling back to whatever is available
                for (var entry : list) {
                    if (entry.getLongValue() > 0 && entry.getKey() instanceof AEItemKey itemKey) {
                        gridAccessor.set(sparseIndex, itemKey.toStack());
                        list.remove(itemKey, 1);
                        break;
                    }
                }
            }
        }
    }

    @Override
    public ItemStack assemble(Container container, Level level) {
        if (canSubstitute && recipe.isSpecial()) {
            // For special recipes, we need to test the recipe with assemble, unfortunately, since the output might
            // depend on the inputs in a way that can't be detected by changing one input at the time.
            specialRecipeTestFrame.clearContent();

            for (int x = 0; x < container.getContainerSize(); ++x) {
                ItemStack item = container.getItem(x);
                var stack = GenericStack.unwrapItemStack(item);
                if (stack != null) {
                    // If we receive a pure fluid stack, we convert it to the appropriate container item
                    // If it matches the allowable input
                    var validFluid = getValidFluid(x);
                    if (validFluid != null && validFluid.equals(stack)) {
                        specialRecipeTestFrame.setItem(x, ((AEItemKey) sparseInputs[x].what()).toStack());
                        continue;
                    }
                }
                specialRecipeTestFrame.setItem(x, item.copy());
            }

            return recipe.assemble(specialRecipeTestFrame, level.registryAccess());
        }

        for (int x = 0; x < container.getContainerSize(); x++) {
            ItemStack item = container.getItem(x);
            var stack = GenericStack.unwrapItemStack(item);
            if (stack != null) {
                // If we receive a pure fluid stack, we'll convert it to the appropriate container item
                // If it matches the allowable input
                var validFluid = getValidFluid(x);
                if (validFluid != null && validFluid.equals(stack)) {
                    continue;
                }
            }

            if (!isItemValid(x, AEItemKey.of(item), level)) {
                return ItemStack.EMPTY;
            }
        }
        return output;
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingContainer container) {
        // Replace substituted fluids with the original item and ensure the slot is deleted
        // after calling getRemainingItems. This is to fix compatibility with mods that *actually*
        // search for the fluid containers in the container and warn/error if they're not found.
        // See AE2 bug 6804 for details.
        if (canSubstituteFluids) {
            var slotsToClear = new boolean[container.getContainerSize()];
            for (int x = 0; x < container.getContainerSize(); ++x) {
                var validFluid = getValidFluid(x);
                if (validFluid != null) {
                    var item = container.getItem(x);
                    var stack = GenericStack.unwrapItemStack(item);
                    if (validFluid.equals(stack)) {
                        container.setItem(x, ((AEItemKey) sparseInputs[x].what()).toStack());
                        slotsToClear[x] = true;
                    }
                }
            }

            var result = this.recipe.getRemainingItems(container);

            // Now ensure the empty buckets are cleared since we didn't really use any buckets to begin with
            for (int i = 0; i < slotsToClear.length; i++) {
                if (slotsToClear[i]) {
                    result.set(i, ItemStack.EMPTY);
                }
            }

            return result;
        } else {
            // If no fluid substitution occurred, just call it as-is
            return this.recipe.getRemainingItems(container);
        }
    }

    private GenericStack getItemOrFluidInput(int slot, GenericStack item) {
        if (!(item.what() instanceof AEItemKey itemKey)) {
            return item;
        }

        var containedFluid = ContainerItemStrategies.getContainedStack(itemKey.toStack(), AEKeyTypes.FLUIDS);
        // Milk is not natively a fluid container, but it might be made one by other mods
        var isBucket = itemKey.getItem() instanceof BucketItem || itemKey.getItem() instanceof MilkBucketItem;

        if (canSubstituteFluids && containedFluid != null && isBucket) {
            // We only support buckets since we can't predict the behavior of other kinds of containers (ender tanks...)

            // Check that the remaining item is indeed the emptied container.
            var testFrameCopy = new TransientCraftingContainer(new AutoCraftingMenu(), 3, 3);
            for (int i = 0; i < 9; ++i) {
                testFrameCopy.setItem(i, testFrame.getItem(i).copy());
            }
            // Note: the following call might do a performed extraction with mods that have native fluid container
            // support (such as immersive engineering "fluid aware" recipes). This is only safe because we restrict this
            // code path to buckets.
            var remainingItems = recipe.getRemainingItems(testFrameCopy);
            var slotRemainder = remainingItems.get(slot);
            if (slotRemainder.getCount() == 1 && slotRemainder.is(Items.BUCKET)) {
                return new GenericStack(containedFluid.what(), containedFluid.amount());
            }
        }

        return item;
    }

    private static final class SlotValidCache {
        private AEItemKey lastKey;
        private WeakReference<Level> lastLevel;
        private boolean lastResult;
        @Nullable
        private AEKeyObjectMap<AEItemKey, Boolean> map;
        @Nullable
        private WeakReference<Level> mapLevel;

        @Nullable
        Boolean get(AEItemKey key, Level level) {
            if (lastKey == key && lastLevel != null && lastLevel.get() == level) {
                return lastResult;
            }
            if (map != null && mapLevel.get() == level) {
                var cached = map.get(key);
                if (cached != null) {
                    lastKey = key;
                    lastLevel = mapLevel;
                    lastResult = cached;
                    return cached;
                }
            }
            return null;
        }

        void put(AEItemKey key, Level level, boolean result) {
            if (lastKey != null && (lastKey != key || lastLevel == null || lastLevel.get() != level)) {
                if (map == null) {
                    map = new AEKeyObjectMap<>(4);
                    mapLevel = new WeakReference<>(level);
                } else if (mapLevel.get() != level || map.size() >= MAX_CACHE_ENTRIES) {
                    map.clear();
                    mapLevel = new WeakReference<>(level);
                }
                if (lastLevel != null && lastLevel.get() == level) {
                    map.put(lastKey, lastResult);
                }
                map.put(key, result);
            } else if (map != null && mapLevel.get() == level) {
                if (map.size() >= MAX_CACHE_ENTRIES) {
                    map.clear();
                }
                map.put(key, result);
            }
            lastKey = key;
            lastLevel = map != null && mapLevel.get() == level ? mapLevel : new WeakReference<>(level);
            lastResult = result;
        }
    }

    private class Input implements IInput {
        private final int slot;
        private final GenericStack[] possibleInputs;
        private final long multiplier;
        private AEItemKey lastRemInput;
        @Nullable
        private AEKey lastRemOutput;
        private boolean hasLastRem;
        @Nullable
        private AEKeyObjectMap<AEItemKey, Object> remainderCache;

        private Input(int slot, GenericStack condensedInput) {
            this.slot = slot;
            this.multiplier = condensedInput.amount();

            var itemOrFluidInput = getItemOrFluidInput(slot, sparseInputs[slot]);

            if (!canSubstitute) {
                this.possibleInputs = new GenericStack[] { itemOrFluidInput };
            } else {
                ItemStack[] matchingStacks = getRecipeIngredient(slot).getItems();
                this.possibleInputs = new GenericStack[matchingStacks.length + 1];
                // Ensure that the stack chosen by the user gets precedence.
                this.possibleInputs[0] = itemOrFluidInput;
                for (int i = 0; i < matchingStacks.length; ++i) {
                    this.possibleInputs[i + 1] = GenericStack.fromItemStack(matchingStacks[i]);
                }
            }
        }

        @Override
        public GenericStack[] getPossibleInputs() {
            return possibleInputs;
        }

        @Override
        public long getMultiplier() {
            return multiplier;
        }

        @Override
        public boolean isValid(AEKey input, Level level) {
            if (input.matches(possibleInputs[0])) {
                return true; // Exact match
            } else if (canSubstitute() && input instanceof AEItemKey itemKey) {
                return AECraftingPattern.this.isItemValid(slot, itemKey, level);
            } else {
                return false;
            }
        }

        @Nullable
        @Override
        public AEKey getRemainingKey(AEKey template) {
            if (!(template instanceof AEItemKey itemKey)) {
                return null;
            }
            synchronized (testFrame) {
                if (hasLastRem && lastRemInput == itemKey) {
                    return lastRemOutput;
                }
                if (remainderCache != null) {
                    var cached = remainderCache.get(itemKey);
                    if (cached != null) {
                        var rem = cached == NO_REMAINDER ? null : (AEKey) cached;
                        lastRemInput = itemKey;
                        lastRemOutput = rem;
                        hasLastRem = true;
                        return rem;
                    }
                }
                var rem = AEItemKey.of(getRecipeRemainder(slot, itemKey));
                if (hasLastRem && lastRemInput != itemKey) {
                    if (remainderCache == null) {
                        remainderCache = new AEKeyObjectMap<>(4);
                    } else if (remainderCache.size() >= MAX_CACHE_ENTRIES) {
                        remainderCache.clear();
                    }
                    remainderCache.put(lastRemInput, lastRemOutput == null ? NO_REMAINDER : lastRemOutput);
                    remainderCache.put(itemKey, rem == null ? NO_REMAINDER : rem);
                }
                lastRemInput = itemKey;
                lastRemOutput = rem;
                hasLastRem = true;
                return rem;
            }
        }
    }
}

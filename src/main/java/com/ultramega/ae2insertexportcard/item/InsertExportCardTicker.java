package com.ultramega.ae2insertexportcard.item;

import java.util.WeakHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.ultramega.ae2insertexportcard.AE2InsertExportCard;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.StorageHelper;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.UpgradeInventories;
import appeng.core.definitions.AEItems;
import appeng.helpers.WirelessTerminalMenuHost;
import appeng.items.tools.powered.WirelessTerminalItem;
import appeng.me.helpers.ChannelPowerSrc;
import appeng.me.helpers.MachineSource;
import appeng.me.helpers.PlayerSource;
import appeng.menu.AEBaseMenu;
import appeng.util.ConfigInventory;

public final class InsertExportCardTicker {

    private static final int CRAFT_FAILURE_COOLDOWN_TICKS = 40;
    private static final int CRAFT_SUBMIT_COOLDOWN_TICKS = 5;

    // 按终端 ItemStack 隔离挂起的合成计划与冷却状态，仅在服务端主线程访问，终端回收时自动释放。
    private static final WeakHashMap<ItemStack, CraftState> CRAFT_STATES = new WeakHashMap<>();

    private static final class CraftState {
        @Nullable
        IGrid grid;
        @Nullable
        AEKey what;
        @Nullable
        Future<ICraftingPlan> future;
        @Nullable
        ICraftingLink activeLink;
        long cooldownUntilTick;
    }

    private InsertExportCardTicker() {
    }

    public static void tick(WirelessTerminalItem terminalItem, ItemStack stack, Level level,
            Entity entity, int slotId) {
        if (level.isClientSide() || !(entity instanceof ServerPlayer player)) {
            return;
        }
        CompoundTag rootTag = stack.getTag();
        if (rootTag == null || !rootTag.contains("upgrades", Tag.TAG_LIST)) {
            return;
        }

        ListTag tagList = rootTag.getList("upgrades", Tag.TAG_COMPOUND);
        if (tagList.isEmpty()) {
            return;
        }

        // 仅在存在输入/输出卡且至少勾选了一个槽位时才解析网络、宿主与范围检查，避免普通无线终端每 tick 产生额外开销。
        IGrid grid = null;
        WirelessTerminalMenuHost host = null;
        boolean resolved = false;
        AEBaseMenu openAeMenu = player.containerMenu instanceof AEBaseMenu m ? m : null;

        for (int i = 0; i < tagList.size(); i++) {
            CompoundTag entry = tagList.getCompound(i);
            String id = entry.getString("id");
            boolean isInsertUpgrade = AE2InsertExportCard.INSERT_CARD_ID.equals(id);
            boolean isExportUpgrade = !isInsertUpgrade && AE2InsertExportCard.EXPORT_CARD_ID.equals(id);
            if (!isInsertUpgrade && !isExportUpgrade) {
                continue;
            }
            if (!(entry.get("tag") instanceof CompoundTag cardTag)) {
                continue;
            }
            int[] selectedInventorySlots = cardTag.getIntArray(UpgradeHost.NBT_SELECTED_INVENTORY_SLOTS);
            if (!hasSelectedSlot(selectedInventorySlots)) {
                continue;
            }

            if (!resolved) {
                resolved = true;
                if (terminalItem.getAECurrentPower(stack) <= 0) {
                    return;
                }
                grid = terminalItem.getLinkedGrid(stack, level, null);
                if (grid == null || grid.getStorageService() == null) {
                    return;
                }
                if (!(terminalItem.getMenuHost(player, slotId, stack,
                        null) instanceof WirelessTerminalMenuHost menuHost)
                        || !menuHost.rangeCheck()) {
                    return;
                }
                host = menuHost;
            }

            var node = host.getActionableNode();
            if (node == null) {
                return;
            }

            int upgradeSlot = entry.getInt("Slot");
            ItemStack upgrade = host.getUpgrades().getStackInSlot(upgradeSlot);
            IUpgradeInventory upgrades = UpgradeInventories.forItem(upgrade, 3, null);
            boolean invertFilter = upgrades.isInstalled(AEItems.INVERTER_CARD);
            boolean fuzzyInstalled = upgrades.isInstalled(AEItems.FUZZY_CARD);
            boolean speedInstalled = upgrades.isInstalled(AEItems.SPEED_CARD);
            boolean craftingInstalled = upgrades.isInstalled(AEItems.CRAFTING_CARD);
            CompoundTag upgradeTag = upgrade.getTag();
            FuzzyMode fuzzyMode = parseFuzzyMode(upgradeTag != null ? upgradeTag.getString("fuzzy_mode") : "");

            ConfigInventory filterConfig = ConfigInventory.configTypes(18, null);
            filterConfig.readFromChildTag(cardTag, "filterConfig");

            boolean hasFluidFilter = false;
            if (isInsertUpgrade) {
                for (int index = 0; index < filterConfig.size(); index++) {
                    GenericStack filter = filterConfig.getStack(index);
                    if (filter != null && filter.what() instanceof AEFluidKey) {
                        hasFluidFilter = true;
                        break;
                    }
                }
            } else if (craftingInstalled) {
                pollPendingCraft(stack, grid, level);
            }

            var storage = grid.getStorageService().getInventory();
            var powerSrc = new ChannelPowerSrc(node, grid.getEnergyService());
            IActionSource source = new PlayerSource(player);
            IItemHandler playerInventory = isExportUpgrade
                    ? player.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).orElse(null)
                    : null;

            int invLimit = Math.min(selectedInventorySlots.length, player.getInventory().items.size());
            for (int j = 0; j < invLimit; j++) {
                int selected = selectedInventorySlots[j];
                if (selected < 1) {
                    continue;
                }
                if (openAeMenu != null && openAeMenu.isPlayerInventorySlotLocked(j)) {
                    continue;
                }
                ItemStack itemInInventory = player.getInventory().getItem(j);
                if (itemInInventory == stack) {
                    continue;
                }

                if (isInsertUpgrade) {
                    if (itemInInventory.isEmpty()) {
                        continue;
                    }

                    // Import Fluids: 拆单容器处理，避免堆叠流体容器被直接覆写。
                    if (hasFluidFilter) {
                        ItemStack singleContainer = itemInInventory.getCount() == 1 ? itemInInventory
                                : itemInInventory.copyWithCount(1);
                        var fluidCap = singleContainer.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM);
                        if (fluidCap.isPresent()) {
                            var fluidItem = fluidCap.orElseThrow(IllegalStateException::new);
                            FluidStack simulated = fluidItem.drain(Integer.MAX_VALUE,
                                    IFluidHandler.FluidAction.SIMULATE);
                            if (!simulated.isEmpty()) {
                                AEFluidKey aeFluidKey = AEFluidKey.of(simulated);
                                if (aeFluidKey != null
                                        && invertFilter != matchesFluidFilter(filterConfig, aeFluidKey,
                                                fuzzyInstalled, fuzzyMode)) {
                                    long maxInsert = StorageHelper.poweredInsert(powerSrc, storage, aeFluidKey,
                                            simulated.getAmount(), source, Actionable.SIMULATE);
                                    if (maxInsert > 0) {
                                        int toDrain = (int) Math.min(maxInsert, simulated.getAmount());
                                        FluidStack drained = fluidItem.drain(new FluidStack(simulated, toDrain),
                                                IFluidHandler.FluidAction.EXECUTE);
                                        if (!drained.isEmpty()) {
                                            StorageHelper.poweredInsert(powerSrc, storage, aeFluidKey,
                                                    drained.getAmount(), source, Actionable.MODULATE);
                                            ItemStack updatedContainer = fluidItem.getContainer();
                                            if (itemInInventory.getCount() == 1) {
                                                if (updatedContainer != itemInInventory) {
                                                    player.getInventory().setItem(j, updatedContainer);
                                                    itemInInventory = updatedContainer;
                                                } else {
                                                    player.getInventory().setChanged();
                                                }
                                            } else {
                                                itemInInventory.shrink(1);
                                                if (!updatedContainer.isEmpty()
                                                        && !player.getInventory().add(updatedContainer)) {
                                                    player.drop(updatedContainer, false);
                                                }
                                                player.getInventory().setChanged();
                                            }
                                            player.containerMenu.broadcastChanges();
                                            if (itemInInventory.isEmpty()) {
                                                continue;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Import Items: 按实际插入数量扣减，避免网络空间不足时丢失剩余物品。
                    AEKey what = AEItemKey.of(itemInInventory);
                    if (what == null) {
                        continue;
                    }
                    boolean matched = matchesFilter(filterConfig, what, fuzzyInstalled, fuzzyMode);
                    if (invertFilter != matched) {
                        long inserted = StorageHelper.poweredInsert(powerSrc, storage, what,
                                itemInInventory.getCount(), source, Actionable.MODULATE);
                        if (inserted > 0) {
                            itemInInventory.shrink((int) inserted);
                            if (itemInInventory.isEmpty()) {
                                player.getInventory().setItem(j, ItemStack.EMPTY);
                            } else {
                                player.getInventory().setChanged();
                            }
                            player.containerMenu.broadcastChanges();
                        }
                    }
                } else if (playerInventory != null) {
                    int filterIndex = selected - 1;
                    if (filterIndex >= filterConfig.size()) {
                        continue;
                    }
                    GenericStack filter = filterConfig.getStack(filterIndex);
                    if (filter == null) {
                        continue;
                    }

                    if (filter.what() instanceof AEFluidKey filterFluid) {
                        if (itemInInventory.isEmpty()) {
                            continue;
                        }
                        ItemStack singleContainer = itemInInventory.getCount() == 1 ? itemInInventory
                                : itemInInventory.copyWithCount(1);
                        var fluidCap = singleContainer.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM);
                        if (!fluidCap.isPresent()) {
                            continue;
                        }

                        AEKey toExportKey = fuzzyInstalled ? findFirstFuzzy(grid, filterFluid, fuzzyMode) : filterFluid;
                        if (!(toExportKey instanceof AEFluidKey fuzzyFluid)) {
                            continue;
                        }

                        int stackInteractionSize = speedInstalled ? AEFluidKey.AMOUNT_BUCKET * 64
                                : AEFluidKey.AMOUNT_BUCKET;
                        long extracted = StorageHelper.poweredExtraction(powerSrc, storage, fuzzyFluid,
                                stackInteractionSize, source, Actionable.SIMULATE);
                        if (extracted <= 0) {
                            continue;
                        }
                        var fluidItem = fluidCap.orElseThrow(IllegalStateException::new);
                        int amount = fluidItem.fill(fuzzyFluid.toStack((int) extracted),
                                IFluidHandler.FluidAction.SIMULATE);
                        if (amount > 0) {
                            long actualExtracted = StorageHelper.poweredExtraction(powerSrc, storage, fuzzyFluid,
                                    amount, source, Actionable.MODULATE);
                            if (actualExtracted > 0) {
                                int filled = fluidItem.fill(fuzzyFluid.toStack((int) actualExtracted),
                                        IFluidHandler.FluidAction.EXECUTE);
                                if (filled < actualExtracted) {
                                    StorageHelper.poweredInsert(powerSrc, storage, fuzzyFluid,
                                            actualExtracted - filled, source, Actionable.MODULATE);
                                }
                                if (filled > 0) {
                                    ItemStack updatedContainer = fluidItem.getContainer();
                                    if (itemInInventory.getCount() == 1) {
                                        if (updatedContainer != itemInInventory) {
                                            player.getInventory().setItem(j, updatedContainer);
                                        } else {
                                            player.getInventory().setChanged();
                                        }
                                    } else {
                                        itemInInventory.shrink(1);
                                        if (!updatedContainer.isEmpty()
                                                && !player.getInventory().add(updatedContainer)) {
                                            player.drop(updatedContainer, false);
                                        }
                                        player.getInventory().setChanged();
                                    }
                                    player.containerMenu.broadcastChanges();
                                }
                            }
                        }
                    } else if (filter.what() instanceof AEItemKey filterItem) {
                        if (!itemInInventory.isEmpty()
                                && itemInInventory.getCount() >= itemInInventory.getMaxStackSize()) {
                            continue;
                        }

                        AEItemKey what = itemInInventory.isEmpty() ? null : AEItemKey.of(itemInInventory);
                        if (what != null && !(fuzzyInstalled ? what.fuzzyEquals(filterItem, fuzzyMode)
                                : what.equals(filterItem))) {
                            continue;
                        }

                        AEKey toExportKey;
                        if (what != null) {
                            toExportKey = what;
                        } else if (fuzzyInstalled) {
                            toExportKey = findFirstFuzzy(grid, filterItem, fuzzyMode);
                            if (toExportKey == null && craftingInstalled) {
                                toExportKey = filterItem;
                            }
                        } else {
                            toExportKey = filterItem;
                        }
                        if (!(toExportKey instanceof AEItemKey fuzzyItem)) {
                            continue;
                        }

                        int stackInteractionSize = speedInstalled ? 64 : 1;
                        int maxStackSize = Math.min(fuzzyItem.getMaxStackSize(), playerInventory.getSlotLimit(j));
                        int maxExtract = Math.min(stackInteractionSize, maxStackSize - itemInInventory.getCount());
                        if (maxExtract <= 0) {
                            continue;
                        }

                        ItemStack simulatedRemaining = playerInventory.insertItem(j, fuzzyItem.toStack(maxExtract),
                                true);
                        int canInsert = maxExtract - simulatedRemaining.getCount();
                        if (canInsert <= 0) {
                            continue;
                        }

                        long extracted = StorageHelper.poweredExtraction(powerSrc, storage, fuzzyItem, canInsert,
                                source, Actionable.MODULATE);
                        if (extracted <= 0) {
                            if (craftingInstalled) {
                                tryRequestCraft(stack, grid, level, filterItem, canInsert);
                            }
                            continue;
                        }

                        ItemStack remaining = playerInventory.insertItem(j, fuzzyItem.toStack((int) extracted), false);
                        if (!remaining.isEmpty()) {
                            StorageHelper.poweredInsert(powerSrc, storage, fuzzyItem, remaining.getCount(), source,
                                    Actionable.MODULATE);
                        }
                        if (remaining.getCount() < extracted) {
                            player.containerMenu.broadcastChanges();
                        }
                    }
                }
            }
        }
    }

    private static boolean hasSelectedSlot(int[] selectedInventorySlots) {
        for (int selected : selectedInventorySlots) {
            if (selected >= 1) {
                return true;
            }
        }
        return false;
    }

    private static FuzzyMode parseFuzzyMode(String name) {
        if (name.isEmpty()) {
            return FuzzyMode.IGNORE_ALL;
        }
        for (var mode : FuzzyMode.values()) {
            if (mode.name().equals(name)) {
                return mode;
            }
        }
        return FuzzyMode.IGNORE_ALL;
    }

    private static boolean matchesFluidFilter(ConfigInventory filterConfig, AEFluidKey fluidKey,
            boolean fuzzyInstalled, FuzzyMode fuzzyMode) {
        for (int index = 0; index < filterConfig.size(); index++) {
            GenericStack filter = filterConfig.getStack(index);
            if (filter != null && filter.what() instanceof AEFluidKey filterFluid) {
                if (fuzzyInstalled ? fluidKey.fuzzyEquals(filterFluid, fuzzyMode) : fluidKey.equals(filterFluid)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesFilter(ConfigInventory filterConfig, AEKey what, boolean fuzzyInstalled,
            FuzzyMode fuzzyMode) {
        if (!fuzzyInstalled) {
            for (int index = 0; index < filterConfig.size(); index++) {
                GenericStack filter = filterConfig.getStack(index);
                if (filter != null && what.equals(filter.what())) {
                    return true;
                }
            }
            return false;
        }
        for (var entry : filterConfig.getAvailableStacks().findFuzzy(what, fuzzyMode)) {
            if (what.fuzzyEquals(entry.getKey(), fuzzyMode)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static AEKey findFirstFuzzy(IGrid grid, AEKey filterKey, FuzzyMode fuzzyMode) {
        for (var entry : grid.getStorageService().getCachedInventory().findFuzzy(filterKey, fuzzyMode)) {
            return entry.getKey();
        }
        return null;
    }

    private static boolean isAlreadyCrafting(ICraftingService craftingService, @Nullable CraftState state, AEKey what) {
        if (state != null && state.activeLink != null) {
            if (!state.activeLink.isDone() && !state.activeLink.isCanceled()) {
                return true;
            }
            state.activeLink = null;
        }
        if (craftingService.getRequestedAmount(what) > 0) {
            return true;
        }
        for (var cpu : craftingService.getCpus()) {
            if (!cpu.isBusy()) {
                continue;
            }
            var jobStatus = cpu.getJobStatus();
            if (jobStatus != null && what.equals(jobStatus.crafting().what())) {
                return true;
            }
        }
        return false;
    }

    private static void pollPendingCraft(ItemStack terminalStack, IGrid grid, Level level) {
        CraftState state = CRAFT_STATES.get(terminalStack);
        if (state == null || state.future == null) {
            return;
        }
        if (state.grid != grid) {
            state.future.cancel(false);
            state.future = null;
            state.grid = null;
            state.what = null;
            state.activeLink = null;
            return;
        }
        if (!state.future.isDone()) {
            return;
        }
        Future<ICraftingPlan> doneFuture = state.future;
        AEKey what = state.what;
        state.future = null;
        if (doneFuture.isCancelled() || what == null) {
            return;
        }
        var craftingService = grid.getCraftingService();
        if (isAlreadyCrafting(craftingService, state, what)) {
            return;
        }
        long now = level.getGameTime();
        try {
            ICraftingPlan plan = doneFuture.get();
            if (plan == null || plan.simulation()) {
                state.cooldownUntilTick = now + CRAFT_FAILURE_COOLDOWN_TICKS;
                return;
            }
            var result = craftingService.submitJob(plan, null, null, false, new MachineSource(grid::getPivot));
            if (result.successful()) {
                state.activeLink = result.link();
                state.cooldownUntilTick = now + CRAFT_SUBMIT_COOLDOWN_TICKS;
            } else {
                state.cooldownUntilTick = now + CRAFT_FAILURE_COOLDOWN_TICKS;
            }
        } catch (InterruptedException | ExecutionException ignored) {
            state.cooldownUntilTick = now + CRAFT_FAILURE_COOLDOWN_TICKS;
        }
    }

    private static void tryRequestCraft(ItemStack terminalStack, IGrid grid, Level level, AEKey what, int size) {
        long now = level.getGameTime();
        CraftState state = CRAFT_STATES.get(terminalStack);
        if (state != null) {
            if (state.future != null || now < state.cooldownUntilTick) {
                return;
            }
        }
        var craftingService = grid.getCraftingService();
        if (!craftingService.isCraftable(what) || isAlreadyCrafting(craftingService, state, what)) {
            return;
        }
        if (state == null) {
            state = new CraftState();
            CRAFT_STATES.put(terminalStack, state);
        }
        var src = new MachineSource(grid::getPivot);
        state.grid = grid;
        state.what = what;
        state.future = craftingService.beginCraftingCalculation(level, () -> src, what, size,
                CalculationStrategy.CRAFT_LESS);
    }
}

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
import appeng.api.networking.crafting.ICraftingPlan;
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
import appeng.util.ConfigInventory;

public final class InsertExportCardTicker {

    // 按终端 ItemStack 隔离挂起的合成计划，仅在服务端主线程访问，终端回收时自动释放。
    private static final WeakHashMap<ItemStack, PendingCraft> PENDING_CRAFTS = new WeakHashMap<>();

    private record PendingCraft(IGrid grid, AEKey what, Future<ICraftingPlan> future) {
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

        // 仅在存在输入/输出卡时才解析网络、宿主与范围检查，避免普通无线终端每 tick 产生额外开销。
        IGrid grid = null;
        WirelessTerminalMenuHost host = null;
        boolean resolved = false;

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
            if (selectedInventorySlots.length == 0) {
                continue;
            }

            if (!resolved) {
                resolved = true;
                grid = terminalItem.getLinkedGrid(stack, level, player);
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
            FuzzyMode fuzzyMode = parseFuzzyMode(upgrade.getOrCreateTag().getString("fuzzy_mode"));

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
                pollPendingCraft(stack, grid);
            }

            var storage = grid.getStorageService().getInventory();
            var powerSrc = new ChannelPowerSrc(node, grid.getEnergyService());
            IActionSource source = new PlayerSource(player);
            IItemHandler playerInventory = isExportUpgrade
                    ? player.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).orElse(null)
                    : null;

            for (int j = 0; j < selectedInventorySlots.length; j++) {
                int selected = selectedInventorySlots[j];
                if (selected < 1) {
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

                    // Import Fluids: 仅导入与过滤器中流体类型匹配的流体，并同步容器变化。
                    if (hasFluidFilter) {
                        var fluidCap = itemInInventory.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM);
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
                                            if (updatedContainer != itemInInventory) {
                                                player.getInventory().setItem(j, updatedContainer);
                                                itemInInventory = updatedContainer;
                                            } else {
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

                    var fluidCap = itemInInventory.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM);
                    boolean acceptsFluid = fluidCap.isPresent();
                    AEItemKey what = itemInInventory.isEmpty() ? null : AEItemKey.of(itemInInventory);
                    if (!acceptsFluid && what != null
                            && !(fuzzyInstalled ? what.fuzzyEquals(filter.what(), fuzzyMode)
                                    : what.equals(filter.what()))) {
                        continue;
                    }

                    AEKey toExportKey;
                    if (!acceptsFluid && what != null) {
                        toExportKey = what;
                    } else {
                        toExportKey = fuzzyInstalled ? findFirstFuzzy(grid, filter.what(), fuzzyMode) : filter.what();
                    }
                    if (toExportKey == null) {
                        continue;
                    }

                    if (!acceptsFluid && toExportKey instanceof AEItemKey fuzzyItem) {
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

                        long extracted = StorageHelper.poweredExtraction(powerSrc, storage, toExportKey, canInsert,
                                source, Actionable.MODULATE);
                        if (extracted <= 0) {
                            if (craftingInstalled) {
                                tryRequestCraft(stack, grid, level, filter.what(), canInsert);
                            }
                            continue;
                        }

                        ItemStack remaining = playerInventory.insertItem(j, fuzzyItem.toStack((int) extracted), false);
                        if (!remaining.isEmpty()) {
                            StorageHelper.poweredInsert(powerSrc, storage, toExportKey, remaining.getCount(), source,
                                    Actionable.MODULATE);
                        }
                        if (remaining.getCount() < extracted) {
                            player.containerMenu.broadcastChanges();
                        }
                    } else if (acceptsFluid && toExportKey instanceof AEFluidKey fuzzyFluid) {
                        int stackInteractionSize = speedInstalled ? AEFluidKey.AMOUNT_BUCKET * 64
                                : AEFluidKey.AMOUNT_BUCKET;
                        long extracted = StorageHelper.poweredExtraction(powerSrc, storage, toExportKey,
                                stackInteractionSize, source, Actionable.SIMULATE);
                        if (extracted <= 0) {
                            continue;
                        }
                        var fluidItem = fluidCap.orElseThrow(IllegalStateException::new);
                        int amount = fluidItem.fill(fuzzyFluid.toStack((int) extracted),
                                IFluidHandler.FluidAction.SIMULATE);
                        if (amount > 0) {
                            long actualExtracted = StorageHelper.poweredExtraction(powerSrc, storage, toExportKey,
                                    amount, source, Actionable.MODULATE);
                            if (actualExtracted > 0) {
                                fluidItem.fill(fuzzyFluid.toStack((int) actualExtracted),
                                        IFluidHandler.FluidAction.EXECUTE);
                                ItemStack updatedContainer = fluidItem.getContainer();
                                if (updatedContainer != itemInInventory) {
                                    player.getInventory().setItem(j, updatedContainer);
                                } else {
                                    player.getInventory().setChanged();
                                }
                                player.containerMenu.broadcastChanges();
                            }
                        }
                    }
                }
            }
        }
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
        for (var entry : filterConfig.getAvailableStacks().findFuzzy(what, fuzzyMode)) {
            AEKey key = entry.getKey();
            if (fuzzyInstalled ? what.fuzzyEquals(key, fuzzyMode) : what.equals(key)) {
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

    private static void pollPendingCraft(ItemStack terminalStack, IGrid grid) {
        PendingCraft pending = PENDING_CRAFTS.get(terminalStack);
        if (pending == null) {
            return;
        }
        if (pending.grid() != grid) {
            pending.future().cancel(false);
            PENDING_CRAFTS.remove(terminalStack);
            return;
        }
        if (!pending.future().isDone()) {
            return;
        }
        PENDING_CRAFTS.remove(terminalStack);
        if (pending.future().isCancelled()) {
            return;
        }
        var craftingService = grid.getCraftingService();
        if (craftingService.getRequestedAmount(pending.what()) > 0) {
            return;
        }
        try {
            ICraftingPlan plan = pending.future().get();
            if (plan != null) {
                craftingService.submitJob(plan, null, null, false, new MachineSource(grid::getPivot));
            }
        } catch (InterruptedException | ExecutionException ignored) {
            // 合成计划计算失败时丢弃旧任务，等待后续 tick 按需重新发起。
        }
    }

    private static void tryRequestCraft(ItemStack terminalStack, IGrid grid, Level level, AEKey what, int size) {
        if (PENDING_CRAFTS.containsKey(terminalStack)) {
            return;
        }
        var craftingService = grid.getCraftingService();
        if (!craftingService.isCraftable(what) || craftingService.getRequestedAmount(what) > 0) {
            return;
        }
        var src = new MachineSource(grid::getPivot);
        Future<ICraftingPlan> future = craftingService.beginCraftingCalculation(level, () -> src, what, size,
                CalculationStrategy.CRAFT_LESS);
        PENDING_CRAFTS.put(terminalStack, new PendingCraft(grid, what, future));
    }
}

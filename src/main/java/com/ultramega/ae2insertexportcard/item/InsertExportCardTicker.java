package com.ultramega.ae2insertexportcard.item;

import java.lang.ref.WeakReference;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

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
import appeng.api.stacks.AEKeyObjectMap;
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
    private static final CardConfig[] EMPTY_CARDS = new CardConfig[0];

    // 按终端 ItemStack 隔离卡配置与合成状态（仅在服务端主线程访问）；值不能强引用终端或玩家。
    private static final WeakHashMap<ItemStack, TerminalState> STATES = new WeakHashMap<>();

    // 宿主缓存归属服务端玩家生命周期，在登出、实体替换与停服事件中显式清理，避免反向强引用 STATES 弱键。
    private static final Reference2ObjectOpenHashMap<ServerPlayer, HostCache> HOST_CACHE = new Reference2ObjectOpenHashMap<>();

    private static final class TerminalState {
        final WeakReference<ServerPlayer> owner;
        // AppEngInternalInventory.writeToNBT 每次修改升级栏都会创建新的 ListTag，引用比较即可精确感知变更。
        @Nullable
        ListTag cachedUpgradesTag;
        CardConfig[] cachedCards = EMPTY_CARDS;
        @Nullable
        AEKeyObjectMap<AEKey, CraftState> craftStates;
        @Nullable
        WeakReference<IGrid> linkedGrid;

        TerminalState(ServerPlayer player) {
            owner = new WeakReference<>(player);
        }

        void clearCrafts() {
            if (craftStates != null) {
                for (var state : craftStates.values()) {
                    if (state.future != null) {
                        state.future.cancel(false);
                    }
                }
                craftStates = null;
            }
        }

        boolean bindGrid(IGrid grid) {
            if (linkedGrid != null && linkedGrid.refersTo(grid)) {
                return false;
            }
            clearCrafts();
            linkedGrid = new WeakReference<>(grid);
            return true;
        }

        void detach(ItemStack stack) {
            clearCrafts();
            linkedGrid = null;
            var player = owner.get();
            if (player != null) {
                var cached = HOST_CACHE.get(player);
                if (cached != null && cached.host.getItemStack() == stack) {
                    HOST_CACHE.remove(player);
                }
            }
        }

        void updateCards(ListTag tagList) {
            cachedCards = parseCards(tagList);
            cachedUpgradesTag = tagList;
            if (craftStates == null || cachedCards.length == 0) {
                return;
            }
            // 配置可能改变请求数量。撤回旧计算，仍在输出的物品保留已提交任务和冷却。
            for (var it = craftStates.iterator(); it.hasNext();) {
                var entry = it.next();
                var future = entry.getValue().future;
                if (future != null) {
                    future.cancel(false);
                    it.remove();
                } else if (!exportsWithCrafting(entry.getKey())) {
                    it.remove();
                }
            }
        }

        private boolean exportsWithCrafting(AEKey what) {
            for (var card : cachedCards) {
                if (card.isInsertUpgrade || !card.craftingInstalled) {
                    continue;
                }
                for (int selected : card.selectedInventorySlots) {
                    if (selected > 0 && selected <= card.filterConfig.size()
                            && card.filterConfig.getKey(selected - 1) == what) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static final class HostCache {
        int slotId;
        @Nullable
        ListTag upgradesTag;
        WirelessTerminalMenuHost host;

        HostCache(int slotId, ListTag upgradesTag, WirelessTerminalMenuHost host) {
            this.slotId = slotId;
            this.upgradesTag = upgradesTag;
            this.host = host;
        }
    }

    private static final class CardConfig {
        final boolean isInsertUpgrade;
        final int[] selectedInventorySlots;
        final boolean invertFilter;
        final boolean fuzzyInstalled;
        final boolean speedInstalled;
        final boolean craftingInstalled;
        final FuzzyMode fuzzyMode;
        final ConfigInventory filterConfig;
        final boolean hasFluidFilter;

        CardConfig(boolean isInsertUpgrade, int[] selectedInventorySlots, boolean invertFilter,
                boolean fuzzyInstalled, boolean speedInstalled, boolean craftingInstalled,
                FuzzyMode fuzzyMode, ConfigInventory filterConfig, boolean hasFluidFilter) {
            this.isInsertUpgrade = isInsertUpgrade;
            this.selectedInventorySlots = selectedInventorySlots;
            this.invertFilter = invertFilter;
            this.fuzzyInstalled = fuzzyInstalled;
            this.speedInstalled = speedInstalled;
            this.craftingInstalled = craftingInstalled;
            this.fuzzyMode = fuzzyMode;
            this.filterConfig = filterConfig;
            this.hasFluidFilter = hasFluidFilter;
        }
    }

    private static final class CraftState {
        @Nullable
        Future<ICraftingPlan> future;
        @Nullable
        ICraftingLink activeLink;
        long cooldownUntilTick;

        boolean hasActiveLink() {
            if (activeLink != null && (activeLink.isDone() || activeLink.isCanceled())) {
                activeLink = null;
            }
            return activeLink != null;
        }
    }

    private InsertExportCardTicker() {
    }

    public static void removePlayer(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            HOST_CACHE.remove(serverPlayer);
            for (var it = STATES.values().iterator(); it.hasNext();) {
                var state = it.next();
                if (state.owner.refersTo(serverPlayer)) {
                    state.clearCrafts();
                    it.remove();
                }
            }
        }
    }

    public static void clearHosts() {
        HOST_CACHE.clear();
        for (var state : STATES.values()) {
            state.clearCrafts();
        }
        STATES.clear();
    }

    public static void tick(WirelessTerminalItem terminalItem, ItemStack stack, Level level,
            Entity entity, int slotId) {
        if (level.isClientSide() || !(entity instanceof ServerPlayer player)) {
            return;
        }
        CompoundTag rootTag = stack.getTag();
        if (rootTag == null || !(rootTag.get("upgrades") instanceof ListTag tagList) || tagList.isEmpty()
                || tagList.getElementType() != Tag.TAG_COMPOUND) {
            var removed = STATES.remove(stack);
            if (removed != null) {
                removed.detach(stack);
            }
            return;
        }

        TerminalState state = STATES.get(stack);
        if (state == null || !state.owner.refersTo(player)) {
            if (state != null) {
                state.detach(stack);
            }
            state = new TerminalState(player);
            STATES.put(stack, state);
        }
        if (state.cachedUpgradesTag != tagList) {
            state.updateCards(tagList);
            if (state.cachedCards.length == 0) {
                state.detach(stack);
            }
        }
        CardConfig[] cards = state.cachedCards;
        if (cards.length == 0) {
            return;
        }
        if (terminalItem.getAECurrentPower(stack) <= 0) {
            state.detach(stack);
            return;
        }
        IGrid grid = terminalItem.getLinkedGrid(stack, level, null);
        if (grid == null || grid.getStorageService() == null) {
            state.detach(stack);
            return;
        }

        boolean gridChanged = state.bindGrid(grid);
        HostCache hostCache = HOST_CACHE.get(player);
        WirelessTerminalMenuHost host;
        if (!gridChanged && hostCache != null && hostCache.slotId == slotId && hostCache.upgradesTag == tagList
                && hostCache.host.getItemStack() == stack) {
            host = hostCache.host;
        } else {
            if (!(terminalItem.getMenuHost(player, slotId, stack,
                    null) instanceof WirelessTerminalMenuHost menuHost)) {
                HOST_CACHE.remove(player);
                state.clearCrafts();
                return;
            }
            host = menuHost;
            if (hostCache == null) {
                HOST_CACHE.put(player, new HostCache(slotId, tagList, menuHost));
            } else {
                hostCache.slotId = slotId;
                hostCache.upgradesTag = tagList;
                hostCache.host = menuHost;
            }
        }
        if (!host.rangeCheck()) {
            state.clearCrafts();
            return;
        }

        var node = host.getActionableNode();
        if (node == null) {
            state.clearCrafts();
            return;
        }

        var storage = grid.getStorageService().getInventory();
        var powerSrc = new ChannelPowerSrc(node, grid.getEnergyService());
        IActionSource source = new PlayerSource(player);
        AEBaseMenu openAeMenu = player.containerMenu instanceof AEBaseMenu m ? m : null;
        IItemHandler playerInventory = null;
        boolean craftPolled = false;

        for (CardConfig card : cards) {
            boolean isInsertUpgrade = card.isInsertUpgrade;
            if (!isInsertUpgrade) {
                if (card.craftingInstalled && !craftPolled) {
                    craftPolled = true;
                    pollPendingCrafts(state, grid, level);
                }
                if (playerInventory == null) {
                    playerInventory = player.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).orElse(null);
                    if (playerInventory == null) {
                        continue;
                    }
                }
            }

            int[] selectedInventorySlots = card.selectedInventorySlots;
            ConfigInventory filterConfig = card.filterConfig;
            boolean invertFilter = card.invertFilter;
            boolean fuzzyInstalled = card.fuzzyInstalled;
            boolean speedInstalled = card.speedInstalled;
            boolean craftingInstalled = card.craftingInstalled;
            FuzzyMode fuzzyMode = card.fuzzyMode;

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

                    // Import Fluids: 先探测流体能力再拆单容器，避免对普通堆叠物品无条件 copyWithCount(1)。
                    if (card.hasFluidFilter
                            && itemInInventory.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).isPresent()) {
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
                } else {
                    int filterIndex = selected - 1;
                    if (filterIndex >= filterConfig.size()) {
                        continue;
                    }
                    GenericStack filter = filterConfig.getStack(filterIndex);
                    if (filter == null) {
                        continue;
                    }

                    if (filter.what() instanceof AEFluidKey filterFluid) {
                        if (itemInInventory.isEmpty()
                                || !itemInInventory.getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM).isPresent()) {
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
                                tryRequestCraft(state, grid, level, filterItem, canInsert);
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

    private static CardConfig[] parseCards(ListTag tagList) {
        ObjectArrayList<CardConfig> result = null;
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

            ItemStack upgrade = ItemStack.of(entry);
            IUpgradeInventory upgrades = UpgradeInventories.forItem(upgrade, 3, null);
            boolean invertFilter = upgrades.isInstalled(AEItems.INVERTER_CARD);
            boolean fuzzyInstalled = upgrades.isInstalled(AEItems.FUZZY_CARD);
            boolean speedInstalled = upgrades.isInstalled(AEItems.SPEED_CARD);
            boolean craftingInstalled = upgrades.isInstalled(AEItems.CRAFTING_CARD);
            FuzzyMode fuzzyMode = parseFuzzyMode(cardTag.getString("fuzzy_mode"));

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
            }

            if (result == null) {
                result = new ObjectArrayList<>(2);
            }
            result.add(new CardConfig(isInsertUpgrade, selectedInventorySlots, invertFilter,
                    fuzzyInstalled, speedInstalled, craftingInstalled, fuzzyMode, filterConfig, hasFluidFilter));
        }
        return result == null ? EMPTY_CARDS : result.toArray(new CardConfig[0]);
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

    private static boolean isAlreadyCrafting(ICraftingService craftingService, AEKey what) {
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

    private static void pollPendingCrafts(TerminalState terminalState, IGrid grid, Level level) {
        var craftStates = terminalState.craftStates;
        if (craftStates == null || craftStates.isEmpty()) {
            return;
        }
        var craftingService = grid.getCraftingService();
        long now = level.getGameTime();
        for (var it = craftStates.iterator(); it.hasNext();) {
            var entry = it.next();
            AEKey what = entry.getKey();
            CraftState state = entry.getValue();
            if (state.future == null) {
                if (!state.hasActiveLink() && now >= state.cooldownUntilTick) {
                    it.remove();
                }
                continue;
            }
            if (!state.future.isDone()) {
                continue;
            }
            Future<ICraftingPlan> doneFuture = state.future;
            state.future = null;
            if (doneFuture.isCancelled() || isAlreadyCrafting(craftingService, what)) {
                it.remove();
                continue;
            }
            try {
                ICraftingPlan plan = doneFuture.get();
                if (plan == null || plan.simulation()) {
                    state.cooldownUntilTick = now + CRAFT_FAILURE_COOLDOWN_TICKS;
                    continue;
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
    }

    private static void tryRequestCraft(TerminalState terminalState, IGrid grid, Level level, AEKey what, int size) {
        long now = level.getGameTime();
        var craftStates = terminalState.craftStates;
        CraftState state = craftStates != null ? craftStates.get(what) : null;
        if (state != null && (state.future != null || now < state.cooldownUntilTick || state.hasActiveLink())) {
            return;
        }
        var craftingService = grid.getCraftingService();
        if (!craftingService.isCraftable(what) || isAlreadyCrafting(craftingService, what)) {
            return;
        }
        if (craftStates == null) {
            craftStates = new AEKeyObjectMap<>(4);
            terminalState.craftStates = craftStates;
        }
        if (state == null) {
            state = new CraftState();
            craftStates.put(what, state);
        }
        var src = new MachineSource(grid::getPivot);
        state.future = craftingService.beginCraftingCalculation(level, () -> src, what, size,
                CalculationStrategy.CRAFT_LESS);
    }
}

/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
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

package appeng.menu.implementations;

import org.jetbrains.annotations.Nullable;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import appeng.api.config.Settings;
import appeng.api.config.ShowPatternProviders;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.util.IConfigurableObject;
import appeng.client.gui.me.patternaccess.PatternAccessTermScreen;
import appeng.core.AELog;
import appeng.core.definitions.AEBlocks;
import appeng.core.sync.packets.ClearPatternAccessTerminalPacket;
import appeng.core.sync.packets.PatternAccessTerminalPacket;
import appeng.crafting.pattern.CraftingPatternItem;
import appeng.helpers.InventoryAction;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.menu.AEBaseMenu;
import appeng.menu.guisync.GuiSync;
import appeng.parts.reporting.PatternAccessTerminalPart;
import appeng.util.inv.AppEngInternalInventory;
import appeng.util.inv.FilteredInternalInventory;
import appeng.util.inv.filter.IAEItemFilter;

import com.gto.ae.api.config.ExtendedSettings;
import com.gto.ae.menu.ShowMolecularAssembler;

/**
 * @see PatternAccessTermScreen
 */
public class PatternAccessTermMenu extends AEBaseMenu {

    private static final String ACTION_BATCH_MOVE = "gto_batch_move";
    private static final int MAX_BATCH_MOVE_COUNT = 256;

    private static final ResourceLocation EX_ASSEMBLER_ID = new ResourceLocation("expatternprovider",
            "ex_molecular_assembler");

    private final IConfigurableObject host;
    @GuiSync(1)
    public ShowPatternProviders showPatternProviders = ShowPatternProviders.VISIBLE;

    @GuiSync(2)
    public ShowMolecularAssembler gtolib$showMolecularAssembler;

    public ShowMolecularAssembler gtolib$lastShownMolecularAssembler;

    private ShowPatternProviders lastShownProviders = showPatternProviders;

    public ShowPatternProviders getShownProviders() {
        return showPatternProviders;
    }

    public static final MenuType<PatternAccessTermMenu> TYPE = MenuTypeBuilder
            .create(PatternAccessTermMenu::new, PatternAccessTerminalPart.class)
            .build("patternaccessterminal");

    /**
     * this stuff is all server side.
     */

    // We use this serial number to uniquely identify all inventories we send to the client
    // It is used in packets sent by the client to interact with these inventories
    private static long inventorySerial = Long.MIN_VALUE;
    private final Reference2ObjectOpenHashMap<PatternContainer, ContainerTracker> diList = new Reference2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<ContainerTracker> byId = new Long2ObjectOpenHashMap<>();
    /**
     * Tracks hosts that were visible before, even if they no longer match the filter. For
     * {@link ShowPatternProviders#NOT_FULL}.
     */
    private final ReferenceOpenHashSet<PatternContainer> pinnedHosts = new ReferenceOpenHashSet<>();

    protected boolean updatePatterns = true;
    private boolean broadcastPattern = true;
    private int patternSyncTicker = 0;

    public PatternAccessTermMenu(int id, Inventory ip, PatternAccessTerminalPart anchor) {
        this(TYPE, id, ip, anchor, true);
    }

    public PatternAccessTermMenu(MenuType<?> menuType, int id, Inventory ip, IConfigurableObject host,
            boolean bindInventory) {
        super(menuType, id, ip, host);
        this.host = host;
        if (bindInventory) {
            this.createPlayerInventorySlots(ip);
        }
        gtolib$showMolecularAssembler = ShowMolecularAssembler.ALL;
        registerClientAction(ACTION_BATCH_MOVE, String.class, this::handleBatchMove);
    }

    public void batchMovePatterns(long targetInventoryId, long[] srcInventoryIds, int[] srcSlots) {
        if (srcInventoryIds.length == 0 || srcInventoryIds.length != srcSlots.length) {
            return;
        }
        int count = Math.min(srcInventoryIds.length, MAX_BATCH_MOVE_COUNT);
        var sb = new StringBuilder(count * 16 + 24);
        sb.append(targetInventoryId).append(';');
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(srcInventoryIds[i]).append(':').append(srcSlots[i]);
        }
        sendClientAction(ACTION_BATCH_MOVE, sb.toString());
    }

    private void handleBatchMove(String payload) {
        if (isClientSide() || payload == null || payload.isEmpty()) {
            return;
        }
        int sep = payload.indexOf(';');
        if (sep <= 0 || sep >= payload.length() - 1) {
            return;
        }
        final long targetId;
        try {
            targetId = Long.parseLong(payload.substring(0, sep));
        } catch (NumberFormatException ignored) {
            return;
        }
        var target = this.byId.get(targetId);
        var grid = getGrid();
        if (target == null || grid == null || target.container.getGrid() != grid || !isVisible(target.container)) {
            return;
        }
        var level = getPlayer().level();

        var srcTrackers = new ObjectArrayList<ContainerTracker>();
        var srcSlots = new IntArrayList();
        var srcStacks = new ObjectArrayList<ItemStack>();
        var seenSourceKeys = new LongArrayList();

        int cursor = sep + 1;
        int len = payload.length();
        while (cursor < len && srcSlots.size() < MAX_BATCH_MOVE_COUNT) {
            int comma = payload.indexOf(',', cursor);
            int end = comma == -1 ? len : comma;
            int colon = payload.indexOf(':', cursor);
            if (colon > cursor && colon < end - 1) {
                try {
                    long srcId = Long.parseLong(payload.substring(cursor, colon));
                    int slot = Integer.parseInt(payload.substring(colon + 1, end));
                    if (srcId != targetId && slot >= 0) {
                        var src = this.byId.get(srcId);
                        if (src != null && src.container.getGrid() == grid && isVisible(src.container)
                                && slot < src.server.size()) {
                            long dedupKey = (srcId << 16) ^ (slot & 0xFFFFL);
                            boolean duplicate = false;
                            for (int i = 0; i < seenSourceKeys.size(); i++) {
                                if (seenSourceKeys.getLong(i) == dedupKey
                                        && srcTrackers.get(i) == src && srcSlots.getInt(i) == slot) {
                                    duplicate = true;
                                    break;
                                }
                            }
                            if (!duplicate) {
                                var stack = src.server.getStackInSlot(slot);
                                if (!stack.isEmpty() && stack.getCount() == 1
                                        && PatternDetailsHelper.isEncodedPattern(stack)
                                        && PatternDetailsHelper.decodePattern(stack, level, false) != null) {
                                    seenSourceKeys.add(dedupKey);
                                    srcTrackers.add(src);
                                    srcSlots.add(slot);
                                    srcStacks.add(stack.copy());
                                }
                            }
                        }
                    }
                } catch (NumberFormatException ignored) {
                    return;
                }
            }
            if (comma == -1) {
                break;
            }
            cursor = comma + 1;
        }

        int moveCount = srcSlots.size();
        if (moveCount == 0) {
            return;
        }

        // Pre-reserve target empty slots before mutating any inventory.
        var targetInv = target.server;
        var filter = new PatternSlotFilter();
        var reservedTargetSlots = new IntArrayList(moveCount);
        int targetSize = targetInv.size();
        int searchFrom = 0;
        for (int i = 0; i < moveCount; i++) {
            var stack = srcStacks.get(i);
            int foundSlot = -1;
            for (int s = searchFrom; s < targetSize; s++) {
                if (targetInv.getStackInSlot(s).isEmpty() && filter.allowInsert(targetInv, s, stack)
                        && targetInv.insertItem(s, stack, true).isEmpty()) {
                    foundSlot = s;
                    searchFrom = s + 1;
                    break;
                }
            }
            if (foundSlot < 0) {
                // Not enough space in target container: abort entire batch cleanly.
                return;
            }
            reservedTargetSlots.add(foundSlot);
        }

        // Snapshot target slots so any unexpected failure rolls back atomically.
        var targetSnapshots = new ItemStack[moveCount];
        for (int i = 0; i < moveCount; i++) {
            targetSnapshots[i] = targetInv.getStackInSlot(reservedTargetSlots.getInt(i)).copy();
        }

        int writtenTargets = 0;
        int clearedSources = 0;
        try {
            for (int i = 0; i < moveCount; i++) {
                int dstSlot = reservedTargetSlots.getInt(i);
                var remainder = targetInv.insertItem(dstSlot, srcStacks.get(i).copy(), false);
                if (!remainder.isEmpty()) {
                    throw new IllegalStateException("Target rejected pre-validated pattern at slot " + dstSlot);
                }
                writtenTargets++;
            }
            for (int i = 0; i < moveCount; i++) {
                srcTrackers.get(i).server.setItemDirect(srcSlots.getInt(i), ItemStack.EMPTY);
                clearedSources++;
            }
        } catch (Throwable t) {
            int rollbackTargets = Math.min(writtenTargets + 1, moveCount);
            for (int i = 0; i < rollbackTargets; i++) {
                targetInv.setItemDirect(reservedTargetSlots.getInt(i), targetSnapshots[i]);
            }
            int rollbackSources = writtenTargets < moveCount ? 0 : Math.min(clearedSources + 1, moveCount);
            for (int i = 0; i < rollbackSources; i++) {
                srcTrackers.get(i).server.setItemDirect(srcSlots.getInt(i), srcStacks.get(i));
            }
            AELog.warn("Rolled back batch pattern move to container %s", target.container);
            AELog.warn(t);
            return;
        }

        updatePatterns = true;
        broadcastPatternChange();
    }

    @Override
    public void broadcastChanges() {
        if (isClientSide()) {
            return;
        }

        showPatternProviders = this.host.getConfigManager().getSetting(Settings.TERMINAL_SHOW_PATTERN_PROVIDERS);
        gtolib$showMolecularAssembler = this.host.getConfigManager()
                .getSetting(ExtendedSettings.TERMINAL_SHOW_MOLECULAR_ASSEMBLERS);

        super.broadcastChanges();

        if (showPatternProviders != ShowPatternProviders.NOT_FULL) {
            this.pinnedHosts.clear();
        }

        if (!updatePatterns && showPatternProviders != lastShownProviders) {
            updatePatterns = true;
            lastShownProviders = showPatternProviders;
        }

        if (gtolib$lastShownMolecularAssembler != gtolib$showMolecularAssembler) {
            gtolib$lastShownMolecularAssembler = gtolib$showMolecularAssembler;
            updatePatterns = true;
        }

        if (!updatePatterns && ++patternSyncTicker >= 10) {
            patternSyncTicker = 0;
            updatePatterns = true;
        }

        broadcastPatternChange();
    }

    @SuppressWarnings("unchecked")
    protected void broadcastPatternChange() {
        if (broadcastPattern && getPlayer() instanceof ServerPlayer serverPlayer) {
            broadcastPattern = false;
            serverPlayer.server.tell(new TickTask(0, () -> {
                broadcastPattern = true;
                if (updatePatterns) {
                    updatePatterns = false;
                    IGrid grid = getGrid();

                    var state = new VisitorState();
                    if (grid != null) {
                        for (var machineClass : grid.getMachineClasses()) {
                            if (PatternContainer.class.isAssignableFrom(machineClass)) {
                                visitPatternProviderHosts(grid, (Class<? extends PatternContainer>) machineClass,
                                        state);
                            }
                        }

                        // Ensure we don't keep references to removed hosts
                        pinnedHosts.removeIf(host -> host.getGrid() != grid);
                    } else {
                        pinnedHosts.clear();
                    }

                    if (state.total != this.diList.size() || state.forceFullUpdate) {
                        sendFullUpdate(grid);
                    } else {
                        sendIncrementalUpdate();
                    }
                }
            }));
        }
    }

    @Nullable
    private IGrid getGrid() {
        IActionHost host = this.getActionHost();
        if (host != null) {
            final IGridNode agn = host.getActionableNode();
            if (agn != null && agn.isActive()) {
                return agn.getGrid();
            }
        }
        return null;
    }

    public static class VisitorState {
        // Total number of pattern provider hosts found
        int total;
        // Set to true if any visited machines were missing from diList, or had a different name
        boolean forceFullUpdate;
    }

    private boolean isFull(PatternContainer logic) {
        for (int i = 0; i < logic.getTerminalPatternInventory().size(); i++) {
            if (logic.getTerminalPatternInventory().getStackInSlot(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean isVisible(PatternContainer container) {
        boolean isVisible = container.isVisibleInTerminal();

        return switch (getShownProviders()) {
            case VISIBLE -> isVisible;
            case NOT_FULL -> isVisible && (pinnedHosts.contains(container) || !isFull(container));
            case ALL -> true;
        } && gtolib$isMolecularAssembler(container);
    }

    private <T extends PatternContainer> void visitPatternProviderHosts(IGrid grid, Class<T> machineClass,
            VisitorState state) {
        for (var container : grid.getActiveMachines(machineClass)) {
            if (!isVisible(container)) {
                continue;
            }

            if (getShownProviders() == ShowPatternProviders.NOT_FULL) {
                pinnedHosts.add(container);
            }

            var t = this.diList.get(container);
            if (t == null || !t.group.equals(container.getTerminalGroup())) {
                state.forceFullUpdate = true;
            }

            state.total++;
        }
    }

    @Override
    public void doAction(ServerPlayer player, InventoryAction action, int slot, long id) {
        final ContainerTracker inv = this.byId.get(id);
        if (inv == null) {
            // Can occur if the client sent an interaction packet right before an inventory got removed
            return;
        }
        IGrid grid = getGrid();
        if (grid == null || inv.container.getGrid() != grid || !isVisible(inv.container)) {
            updatePatterns = true;
            broadcastPatternChange();
            return;
        }
        if (slot < 0 || slot >= inv.server.size()) {
            // Client refers to an invalid slot. This should NOT happen
            AELog.warn("Client refers to invalid slot %d of inventory %s", slot, inv.container);
            return;
        }

        final ItemStack is = inv.server.getStackInSlot(slot);

        var patternSlot = new FilteredInternalInventory(inv.server.getSlotInv(slot), new PatternSlotFilter());

        var carried = getCarried();
        switch (action) {
            case PICKUP_OR_SET_DOWN -> {
                if (!carried.isEmpty()) {
                    ItemStack inSlot = patternSlot.getStackInSlot(0);
                    if (inSlot.isEmpty()) {
                        setCarried(patternSlot.addItems(carried));
                    } else {
                        inSlot = inSlot.copy();
                        final ItemStack inHand = carried.copy();

                        patternSlot.setItemDirect(0, ItemStack.EMPTY);
                        setCarried(ItemStack.EMPTY);

                        setCarried(patternSlot.addItems(inHand.copy()));

                        if (getCarried().isEmpty()) {
                            setCarried(inSlot);
                        } else {
                            setCarried(inHand);
                            patternSlot.setItemDirect(0, inSlot);
                        }
                    }
                } else {
                    setCarried(patternSlot.getStackInSlot(0));
                    patternSlot.setItemDirect(0, ItemStack.EMPTY);
                }
                updatePatterns = true;
                broadcastPatternChange();
            }
            case SPLIT_OR_PLACE_SINGLE -> {
                if (!carried.isEmpty()) {
                    ItemStack extra = carried.split(1);
                    if (!extra.isEmpty()) {
                        extra = patternSlot.addItems(extra);
                    }
                    if (!extra.isEmpty()) {
                        carried.grow(extra.getCount());
                    }
                } else if (!is.isEmpty()) {
                    setCarried(patternSlot.extractItem(0, (is.getCount() + 1) / 2, false));
                }
                updatePatterns = true;
                broadcastPatternChange();
            }
            case SHIFT_CLICK -> {
                var stack = patternSlot.getStackInSlot(0).copy();
                if (!player.getInventory().add(stack)) {
                    patternSlot.setItemDirect(0, stack);
                } else {
                    patternSlot.setItemDirect(0, ItemStack.EMPTY);
                }
                updatePatterns = true;
                broadcastPatternChange();
            }
            case MOVE_REGION -> {
                for (int x = 0; x < inv.server.size(); x++) {
                    var stack = inv.server.getStackInSlot(x);
                    if (stack.isEmpty()) {
                        continue;
                    }
                    var toMove = stack.copy();
                    if (!player.getInventory().add(toMove)) {
                        inv.server.setItemDirect(x, toMove);
                    } else {
                        inv.server.setItemDirect(x, ItemStack.EMPTY);
                    }
                }
                updatePatterns = true;
                broadcastPatternChange();
            }
            case CREATIVE_DUPLICATE -> {
                if (player.getAbilities().instabuild && carried.isEmpty()) {
                    setCarried(is.isEmpty() ? ItemStack.EMPTY : is.copy());
                }
            }
        }
    }

    private void sendFullUpdate(@Nullable IGrid grid) {
        this.byId.clear();
        this.diList.clear();

        sendPacketToClient(new ClearPatternAccessTerminalPacket());

        if (grid == null) {
            return;
        }

        for (var machineClass : grid.getMachineClasses()) {
            var containerClass = tryCastMachineToContainer(machineClass);
            if (containerClass == null) {
                continue;
            }

            for (var container : grid.getActiveMachines(containerClass)) {
                if (isVisible(container)) {
                    this.diList.put(container, new ContainerTracker(container,
                            container.getTerminalPatternInventory(),
                            container.getTerminalGroup()));
                }
            }
        }

        for (var inv : this.diList.values()) {
            this.byId.put(inv.serverId, inv);
            sendPacketToClient(inv.createFullPacket());
        }
    }

    private void sendIncrementalUpdate() {
        for (var inv : this.diList.values()) {
            var packet = inv.createUpdatePacket();
            if (packet != null) {
                sendPacketToClient(packet);
            }
        }
    }

    private static class ContainerTracker {

        private final PatternContainer container;
        private final long sortBy;
        private final long serverId = inventorySerial++;
        private final PatternContainerGroup group;
        // This is used to track the inventory contents we sent to the client for change detection
        private final InternalInventory client;
        // This is a reference to the real inventory used by this machine
        private final InternalInventory server;
        private final ItemStack[] seen;

        public ContainerTracker(PatternContainer container, InternalInventory patterns, PatternContainerGroup group) {
            this.container = container;
            this.server = patterns;
            this.client = new AppEngInternalInventory(this.server.size());
            this.seen = new ItemStack[this.server.size()];
            this.group = group;
            this.sortBy = container.getTerminalSortOrder();
        }

        public PatternAccessTerminalPacket createFullPacket() {
            var slots = new Int2ObjectArrayMap<ItemStack>(server.size());
            for (int i = 0; i < server.size(); i++) {
                var stack = server.getStackInSlot(i);
                seen[i] = stack;
                if (!stack.isEmpty()) {
                    slots.put(i, stack);
                    client.setItemDirect(i, stack.copy());
                }
            }

            return PatternAccessTerminalPacket.fullUpdate(
                    serverId,
                    server.size(),
                    sortBy,
                    group,
                    slots);
        }

        @Nullable
        public PatternAccessTerminalPacket createUpdatePacket() {
            var changedSlots = detectChangedSlots();
            if (changedSlots == null) {
                return null;
            }

            var slots = new Int2ObjectArrayMap<ItemStack>(changedSlots.size());
            for (int i = 0; i < changedSlots.size(); i++) {
                var slot = changedSlots.getInt(i);
                var stack = server.getStackInSlot(slot);
                seen[slot] = stack;
                // "update" client side.
                client.setItemDirect(slot, stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
                slots.put(slot, stack);
            }

            return PatternAccessTerminalPacket.incrementalUpdate(
                    serverId,
                    slots);
        }

        @Nullable
        private IntList detectChangedSlots() {
            IntList changedSlots = null;
            int size = Math.min(server.size(), seen.length);
            for (int x = 0; x < size; x++) {
                var stack = server.getStackInSlot(x);
                var known = client.getStackInSlot(x);
                if (stack == seen[x] && stack.getCount() == known.getCount()) {
                    continue;
                }
                if (isDifferent(stack, known)) {
                    if (changedSlots == null) {
                        changedSlots = new IntArrayList();
                    }
                    changedSlots.add(x);
                } else {
                    seen[x] = stack;
                }
            }
            return changedSlots;
        }

        private static boolean isDifferent(ItemStack a, ItemStack b) {
            if (a.isEmpty() && b.isEmpty())
                return false;
            if (a.isEmpty() || b.isEmpty())
                return true;
            return !ItemStack.matches(a, b);
        }
    }

    private static class PatternSlotFilter implements IAEItemFilter {
        @Override
        public boolean allowExtract(InternalInventory inv, int slot, int amount) {
            return true;
        }

        @Override
        public boolean allowInsert(InternalInventory inv, int slot, ItemStack stack) {
            return !stack.isEmpty() && PatternDetailsHelper.isEncodedPattern(stack);
        }
    }

    private static Class<? extends PatternContainer> tryCastMachineToContainer(Class<?> machineClass) {
        if (PatternContainer.class.isAssignableFrom(machineClass)) {
            return machineClass.asSubclass(PatternContainer.class);
        }
        return null;
    }

    private static boolean gtolib$isCraftingContainer(PatternContainer container) {
        InternalInventory inventory = container.getTerminalPatternInventory();
        if (!inventory.isEmpty()) {
            for (int j = 0; j < inventory.size(); j++) {
                ItemStack item = inventory.getStackInSlot(j);
                if (!item.isEmpty()) {
                    return item.getItem() instanceof CraftingPatternItem;
                }
            }
        }
        if (container.getTerminalGroup().icon() != null) {
            var item = container.getTerminalGroup().icon().getItem();
            return item == AEBlocks.MOLECULAR_ASSEMBLER.asItem().asItem() ||
                    EX_ASSEMBLER_ID.equals(ForgeRegistries.ITEMS.getKey(item));
        }
        return false;
    }

    private boolean gtolib$isMolecularAssembler(PatternContainer container) {
        return switch (gtolib$showMolecularAssembler) {
            case ONLY_MOLECULAR_ASSEMBLER -> gtolib$isCraftingContainer(container);
            case EXPECT_MOLECULAR_ASSEMBLER -> !gtolib$isCraftingContainer(container);
            default -> true;
        };
    }
}

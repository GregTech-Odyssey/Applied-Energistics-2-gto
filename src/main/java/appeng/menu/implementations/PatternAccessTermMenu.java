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

import net.minecraft.network.chat.Component;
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
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeySet;
import appeng.api.util.IConfigurableObject;
import appeng.client.gui.me.patternaccess.PatternAccessTermScreen;
import appeng.core.AELog;
import appeng.core.definitions.AEBlocks;
import appeng.core.sync.packets.ClearPatternAccessTerminalPacket;
import appeng.core.sync.packets.PatternAccessTerminalPacket;
import appeng.crafting.pattern.CraftingPatternItem;
import appeng.helpers.InventoryAction;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.helpers.patternprovider.PatternContainer.BatchInventory;
import appeng.menu.AEBaseMenu;
import appeng.menu.guisync.GuiSync;
import appeng.parts.reporting.PatternAccessTerminalPart;
import appeng.util.inv.AppEngInternalInventory;
import appeng.util.inv.FilteredInternalInventory;
import appeng.util.inv.filter.IAEItemFilter;

import com.gto.ae.api.config.ExtendedSettings;
import com.gto.ae.core.localization.ExtendedLangs;
import com.gto.ae.menu.ShowMolecularAssembler;

/**
 * @see PatternAccessTermScreen
 */
public class PatternAccessTermMenu extends AEBaseMenu {

    private static final String ACTION_BATCH_MOVE = "gto_batch_move";
    public static final int MAX_BATCH_MOVE_COUNT = 256;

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

    public void batchMovePatterns(long targetInventoryId, long[] srcInventoryIds, int[] srcSlots, int[] revisions) {
        if (srcInventoryIds.length == 0 || srcInventoryIds.length != srcSlots.length
                || revisions.length != srcSlots.length) {
            return;
        }
        int count = srcInventoryIds.length;
        if (count > MAX_BATCH_MOVE_COUNT)
            return;
        var sb = new StringBuilder(count * 16 + 24);
        sb.append(targetInventoryId).append(';');
        int headerLength = sb.length();
        for (int i = 0; i < count; i++) {
            if (srcInventoryIds[i] == targetInventoryId)
                continue;
            if (sb.length() > headerLength) {
                sb.append(',');
            }
            sb.append(srcInventoryIds[i]).append(':').append(srcSlots[i]).append(':').append(revisions[i]);
        }
        if (sb.length() > headerLength)
            sendClientAction(ACTION_BATCH_MOVE, sb.toString());
    }

    private static boolean restoreSlot(InternalInventory inventory, int slot, ItemStack expected, ItemStack stack,
            PatternContainer container) {
        var current = inventory.getStackInSlot(slot);
        if (ItemStack.matches(current, stack))
            return true;
        if (!ItemStack.matches(current, expected)) {
            AELog.warn("Skipping changed slot %d in container %s during pattern rollback", slot, container);
            return false;
        }
        try {
            if (inventory instanceof BatchInventory batch) {
                batch.stagePattern(slot, stack.copy());
            } else {
                inventory.setItemDirect(slot, stack.copy());
            }
        } catch (RuntimeException failure) {
            AELog.warn("Failed to restore slot %d in container %s with stack %s", slot, container, stack);
            AELog.warn(failure);
        }
        // A callback may normalize a restored pattern. Never refund another copy if the slot was filled.
        return inventory.getStackInSlot(slot).isEmpty() == stack.isEmpty();
    }

    private static void commitPattern(ContainerTracker tracker, int slot) {
        if (tracker.server instanceof BatchInventory batch) {
            try {
                batch.commitPattern(slot);
            } catch (RuntimeException failure) {
                AELog.warn("Failed to commit pattern slot %d in container %s", slot, tracker.container);
                AELog.warn(failure);
            }
        }
    }

    private void rejectBatchMove() {
        var message = ExtendedLangs.PatternBatchMoveRejected;
        getPlayer().displayClientMessage(
                Component.translatableWithFallback(message.getTranslationKey(), message.getEnglishText()), false);
    }

    private void handleBatchMove(String payload) {
        if (isClientSide() || !isValidMenu() || payload == null || payload.isEmpty()) {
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
            rejectBatchMove();
            return;
        }
        var level = getPlayer().level();
        var outputs = target.server instanceof BatchInventory batch && batch.requiresDistinctOutputs()
                ? new AEKeySet<AEKey>()
                : null;

        var srcTrackers = new ObjectArrayList<ContainerTracker>();
        var srcSlots = new IntArrayList();
        var srcStacks = new ObjectArrayList<ItemStack>();
        int cursor = sep + 1;
        while (true) {
            if (srcSlots.size() == MAX_BATCH_MOVE_COUNT) {
                rejectBatchMove();
                return;
            }
            int comma = payload.indexOf(',', cursor);
            int end = comma == -1 ? payload.length() : comma;
            int colon = payload.indexOf(':', cursor);
            if (colon <= cursor || colon >= end - 1)
                return;
            int revisionSep = payload.indexOf(':', colon + 1);
            if (revisionSep < 0 || revisionSep >= end) {
                rejectBatchMove();
                return;
            }
            if (revisionSep <= colon + 1 || revisionSep >= end - 1)
                return;
            final int revision;
            final long srcId;
            final int slot;
            try {
                srcId = Long.parseLong(payload, cursor, colon, 10);
                slot = Integer.parseInt(payload, colon + 1, revisionSep, 10);
                revision = Integer.parseInt(payload, revisionSep + 1, end, 10);
            } catch (NumberFormatException ignored) {
                return;
            }
            var src = this.byId.get(srcId);
            if (src == null || src.server == target.server || src.container.getGrid() != grid
                    || !isVisible(src.container) || slot < 0 || slot >= src.server.size()
                    || slot >= src.revisions.length) {
                rejectBatchMove();
                return;
            }
            if (revision == 0 || revision != src.revisions[slot]) {
                rejectBatchMove();
                return;
            }
            for (int i = 0; i < srcSlots.size(); i++) {
                if (srcTrackers.get(i).server == src.server && srcSlots.getInt(i) == slot)
                    return;
            }
            var stack = src.server.getStackInSlot(slot);
            if (!ItemStack.matches(stack, src.client.getStackInSlot(slot))) {
                var packet = src.createUpdatePacket(true);
                if (packet != null)
                    sendPacketToClient(packet);
                rejectBatchMove();
                return;
            }
            if (stack.getCount() != 1 || !PatternDetailsHelper.isEncodedPattern(stack)
                    || !ItemStack.matches(stack, src.server.extractItem(slot, 1, true))) {
                rejectBatchMove();
                return;
            }
            var pattern = PatternDetailsHelper.decodePattern(stack, level, false);
            if (pattern == null || outputs != null && !outputs.add(pattern.getPrimaryOutput().what())) {
                rejectBatchMove();
                return;
            }
            srcTrackers.add(src);
            srcSlots.add(slot);
            srcStacks.add(stack.copy());
            if (comma == -1)
                break;
            cursor = comma + 1;
        }
        int moveCount = srcSlots.size();

        // Pre-reserve target empty slots before mutating any inventory.
        var targetInv = target.server;
        int targetSize = targetInv.size();
        if (moveCount > targetSize) {
            rejectBatchMove();
            return;
        }
        if (outputs != null) {
            for (int slot = 0; slot < targetSize; slot++) {
                var existing = targetInv.getStackInSlot(slot);
                if (existing.isEmpty())
                    continue;
                var pattern = PatternDetailsHelper.decodePattern(existing, level, false);
                if (pattern != null && outputs.containKey(pattern.getPrimaryOutput().what())) {
                    rejectBatchMove();
                    return;
                }
            }
        }
        var targetSlots = new int[moveCount];
        var reserved = new boolean[targetSize];
        int firstCandidate = 0;
        for (int i = 0; i < moveCount; i++) {
            var stack = srcStacks.get(i);
            int foundSlot = -1;
            for (int s = firstCandidate; s < targetSize; s++) {
                if (reserved[s] || !targetInv.getStackInSlot(s).isEmpty()) {
                    if (s == firstCandidate)
                        firstCandidate++;
                    continue;
                }
                // A slot that rejects this pattern may accept a later one.
                if (targetInv.insertItem(s, stack, true).isEmpty()) {
                    foundSlot = s;
                    break;
                }
            }
            if (foundSlot < 0) {
                // Not enough space in target container: abort entire batch cleanly.
                rejectBatchMove();
                return;
            }
            reserved[foundSlot] = true;
            targetSlots[i] = foundSlot;
        }

        boolean success = movePatterns(srcTrackers, srcSlots, srcStacks, target, targetSlots,
                getPlayer().getInventory());
        updatePatterns = true;
        broadcastPatternChange();
        if (!success) {
            rejectBatchMove();
        }
    }

    static boolean movePatterns(ObjectArrayList<ContainerTracker> srcTrackers, IntArrayList srcSlots,
            ObjectArrayList<ItemStack> srcStacks, ContainerTracker target, int[] targetSlots,
            Inventory playerInventory) {
        var targetInv = target.server;
        int moveCount = srcSlots.size();
        int attemptedTargets = 0;
        int attemptedSources = 0;
        try {
            for (int i = 0; i < moveCount; i++) {
                var source = srcTrackers.get(i).server;
                int slot = srcSlots.getInt(i);
                var stack = srcStacks.get(i);
                if (!ItemStack.matches(source.getStackInSlot(slot), stack)) {
                    throw new IllegalStateException("Pattern source changed during move");
                }
                attemptedSources++;
                if (source instanceof BatchInventory batch) {
                    batch.stagePattern(slot, ItemStack.EMPTY);
                } else if (!ItemStack.matches(source.extractItem(slot, 1, false), stack)) {
                    throw new IllegalStateException("Pattern extraction failed");
                }
                if (!source.getStackInSlot(slot).isEmpty()) {
                    throw new IllegalStateException("Pattern source was not cleared");
                }
                int dstSlot = targetSlots[i];
                if (!targetInv.getStackInSlot(dstSlot).isEmpty()) {
                    throw new IllegalStateException("Pattern destination changed during move");
                }
                attemptedTargets++;
                if (targetInv instanceof BatchInventory batch) {
                    batch.stagePattern(dstSlot, stack.copy());
                } else if (!targetInv.insertItem(dstSlot, stack.copy(), false).isEmpty()) {
                    throw new IllegalStateException("Pattern insertion failed");
                }
            }
        } catch (RuntimeException t) {
            for (int i = attemptedSources - 1; i >= 0; i--) {
                var source = srcTrackers.get(i);
                var stack = srcStacks.get(i);
                int dstSlot = targetSlots[i];
                int srcSlot = srcSlots.getInt(i);
                if (i < attemptedTargets) {
                    // The destination may have rewritten the pattern. Only restore after confirming it is empty.
                    if (!restoreSlot(targetInv, dstSlot, stack, ItemStack.EMPTY, target.container))
                        continue;
                } else if (!source.server.getStackInSlot(srcSlot).isEmpty()) {
                    // Extraction may throw before or after clearing the slot. Only undo an actual removal.
                    continue;
                }
                if (!restoreSlot(source.server, srcSlot, ItemStack.EMPTY, stack, source.container)) {
                    playerInventory.placeItemBackInInventory(stack.copy());
                }
            }
            // Only publish changes that survived rollback, after all slots have been restored.
            for (int i = 0; i < attemptedSources; i++) {
                var source = srcTrackers.get(i);
                int slot = srcSlots.getInt(i);
                if (source.server instanceof BatchInventory
                        && !ItemStack.matches(source.server.getStackInSlot(slot), srcStacks.get(i))) {
                    commitPattern(source, slot);
                }
                if (i < attemptedTargets && targetInv instanceof BatchInventory
                        && !targetInv.getStackInSlot(targetSlots[i]).isEmpty()) {
                    commitPattern(target, targetSlots[i]);
                }
            }
            AELog.warn("Failed batch pattern move to container %s", target.container);
            AELog.warn(t);
            return false;
        }

        // Machine callbacks may refund inputs or clear pending output and cannot be rolled back.
        for (int i = 0; i < moveCount; i++) {
            commitPattern(srcTrackers.get(i), srcSlots.getInt(i));
            commitPattern(target, targetSlots[i]);
        }
        return true;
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
            if (t == null || t.server.size() != t.revisions.length || !t.group.equals(container.getTerminalGroup())) {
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

        sendPacketToClient(new ClearPatternAccessTerminalPacket(true));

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
            var packet = inv.createUpdatePacket(false);
            if (packet != null) {
                sendPacketToClient(packet);
            }
        }
    }

    static class ContainerTracker {

        private final PatternContainer container;
        private final long sortBy;
        private final long serverId = inventorySerial++;
        private final PatternContainerGroup group;
        // This is used to track the inventory contents we sent to the client for change detection
        private final InternalInventory client;
        // This is a reference to the real inventory used by this machine
        private final InternalInventory server;
        private final ItemStack[] seen;
        private long inventoryRevision;
        // All slots sent in one packet share a revision. Unchanged slots keep their previous revision.
        private int revision;
        private final int[] revisions;

        public ContainerTracker(PatternContainer container, InternalInventory patterns, PatternContainerGroup group) {
            this.container = container;
            this.server = patterns;
            this.client = new AppEngInternalInventory(this.server.size());
            this.seen = new ItemStack[client.size()];
            this.inventoryRevision = patterns instanceof BatchInventory batch ? batch.getRevision() : 0;
            this.revisions = new int[client.size()];
            this.group = group;
            this.sortBy = container.getTerminalSortOrder();
        }

        private void advanceRevision() {
            if (++revision == 0)
                revision++;
        }

        public PatternAccessTerminalPacket createFullPacket() {
            advanceRevision();
            var slots = new Int2ObjectArrayMap<ItemStack>(server.size());
            for (int i = 0; i < server.size(); i++) {
                var stack = server.getStackInSlot(i);
                seen[i] = stack;
                if (!stack.isEmpty()) {
                    slots.put(i, stack);
                    revisions[i] = revision;
                    client.setItemDirect(i, stack.copy());
                }
            }

            return PatternAccessTerminalPacket.fullUpdate(
                    serverId,
                    server.size(),
                    sortBy,
                    group,
                    slots, revision);
        }

        @Nullable
        public PatternAccessTerminalPacket createUpdatePacket(boolean forceCheck) {
            if (server instanceof BatchInventory batch) {
                long current = batch.getRevision();
                if (!forceCheck && current == inventoryRevision)
                    return null;
                inventoryRevision = current;
                forceCheck = true;
            }
            var changedSlots = detectChangedSlots(forceCheck);
            if (changedSlots == null) {
                return null;
            }

            advanceRevision();
            var slots = new Int2ObjectArrayMap<ItemStack>(changedSlots.size());
            for (int i = 0; i < changedSlots.size(); i++) {
                var slot = changedSlots.getInt(i);
                var stack = server.getStackInSlot(slot);
                seen[slot] = stack;
                revisions[slot] = revision;
                client.setItemDirect(slot, stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
                slots.put(slot, stack);
            }

            return PatternAccessTerminalPacket.incrementalUpdate(
                    serverId,
                    slots, revision);
        }

        @Nullable
        private IntList detectChangedSlots(boolean forceCheck) {
            IntList changedSlots = null;
            int size = Math.min(server.size(), revisions.length);
            for (int x = 0; x < size; x++) {
                var stack = server.getStackInSlot(x);
                var known = client.getStackInSlot(x);
                // Comparing pattern tags is expensive, so periodic updates skip stacks that were not replaced.
                if (!forceCheck && stack == seen[x] && stack.getCount() == known.getCount()) {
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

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

package appeng.menu.me.crafting;

import java.util.UUID;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.config.CpuSelectionMode;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionHost;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyLongMap;
import appeng.api.stacks.KeyCounter;
import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.core.sync.packets.CraftingStatusPacket;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.menu.AEBaseMenu;
import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.menu.me.common.IncrementalUpdateHelper;

import com.gto.ae.core.sync.packets.CraftingTreePacket;
import com.gto.ae.crafting.tree.CraftingTreeDelta;
import com.gto.ae.crafting.tree.CraftingTreeProvider;
import com.gto.ae.crafting.tree.CraftingTreeSnapshot;

/**
 * @see appeng.client.gui.me.crafting.CraftingCPUScreen
 */
public class CraftingCPUMenu extends AEBaseMenu {

    private static final String ACTION_CANCEL_CRAFTING = "cancelCrafting";
    private static final String ACTION_SET_TREE_VIEW = "setTreeView";
    private static final String ACTION_HIGHLIGHT_TREE_TARGET = "highlightTreeTarget";
    private static final int TREE_SYNC_INTERVAL_TICKS = 4;
    private static final int TREE_MACHINE_POLL_TICKS = 10;

    public static final MenuType<CraftingCPUMenu> TYPE = MenuTypeBuilder
            .create(CraftingCPUMenu::new, CraftingBlockEntity.class)
            .withMenuTitle(craftingBlockEntity -> {
                // Use the cluster's custom name instead of the right-clicked block entities one
                CraftingCPUCluster cluster = craftingBlockEntity.getCluster();
                if (cluster != null && cluster.getName() != null) {
                    return cluster.getName();
                }
                return Component.empty();
            })
            .build("craftingcpu");

    private final IncrementalUpdateHelper incrementalUpdateHelper = new IncrementalUpdateHelper();
    private final IGrid grid;
    private CraftingCPUCluster cpu = null;
    private final Consumer<AEKey> cpuChangeListener = incrementalUpdateHelper::addChange;

    private boolean treeViewActive = false;
    private boolean forceTreeFullSync = false;
    private int treeSyncCooldown = 0;
    private int treeMachinePollCooldown = 0;
    @Nullable
    private UUID lastTreeJobId = null;
    private long lastTreeVersion = Long.MIN_VALUE;
    private long[] lastTreeRemaining = new long[0];
    private long[] lastTreeSubmitted = new long[0];
    private AEKey[] lastTreeNodeOutputs = new AEKey[0];
    @SuppressWarnings("unchecked")
    private ObjectArrayList<CraftingTreeSnapshot.MachineChip>[] lastTreeMachines = new ObjectArrayList[0];
    private long[] scratchTreeRemaining = new long[0];
    private long[] scratchTreeSubmitted = new long[0];
    private final AEKeyLongMap<AEKey> lastTreeWaiting = new AEKeyLongMap<>();
    private final AEKeyLongMap<AEKey> scratchTreeWaiting = new AEKeyLongMap<>();

    @GuiSync(0)
    public CpuSelectionMode schedulingMode = CpuSelectionMode.ANY;
    @GuiSync(1)
    public boolean cantStoreItems = false;

    public CraftingCPUMenu(MenuType<?> menuType, int id, Inventory ip, Object te) {
        super(menuType, id, ip, te);
        final IActionHost host = (IActionHost) (te instanceof IActionHost ? te : null);

        if (host != null && host.getActionableNode() != null) {
            this.grid = host.getActionableNode().getGrid();
        } else {
            this.grid = null;
        }

        if (te instanceof CraftingBlockEntity) {
            this.setCPU(((CraftingBlockEntity) te).getCluster());
        }

        if (this.getGrid() == null && isServerSide()) {
            this.setValidMenu(false);
        }

        registerClientAction(ACTION_CANCEL_CRAFTING, this::cancelCrafting);
        registerClientAction(ACTION_SET_TREE_VIEW, Boolean.class, this::setTreeViewActive);
        registerClientAction(ACTION_HIGHLIGHT_TREE_TARGET, String.class, this::handleHighlightTreeTarget);
    }

    protected void setCPU(ICraftingCPU c) {
        if (c == this.cpu) {
            return;
        }

        if (this.cpu != null) {
            this.cpu.craftingLogic.removeListener(cpuChangeListener);
        }

        this.incrementalUpdateHelper.reset();
        this.resetTreeSyncState();

        if (c instanceof CraftingCPUCluster) {
            this.cpu = (CraftingCPUCluster) c;

            // Initially send all items as a full-update to the client when the CPU changes
            var allItems = new KeyCounter();
            cpu.craftingLogic.getAllItems(allItems);
            for (var entry : allItems) {
                incrementalUpdateHelper.addChange(entry.getKey());
            }

            this.cpu.craftingLogic.addListener(cpuChangeListener);
            if (this.treeViewActive) {
                this.forceTreeFullSync = true;
            }
        } else {
            this.cpu = null;
            // Clear the crafting status
            sendPacketToClient(new CraftingStatusPacket(containerId, CraftingStatus.EMPTY));
            if (this.treeViewActive) {
                sendPacketToClient(CraftingTreePacket.empty(containerId));
            }
        }
    }

    public void cancelCrafting() {
        if (isClientSide()) {
            sendClientAction(ACTION_CANCEL_CRAFTING);
        } else {
            if (this.cpu != null) {
                this.cpu.cancelJob();
            }
        }
    }

    public void highlightTreeTarget(GlobalPos pos) {
        var encoded = pos.dimension().location().toString() + "|" + pos.pos().asLong();
        if (isClientSide()) {
            sendClientAction(ACTION_HIGHLIGHT_TREE_TARGET, encoded);
            return;
        }
        handleHighlightTreeTarget(encoded);
    }

    private void handleHighlightTreeTarget(String encoded) {
        if (this.cpu == null || !(getPlayer() instanceof ServerPlayer serverPlayer)) {
            return;
        }
        int sep = encoded.indexOf('|');
        if (sep <= 0 || sep >= encoded.length() - 1) {
            return;
        }
        var dimId = ResourceLocation.tryParse(encoded.substring(0, sep));
        if (dimId == null) {
            return;
        }
        long posLong;
        try {
            posLong = Long.parseLong(encoded.substring(sep + 1));
        } catch (NumberFormatException ignored) {
            return;
        }
        var provider = this.cpu.craftingLogic.getCraftingTreeProvider();
        if (provider != null) {
            provider.highlightPosition(serverPlayer,
                    GlobalPos.of(ResourceKey.create(Registries.DIMENSION, dimId), BlockPos.of(posLong)));
        }
    }

    public void setTreeViewActive(boolean active) {
        if (isClientSide()) {
            this.treeViewActive = active;
            sendClientAction(ACTION_SET_TREE_VIEW, active);
            return;
        }
        if (this.treeViewActive == active) {
            return;
        }
        this.treeViewActive = active;
        this.resetTreeSyncState();
        if (active) {
            this.forceTreeFullSync = true;
        }
    }

    private void resetTreeSyncState() {
        this.forceTreeFullSync = false;
        this.treeSyncCooldown = 0;
        this.treeMachinePollCooldown = 0;
        this.lastTreeJobId = null;
        this.lastTreeVersion = Long.MIN_VALUE;
        this.lastTreeRemaining = new long[0];
        this.lastTreeSubmitted = new long[0];
        this.lastTreeNodeOutputs = new AEKey[0];
        @SuppressWarnings("unchecked")
        ObjectArrayList<CraftingTreeSnapshot.MachineChip>[] emptyMachines = new ObjectArrayList[0];
        this.lastTreeMachines = emptyMachines;
        this.lastTreeWaiting.clear();
        this.scratchTreeWaiting.clear();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.treeViewActive = false;
        this.resetTreeSyncState();
        if (this.cpu != null) {
            this.cpu.craftingLogic.removeListener(cpuChangeListener);
        }
    }

    @Override
    public void broadcastChanges() {
        if (isServerSide() && this.cpu != null) {
            this.schedulingMode = this.cpu.getSelectionMode();
            this.cantStoreItems = this.cpu.craftingLogic.isCantStoreItems();

            if (this.incrementalUpdateHelper.hasChanges()) {
                CraftingStatus status = CraftingStatus.create(this.incrementalUpdateHelper, this.cpu.craftingLogic);
                this.incrementalUpdateHelper.commitChanges();

                sendPacketToClient(new CraftingStatusPacket(containerId, status));
            }

            if (this.treeViewActive) {
                syncCraftingTree();
            }
        }

        super.broadcastChanges();
    }

    private void syncCraftingTree() {
        CraftingTreeProvider provider = this.cpu.craftingLogic.getCraftingTreeProvider();
        if (provider == null) {
            if (this.forceTreeFullSync || this.lastTreeJobId != null) {
                this.resetTreeSyncState();
                sendPacketToClient(CraftingTreePacket.empty(containerId));
            }
            return;
        }

        UUID currentJobId = provider.getJobId();
        if (currentJobId == null) {
            if (this.forceTreeFullSync || this.lastTreeJobId != null) {
                this.resetTreeSyncState();
                sendPacketToClient(CraftingTreePacket.empty(containerId));
            }
            return;
        }

        boolean jobChanged = !currentJobId.equals(this.lastTreeJobId);
        if (this.forceTreeFullSync || jobChanged) {
            this.forceTreeFullSync = false;
            this.treeSyncCooldown = TREE_SYNC_INTERVAL_TICKS;
            this.treeMachinePollCooldown = TREE_MACHINE_POLL_TICKS;
            CraftingTreeSnapshot snapshot = provider.createSnapshot();
            this.lastTreeJobId = snapshot.jobId;
            this.lastTreeVersion = provider.getTreeVersion();

            int count = snapshot.nodes.size();
            this.lastTreeRemaining = new long[count];
            this.lastTreeSubmitted = new long[count];
            this.lastTreeNodeOutputs = new AEKey[count];
            @SuppressWarnings("unchecked")
            ObjectArrayList<CraftingTreeSnapshot.MachineChip>[] machinesArr = new ObjectArrayList[count];
            this.lastTreeMachines = machinesArr;
            for (int i = 0; i < count; i++) {
                var node = snapshot.nodes.get(i);
                this.lastTreeRemaining[i] = node.remainingExecutions();
                this.lastTreeSubmitted[i] = node.submittedExecutions();
                this.lastTreeNodeOutputs[i] = node.primaryOutput();
                this.lastTreeMachines[i] = node.machines();
            }
            this.lastTreeWaiting.clear();
            for (int i = 0, n = snapshot.waiting.size(); i < n; i++) {
                var entry = snapshot.waiting.get(i);
                this.lastTreeWaiting.set(entry.what(), entry.amount());
            }

            sendPacketToClient(snapshot.isEmpty()
                    ? CraftingTreePacket.empty(containerId)
                    : CraftingTreePacket.full(containerId, snapshot));
            return;
        }

        long version = provider.getTreeVersion();
        boolean versionChanged = version != this.lastTreeVersion;
        boolean doVersionSync = false;
        if (versionChanged) {
            if (this.treeSyncCooldown > 0) {
                this.treeSyncCooldown--;
            } else {
                this.treeSyncCooldown = TREE_SYNC_INTERVAL_TICKS;
                this.lastTreeVersion = version;
                doVersionSync = true;
            }
        }

        boolean doMachinePoll = false;
        if (this.treeMachinePollCooldown > 0) {
            this.treeMachinePollCooldown--;
        } else {
            this.treeMachinePollCooldown = TREE_MACHINE_POLL_TICKS;
            doMachinePoll = true;
        }

        if (!doVersionSync && !doMachinePoll) {
            return;
        }

        int nodeCount = this.lastTreeRemaining.length;
        if (provider.getSyncedNodeCount() != nodeCount) {
            this.forceTreeFullSync = true;
            syncCraftingTree();
            return;
        }

        var changedIds = new IntArrayList();
        var changedRem = new LongArrayList();
        var changedSub = new LongArrayList();
        var machineNodeIds = new IntArrayList();
        var machineUpdates = new ObjectArrayList<ObjectArrayList<CraftingTreeSnapshot.MachineChip>>();
        var waitingUpdates = new ObjectArrayList<CraftingTreeSnapshot.WaitingEntry>();

        if (doVersionSync) {
            if (this.scratchTreeRemaining.length < nodeCount) {
                this.scratchTreeRemaining = new long[nodeCount];
                this.scratchTreeSubmitted = new long[nodeCount];
            }
            provider.copyNodeCounts(this.scratchTreeRemaining, this.scratchTreeSubmitted);

            for (int i = 0; i < nodeCount; i++) {
                long rem = this.scratchTreeRemaining[i];
                long sub = this.scratchTreeSubmitted[i];
                boolean subChanged = sub != this.lastTreeSubmitted[i];
                if (rem != this.lastTreeRemaining[i] || subChanged) {
                    this.lastTreeRemaining[i] = rem;
                    this.lastTreeSubmitted[i] = sub;
                    changedIds.add(i);
                    changedRem.add(rem);
                    changedSub.add(sub);
                    if (subChanged) {
                        var fresh = provider.getNodeMachines(i);
                        this.lastTreeMachines[i] = fresh;
                        machineNodeIds.add(i);
                        machineUpdates.add(fresh);
                    }
                }
            }

            this.scratchTreeWaiting.clear();
            provider.forEachWaiting(this.scratchTreeWaiting::set);

            this.scratchTreeWaiting.fastForEach((key, amount) -> {
                if (this.lastTreeWaiting.getAmount(key) != amount) {
                    waitingUpdates.add(new CraftingTreeSnapshot.WaitingEntry(key, amount));
                }
            });
            this.lastTreeWaiting.fastForEach((key, oldAmount) -> {
                if (oldAmount > 0 && this.scratchTreeWaiting.getAmount(key) <= 0) {
                    waitingUpdates.add(new CraftingTreeSnapshot.WaitingEntry(key, 0));
                }
            });

            if (!waitingUpdates.isEmpty()) {
                this.lastTreeWaiting.clear();
                this.scratchTreeWaiting.fastForEach(this.lastTreeWaiting::set);
            }
        }

        if (doMachinePoll) {
            for (int i = 0; i < nodeCount; i++) {
                if (this.lastTreeSubmitted[i] <= 0) {
                    continue;
                }
                if (this.lastTreeRemaining[i] <= 0
                        && this.lastTreeWaiting.getAmount(this.lastTreeNodeOutputs[i]) <= 0) {
                    continue;
                }
                if (machineNodeIds.contains(i)) {
                    continue;
                }
                var fresh = provider.getNodeMachines(i);
                if (!fresh.equals(this.lastTreeMachines[i])) {
                    this.lastTreeMachines[i] = fresh;
                    machineNodeIds.add(i);
                    machineUpdates.add(fresh);
                }
            }
        }

        if (!changedIds.isEmpty() || !waitingUpdates.isEmpty() || !machineNodeIds.isEmpty()) {
            sendPacketToClient(CraftingTreePacket.delta(containerId,
                    new CraftingTreeDelta(currentJobId, changedIds, changedRem, changedSub, waitingUpdates,
                            machineNodeIds, machineUpdates)));
        }
    }

    public CpuSelectionMode getSchedulingMode() {
        return schedulingMode;
    }

    public boolean isCantStoreItems() {
        return cantStoreItems;
    }

    public boolean allowConfiguration() {
        return true;
    }

    IGrid getGrid() {
        return this.grid;
    }

}

package de.mari_023.ae2wtlib.terminal;

import java.util.function.BiConsumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import de.mari_023.ae2wtlib.AE2wtlib;
import de.mari_023.ae2wtlib.Platform;
import de.mari_023.ae2wtlib.wut.WUTHandler;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.inventories.ISegmentedInventory;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.storage.MEStorage;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.UpgradeInventories;
import appeng.core.localization.PlayerMessages;
import appeng.helpers.WirelessTerminalMenuHost;
import appeng.items.tools.powered.WirelessTerminalItem;
import appeng.items.tools.powered.powersink.AEBasePoweredItem;
import appeng.me.cluster.implementations.QuantumCluster;
import appeng.menu.ISubMenu;
import appeng.util.inv.AppEngInternalInventory;
import appeng.util.inv.InternalInventoryHost;

import com.gto.ae.hooks.WirelessSignalHooks;

public abstract class WTMenuHost extends WirelessTerminalMenuHost
        implements InternalInventoryHost, ISegmentedInventory {

    private final AppEngInternalInventory singularityInventory = new AppEngInternalInventory(this, 1);
    private final AppEngInternalInventory viewCellInventory;
    private boolean rangeCheck;
    private IGrid targetGrid;
    private IActionHost quantumBridge;
    private IUpgradeInventory upgradeInventory;
    public static final ResourceLocation INV_SINGULARITY = new ResourceLocation(AE2wtlib.MOD_NAME, "singularity");

    public WTMenuHost(final Player player, @Nullable Integer inventorySlot, final ItemStack is,
            BiConsumer<Player, ISubMenu> returnToMainMenu) {
        super(player, inventorySlot, is, returnToMainMenu);
        viewCellInventory = new AppEngInternalInventory(this, 5);
        upgradeInventory = UpgradeInventories.forItem(is, WUTHandler.getUpgradeCardCount(), this::updateUpgrades);

        targetGrid = ((WirelessTerminalItem) is.getItem()).getLinkedGrid(is, player.level(), null);
    }

    public void updateUpgrades(ItemStack stack, IUpgradeInventory upgrades) {
        upgradeInventory = upgrades;
        quantumBridge = null;
    }

    protected void readFromNbt() {
        CompoundTag tag = getItemStack().getOrCreateTag();
        viewCellInventory.readFromNBT(tag, "viewcells");
        singularityInventory.readFromNBT(tag, "singularity");
    }

    public void saveChanges() {
        CompoundTag tag = getItemStack().getOrCreateTag();
        viewCellInventory.writeToNBT(tag, "viewcells");
        singularityInventory.writeToNBT(tag, "singularity");
    }

    @Override
    public void onChangeInventory(InternalInventory inv, int slot) {
        if (inv == singularityInventory) {
            quantumBridge = null;
        }
        saveChanges();
    }

    @Nullable
    @Override
    public IGridNode getActionableNode() {
        IGridNode node = isQuantumLinked() && !getPlayer().level().isClientSide()
                ? quantumBridge.getActionableNode()
                : super.getActionableNode();
        return WirelessSignalHooks.get().isBlocked(getPlayer().level(), node) ? null : node;
    }

    @Nullable
    @Override
    public MEStorage getInventory() {
        var node = getActionableNode();
        if (node == null)
            return super.getInventory();
        return node.getGrid().getStorageService().getInventory();
    }

    public boolean rangeCheck() {
        rangeCheck = super.rangeCheck();
        return isQuantumLinked() || rangeCheck;
    }

    public boolean isQuantumLinked() {
        targetGrid = refreshSignalGrid();
        if (upgradeInventory.getInstalledUpgrades(AE2wtlib.QUANTUM_BRIDGE_CARD) <= 0) {
            quantumBridge = null;
            return false;
        }
        long frequency = ItemWT.getQEFrequency(getItemStack(), singularityInventory);
        if (quantumBridge == null) {
            quantumBridge = ItemWT.getQuantumBridge(getItemStack(), getPlayer().level(), singularityInventory,
                    upgradeInventory);
            if (quantumBridge == null)
                return false;
        } else {
            boolean needRefresh = false;
            if (quantumBridge instanceof QuantumCluster quantumCluster) {
                if (quantumCluster.getCenter() == null) {
                    needRefresh = true;
                } else {
                    long frequencyOther = quantumCluster.getCenter().getQEFrequency();
                    if (!(frequencyOther == frequency || frequencyOther == -frequency)) {
                        needRefresh = true;
                    }
                }
            } else {
                needRefresh = true;
            }
            if (needRefresh) {
                quantumBridge = ItemWT.getQuantumBridge(getItemStack(), getPlayer().level(), singularityInventory,
                        upgradeInventory);
                if (quantumBridge == null)
                    return false;
            }
        }
        var node = quantumBridge.getActionableNode();
        if (node == null || WirelessSignalHooks.get().isBlocked(getPlayer().level(), node))
            return false;
        return node.getGrid() == targetGrid && targetGrid != null
                && targetGrid.getEnergyService().isNetworkPowered();
    }

    public AppEngInternalInventory getViewCellStorage() {
        return viewCellInventory;
    }

    @Override
    protected void setPowerDrainPerTick(double powerDrainPerTick) {
        if (rangeCheck) {
            super.setPowerDrainPerTick(powerDrainPerTick);
        } else {
            // QuantumBridgeBlockEntity: 22 ae/tick
            // AbstractReportingPart (terminal): 0.5 ae/tick
            // -> 22.5 ae/tick
            super.setPowerDrainPerTick(22.5);
        }
    }

    public boolean drainPower() {
        recharge();
        if (!super.drainPower()) {
            getPlayer().displayClientMessage(PlayerMessages.DeviceNotPowered.text(), true);
            return false;
        }
        recharge();
        return true;
    }

    private void recharge() {
        if (!isQuantumLinked())
            return;
        if (getItemStack().getItem() instanceof AEBasePoweredItem item) {
            double missing = item.getAEMaxPower(getItemStack()) - item.getAECurrentPower(getItemStack());
            if (getActionableNode() == null || missing <= 0)
                return;
            var energyService = getActionableNode().getGrid().getEnergyService();
            // Never discharge the network below 50%
            double safePower = energyService.getStoredPower() - energyService.getMaxStoredPower() / 2;
            if (safePower > 0) {
                double toMove = Math.min(missing, safePower);
                double extracted = energyService.extractAEPower(toMove, Actionable.MODULATE, PowerMultiplier.ONE);
                item.injectAEPower(getItemStack(), extracted, Actionable.MODULATE);
            }
        }
    }

    @Nullable
    public InternalInventory getSubInventory(ResourceLocation id) {
        if (id.equals(INV_SINGULARITY))
            return singularityInventory;
        return null;
    }

    public boolean stillValid() {
        var slot = getSlot();
        if (slot == null) {
            return Platform.trinketsPresent() && Platform.isStillPresentTrinkets(getPlayer(), getItemStack());
        }
        var expected = getItemStack();
        return !expected.isEmpty() && getPlayer().getInventory().getItem(slot) == expected;
    }

    @Override
    @Nullable
    public String getCloseHotkey() {
        return WUTHandler.getHotkey(WUTHandler.getCurrentTerminal(getItemStack()));
    }

    protected boolean ensureItemStillInSlot() {
        if (getSlot() != null)
            return super.ensureItemStillInSlot();
        return Platform.isStillPresentTrinkets(getPlayer(), getItemStack());
    }
}

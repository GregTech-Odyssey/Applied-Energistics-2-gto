/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2015, AlgorithmX2, All rights reserved.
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

package appeng.helpers;

import java.util.function.BiConsumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.config.IKeyTypeSelectionHost;
import appeng.api.config.KeyTypeSelection;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.Settings;
import appeng.api.features.HotkeyAction;
import appeng.api.implementations.blockentities.IWirelessAccessPoint;
import appeng.api.implementations.menuobjects.IPortableTerminal;
import appeng.api.implementations.menuobjects.ItemMenuHost;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.storage.IStorageService;
import appeng.api.storage.MEStorage;
import appeng.api.util.IConfigManager;
import appeng.blockentity.networking.WirelessAccessPointBlockEntity;
import appeng.core.AEConfig;
import appeng.core.localization.PlayerMessages;
import appeng.items.tools.powered.WirelessTerminalItem;
import appeng.menu.ISubMenu;

import com.gto.ae.hooks.WirelessSignalHooks;

public class WirelessTerminalMenuHost extends ItemMenuHost
        implements IPortableTerminal, IActionHost, IKeyTypeSelectionHost {

    private final WirelessTerminalItem terminal;
    @Nullable
    private KeyTypeSelection keyTypeSelection;
    private final BiConsumer<Player, ISubMenu> returnToMainMenu;
    private IGrid targetGrid;
    private IStorageService sg;
    private long signalRevision = Long.MIN_VALUE;
    @Nullable
    private IWirelessAccessPoint myWap;
    /**
     * The distance to the currently connected access point in blocks.
     */
    private double currentDistanceFromGrid = Double.MAX_VALUE;
    private boolean outOfRange;

    public WirelessTerminalMenuHost(Player player, @Nullable Integer slot, ItemStack itemStack,
            BiConsumer<Player, ISubMenu> returnToMainMenu) {
        super(player, slot, itemStack);
        if (!(itemStack.getItem() instanceof WirelessTerminalItem wirelessTerminalItem)) {
            throw new IllegalArgumentException("Can only use this class with subclasses of WirelessTerminalItem");
        }
        this.terminal = wirelessTerminalItem;
        this.returnToMainMenu = returnToMainMenu;

        this.targetGrid = wirelessTerminalItem.getLinkedGrid(itemStack, player.level(), player);
        if (this.targetGrid != null) {
            this.sg = this.targetGrid.getStorageService();
        }
    }

    @Nullable
    protected IGrid refreshSignalGrid() {
        long revision = WirelessSignalHooks.get().revision(getPlayer().level());
        if (!isClientSide() && (signalRevision != revision || targetGrid == null || targetGrid.isEmpty())) {
            signalRevision = revision;
            targetGrid = terminal.getLinkedGrid(getItemStack(), getPlayer().level(), null);
            sg = targetGrid == null ? null : targetGrid.getStorageService();
        }
        return targetGrid;
    }

    @Override
    public MEStorage getInventory() {
        refreshSignalGrid();
        if (WirelessSignalHooks.get().isGridBlocked(getPlayer().level(), targetGrid)) {
            return null;
        }
        return this.sg != null ? this.sg.getInventory() : null;
    }

    @Override
    public double extractAEPower(double amt, Actionable mode, PowerMultiplier usePowerMultiplier) {
        if (!rangeCheck()) {
            return 0.0;
        }
        if (this.terminal != null) {
            final double extracted = Math.min(amt, this.terminal.getAECurrentPower(getItemStack()));

            if (mode == Actionable.SIMULATE) {
                return extracted;
            }

            return this.terminal.usePower(getPlayer(), extracted, getItemStack()) ? extracted : 0;
        }
        return 0.0;
    }

    @Override
    public KeyTypeSelection getKeyTypeSelection() {
        if (keyTypeSelection == null) {
            var tag = getItemStack().getTag();
            keyTypeSelection = tag == null ? KeyTypeSelection.ALL : KeyTypeSelection.readFromNBT(tag);
        }
        return keyTypeSelection;
    }

    @Override
    public void setKeyTypeSelection(KeyTypeSelection selection) {
        var tag = getItemStack().getOrCreateTag();
        this.keyTypeSelection = selection;
        selection.writeToNBT(tag);
        tag.putString(Settings.TYPE_FILTER.getName(), selection.toTypeFilter().name());
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.terminal.getConfigManager(getItemStack());
    }

    @Override
    public IGridNode getActionableNode() {
        this.rangeCheck();
        if (this.myWap != null) {
            var node = this.myWap.getActionableNode();
            if (WirelessSignalHooks.get().isBlocked(getPlayer().level(), node)) {
                return null;
            }
            return node;
        }
        return null;
    }

    public boolean rangeCheck() {
        refreshSignalGrid();
        this.currentDistanceFromGrid = Double.MAX_VALUE;

        if (this.targetGrid != null) {
            @Nullable
            IWirelessAccessPoint bestWap = null;
            double bestSqDistance = Double.MAX_VALUE;

            // Find closest WAP
            for (var wap : this.targetGrid.getMachines(WirelessAccessPointBlockEntity.class)) {
                double sqDistance = getWapSqDistance(wap);

                // If the WAP is not suitable then MAX_VALUE will be returned and the check will fail
                if (sqDistance < bestSqDistance) {
                    bestSqDistance = sqDistance;
                    bestWap = wap;
                }
            }

            // If no WAP is found this will work too
            this.myWap = bestWap;
            this.currentDistanceFromGrid = Math.sqrt(bestSqDistance);
            return this.myWap != null;
        }

        return false;
    }

    /**
     * @return square distance to WAP if the WAP can be used, or {@link Double#MAX_VALUE} if it cannot be used.
     */
    protected double getWapSqDistance(IWirelessAccessPoint wap) {
        if (WirelessSignalHooks.get().isBlocked(getPlayer().level(), wap.getActionableNode())) {
            return Double.MAX_VALUE;
        }
        double rangeLimit = wap.getRange();
        rangeLimit *= rangeLimit;

        var dc = wap.getLocation();

        if (dc.getLevel() == this.getPlayer().level()) {
            var offX = dc.getPos().getX() - this.getPlayer().getX();
            var offY = dc.getPos().getY() - this.getPlayer().getY();
            var offZ = dc.getPos().getZ() - this.getPlayer().getZ();

            double r = offX * offX + offY * offY + offZ * offZ;
            if (r < rangeLimit && wap.isActive()) {
                return r;
            }
        }

        return Double.MAX_VALUE;
    }

    @Override
    public boolean onBroadcastChanges(AbstractContainerMenu menu) {
        if (!ensureItemStillInSlot()) {
            return false;
        }
        if (super.onBroadcastChanges(menu) && checkWirelessRange(menu)) {
            drainPower();
        }
        return true;
    }

    /**
     * Can only be used with a host that extends {@link WirelessTerminalMenuHost}
     */
    private boolean checkWirelessRange(AbstractContainerMenu menu) {
        if (!rangeCheck()) {
            if (!outOfRange) {
                outOfRange = true;
                if (!isClientSide()) {
                    getPlayer().displayClientMessage(PlayerMessages.OutOfRange.text(), true);
                }
            }
            return false;
        }

        outOfRange = false;
        setPowerDrainPerTick(AEConfig.instance().wireless_getDrainRate(currentDistanceFromGrid));
        return true;
    }

    @Override
    public void returnToMainMenu(Player player, ISubMenu subMenu) {
        returnToMainMenu.accept(player, subMenu);
    }

    @Override
    public ItemStack getMainMenuIcon() {
        return getItemStack();
    }

    public String getCloseHotkey() {
        return HotkeyAction.WIRELESS_TERMINAL;
    }
}

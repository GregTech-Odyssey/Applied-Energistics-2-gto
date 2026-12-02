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

package appeng.helpers;

import com.google.common.collect.ImmutableSet;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MEStorageHost;
import appeng.api.storage.StorageAccess;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.api.upgrades.IUpgradeableObject;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.helpers.externalstorage.GenericStackInv;
import appeng.menu.ISubMenu;
import appeng.menu.MenuOpener;
import appeng.menu.implementations.InterfaceMenu;
import appeng.menu.locator.MenuLocator;
import appeng.menu.locator.MenuLocators;
import appeng.parts.AEBasePart;

import com.gto.ae.helpers.facility_management.IStatusTracked;
import com.gto.ae.helpers.facility_management.ThroughputCounter;
import com.gto.ae.helpers.facility_management.WorkingStatus;

/**
 * Interface that must be implemented by machines hosting {@link InterfaceLogic}.
 */
public interface InterfaceLogicHost extends IConfigurableObject,
        IUpgradeableObject,
        IPriorityHost,
        IConfigInvHost,
        IStatusTracked,
        MEStorageHost {
    /**
     * @return The block entity that is in-world and hosts the interface.
     */
    BlockEntity getBlockEntity();

    void saveChanges();

    InterfaceLogic getInterfaceLogic();

    @Nullable
    @Override
    default MEStorage getMEStorage(@Nullable Direction side) {
        return getInterfaceLogic().getInventory();
    }

    @Nullable
    @Override
    default MEStorage getMEStorage(@Nullable Direction side, StorageAccess access) {
        return access == StorageAccess.INSERT
                ? getInterfaceLogic().getInsertInventory()
                : getInterfaceLogic().getInventory();
    }

    @Override
    default int storageEpoch() {
        return getInterfaceLogic().storageEpoch();
    }

    default void exposedStorageChanged() {
        if (this instanceof AEBasePart part) {
            var host = part.getHost();
            if (host != null) {
                host.partStorageChanged();
            }
        }
    }

    default MenuLocator getLocator() {
        switch (this) {
            case BlockEntity blockEntity -> {
                return MenuLocators.forBlockEntity(blockEntity);
            }
            case AEBasePart part -> {
                return MenuLocators.forPart(part);
            }
            default -> throw new IllegalStateException("Unknown host type: " + this.getClass());
        }
    }

    @Override
    default IConfigManager getConfigManager() {
        return getInterfaceLogic().getConfigManager();
    }

    @Override
    default IUpgradeInventory getUpgrades() {
        return getInterfaceLogic().getUpgrades();
    }

    @Override
    default int getPriority() {
        return getInterfaceLogic().getPriority();
    }

    @Override
    default void setPriority(int newValue) {
        getInterfaceLogic().setPriority(newValue);
    }

    @Override
    default GenericStackInv getConfig() {
        return getInterfaceLogic().getConfig();
    }

    default GenericStackInv getStorage() {
        return getInterfaceLogic().getStorage();
    }

    default void openMenu(Player player, MenuLocator locator) {
        MenuOpener.open(InterfaceMenu.TYPE, player, locator);
    }

    @Override
    default void returnToMainMenu(Player player, ISubMenu subMenu) {
        MenuOpener.returnTo(InterfaceMenu.TYPE, player, subMenu.getLocator());
    }

    @Override
    default ImmutableSet<ICraftingLink> getRequestedJobs() {
        return getInterfaceLogic().getRequestedJobs();
    }

    @Override
    @NotNull
    default WorkingStatus getStatus() {
        return getInterfaceLogic().getStatus();
    }

    @Override
    default void openGui(Player player) {
        getInterfaceLogic().openGui(player);
    }

    @Override
    @NotNull
    default ThroughputCounter getThroughputCounter() {
        return getInterfaceLogic().getThroughputCounter();
    }
}

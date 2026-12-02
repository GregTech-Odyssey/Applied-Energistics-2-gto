package com.ultramega.ae2insertexportcard.container;

import com.google.common.base.Preconditions;
import com.ultramega.ae2insertexportcard.item.UpgradeHost;
import com.ultramega.ae2insertexportcard.registry.ModItems;
import com.ultramega.ae2insertexportcard.registry.ModSlotSemantics;
import com.ultramega.ae2insertexportcard.util.UpgradeType;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;

import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.storage.ISubMenuHost;
import appeng.api.upgrades.IUpgradeInventory;
import appeng.core.AppEng;
import appeng.core.definitions.AEItems;
import appeng.helpers.WirelessTerminalMenuHost;
import appeng.menu.AEBaseMenu;
import appeng.menu.ISubMenu;
import appeng.menu.SlotSemantic;
import appeng.menu.SlotSemantics;
import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.menu.slot.DisabledSlot;
import appeng.menu.slot.FakeSlot;
import appeng.util.ConfigInventory;
import appeng.util.ConfigMenuInventory;

public class UpgradeContainerMenu extends AEBaseMenu implements ISubMenu {
    public static final String INSERT_CARD_ID = "insert_card";
    public static final String EXPORT_CARD_ID = "export_card";
    public static final MenuType<UpgradeContainerMenu> TYPE_INSERT = MenuTypeBuilder
            .create((id, inventory, host) -> new UpgradeContainerMenu(UpgradeType.INSERT, id, inventory, host,
                    new UpgradeHost(UpgradeType.INSERT, id, inventory, host)), WirelessTerminalMenuHost.class)
            .withInitialData(
                    (host, buf) -> writeSelectedSlots(host, UpgradeType.INSERT, buf),
                    (host, menu, buf) -> readSelectedSlots(menu, buf))
            .buildUnregistered(AppEng.makeId(INSERT_CARD_ID));
    public static final MenuType<UpgradeContainerMenu> TYPE_EXPORT = MenuTypeBuilder
            .create((id, inventory, host) -> new UpgradeContainerMenu(UpgradeType.EXPORT, id, inventory, host,
                    new UpgradeHost(UpgradeType.EXPORT, id, inventory, host)), WirelessTerminalMenuHost.class)
            .withInitialData(
                    (host, buf) -> writeSelectedSlots(host, UpgradeType.EXPORT, buf),
                    (host, menu, buf) -> readSelectedSlots(menu, buf))
            .buildUnregistered(AppEng.makeId(EXPORT_CARD_ID));

    private final UpgradeType type;
    private final WirelessTerminalMenuHost host;
    private final UpgradeHost upgradeHost;
    private final int[] selectedInventorySlots = new int[Inventory.INVENTORY_SIZE];

    @GuiSync(0)
    public FuzzyMode fzMode = FuzzyMode.IGNORE_ALL;

    public UpgradeContainerMenu(UpgradeType type, int id, Inventory playerInventory, WirelessTerminalMenuHost host,
            UpgradeHost upgradeHost) {
        super(type == UpgradeType.INSERT ? TYPE_INSERT : TYPE_EXPORT, id, playerInventory, host);
        this.type = type;
        this.host = host;
        this.upgradeHost = upgradeHost;

        if (isServerSide()) {
            int[] initial = upgradeHost.getSelectedInventorySlots();
            System.arraycopy(initial, 0, this.selectedInventorySlots, 0, this.selectedInventorySlots.length);
        }

        setupUpgrades(getUpgradeHost().getUpgrades());

        addConfigSlots(upgradeHost.filterConfig,
                type == UpgradeType.INSERT ? ModSlotSemantics.INSERT_CONFIG : ModSlotSemantics.EXPORT_CONFIG);
        createCardPlayerInventorySlots(playerInventory);
    }

    private static void writeSelectedSlots(WirelessTerminalMenuHost host, UpgradeType type, FriendlyByteBuf buf) {
        Item targetItem = type == UpgradeType.INSERT ? ModItems.INSERT_CARD.get() : ModItems.EXPORT_CARD.get();
        int[] slots = null;
        IUpgradeInventory hostUpgrades = host.getUpgrades();
        for (int i = 0; i < hostUpgrades.size(); i++) {
            ItemStack candidate = hostUpgrades.getStackInSlot(i);
            if (candidate.getItem() == targetItem) {
                CompoundTag tag = candidate.getTag();
                if (tag != null && tag.contains(UpgradeHost.NBT_SELECTED_INVENTORY_SLOTS)) {
                    int[] stored = tag.getIntArray(UpgradeHost.NBT_SELECTED_INVENTORY_SLOTS);
                    if (stored.length == Inventory.INVENTORY_SIZE) {
                        slots = stored;
                    }
                }
                break;
            }
        }
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            buf.writeByte(slots != null ? slots[i] : 0);
        }
    }

    private static void readSelectedSlots(UpgradeContainerMenu menu, FriendlyByteBuf buf) {
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            menu.selectedInventorySlots[i] = buf.readByte() & 0xFF;
        }
    }

    private void addConfigSlots(ConfigInventory config, SlotSemantic slotSemantic) {
        ConfigMenuInventory inv = config.createMenuWrapper();

        for (int i = 0; i < 18; ++i) {
            addSlot(new FakeSlot(inv, i), slotSemantic);
        }
    }

    private void createCardPlayerInventorySlots(Inventory playerInventory) {
        Preconditions.checkState(this.getSlots(SlotSemantics.PLAYER_INVENTORY).isEmpty(),
                "Player inventory was already created");

        for (int i = 0; i < playerInventory.items.size(); ++i) {
            Slot slot = isPlayerInventorySlotLocked(i)
                    ? new DisabledSlot(playerInventory, i)
                    : new CardPlayerSlot(playerInventory, i);

            SlotSemantic s = i < Inventory.getSelectionSize() ? SlotSemantics.PLAYER_HOTBAR
                    : SlotSemantics.PLAYER_INVENTORY;
            this.addSlot(slot, s);
        }
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();

        if (isServerSide()) {
            if (getUpgradeHost().getUpgrades().isInstalled(AEItems.FUZZY_CARD)) {
                this.setFuzzyMode(getUpgradeHost().getConfigManager().getSetting(Settings.FUZZY_MODE));
            }
        }
    }

    public int[] getSelectedInventorySlots() {
        return selectedInventorySlots;
    }

    public void updateSelectedInventorySlots(int[] slots) {
        System.arraycopy(slots, 0, this.selectedInventorySlots, 0, this.selectedInventorySlots.length);
        this.upgradeHost.setSelectedInventorySlots(this.selectedInventorySlots);
    }

    @Override
    public ISubMenuHost getHost() {
        return host;
    }

    public UpgradeHost getUpgradeHost() {
        return upgradeHost;
    }

    @Override
    public Object getTarget() {
        return upgradeHost;
    }

    public FuzzyMode getFuzzyMode() {
        return this.fzMode;
    }

    public void setFuzzyMode(FuzzyMode fzMode) {
        this.fzMode = fzMode;
    }

    public final IUpgradeInventory getUpgrades() {
        return getUpgradeHost().getUpgrades();
    }

    public final boolean hasUpgrade(ItemLike upgradeCard) {
        return getUpgrades().isInstalled(upgradeCard);
    }
}

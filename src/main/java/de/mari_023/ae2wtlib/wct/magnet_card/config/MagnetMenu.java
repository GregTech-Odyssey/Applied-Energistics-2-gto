package de.mari_023.ae2wtlib.wct.magnet_card.config;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

import de.mari_023.ae2wtlib.AE2wtlib;
import de.mari_023.ae2wtlib.AE2wtlibSlotSemantics;
import de.mari_023.ae2wtlib.wct.CraftingTerminalHandler;
import de.mari_023.ae2wtlib.wct.WCTMenuHost;
import de.mari_023.ae2wtlib.wct.magnet_card.MagnetHost;

import appeng.api.config.IncludeExclude;
import appeng.api.storage.ISubMenuHost;
import appeng.menu.AEBaseMenu;
import appeng.menu.ISubMenu;
import appeng.menu.SlotSemantic;
import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.menu.slot.FakeSlot;
import appeng.util.ConfigInventory;
import appeng.util.ConfigMenuInventory;

public class MagnetMenu extends AEBaseMenu implements ISubMenu {
    public static final String ID = "magnet";
    public static final MenuType<MagnetMenu> TYPE = MenuTypeBuilder.create(MagnetMenu::new, WCTMenuHost.class)
            .buildUnregistered(new ResourceLocation(AE2wtlib.MOD_NAME, ID));

    private final WCTMenuHost host;
    private final MagnetHost magnetHost;

    @GuiSync(1)
    public IncludeExclude pickupMode = IncludeExclude.WHITELIST;
    @GuiSync(2)
    public IncludeExclude insertMode = IncludeExclude.WHITELIST;

    private static final String TOGGLE_PICKUP_MODE = "togglepickupmode";
    private static final String TOGGLE_INSERT_MODE = "toggleinsertmode";
    private static final String COPY_UP = "copy_up";
    private static final String COPY_DOWN = "copy_down";
    private static final String SWITCH_INSERT_PICKUP = "switch";

    public MagnetMenu(int id, Inventory playerInventory, WCTMenuHost host) {
        super(TYPE, id, playerInventory, host);
        this.host = host;
        this.magnetHost = new MagnetHost(host, isServerSide()
                ? () -> CraftingTerminalHandler.getCraftingTerminalHandler(playerInventory.player)
                        .invalidateMagnetHost()
                : null);
        this.pickupMode = magnetHost.getPickupMode();
        this.insertMode = magnetHost.getInsertMode();

        addConfigSlots(magnetHost.pickupConfig, AE2wtlibSlotSemantics.PICKUP_CONFIG);
        addConfigSlots(magnetHost.insertConfig, AE2wtlibSlotSemantics.INSERT_CONFIG);
        createPlayerInventorySlots(playerInventory);
        registerClientAction(TOGGLE_PICKUP_MODE, this::togglePickupMode);
        registerClientAction(TOGGLE_INSERT_MODE, this::toggleInsertMode);
        registerClientAction(COPY_UP, this::copyUp);
        registerClientAction(COPY_DOWN, this::copyDown);
        registerClientAction(SWITCH_INSERT_PICKUP, this::switchInsertPickup);
    }

    private void addConfigSlots(ConfigInventory config, SlotSemantic slotSemantic) {
        ConfigMenuInventory inv = config.createMenuWrapper();

        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 9; x++) {
                addSlot(new FakeSlot(inv, y * 9 + x), slotSemantic);
            }
        }
    }

    @Override
    public ISubMenuHost getHost() {
        return host;
    }

    public MagnetHost getMagnetHost() {
        return magnetHost;
    }

    public IncludeExclude getPickupMode() {
        return pickupMode;
    }

    public IncludeExclude getInsertMode() {
        return insertMode;
    }

    public void togglePickupMode() {
        if (isClientSide()) {
            sendClientAction(TOGGLE_PICKUP_MODE);
            return;
        }
        magnetHost.togglePickupMode();
        pickupMode = magnetHost.getPickupMode();
    }

    public void toggleInsertMode() {
        if (isClientSide()) {
            sendClientAction(TOGGLE_INSERT_MODE);
            return;
        }
        magnetHost.toggleInsertMode();
        insertMode = magnetHost.getInsertMode();
    }

    public void copyUp() {
        if (isClientSide()) {
            sendClientAction(COPY_UP);
            return;
        }
        magnetHost.copyUp();
    }

    public void copyDown() {
        if (isClientSide()) {
            sendClientAction(COPY_DOWN);
            return;
        }
        magnetHost.copyDown();
    }

    public void switchInsertPickup() {
        if (isClientSide()) {
            sendClientAction(SWITCH_INSERT_PICKUP);
            return;
        }
        magnetHost.switchInsertPickup();
    }
}

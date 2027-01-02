package appeng.blockentity.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import appeng.api.config.Actionable;
import appeng.api.config.FullnessMode;
import appeng.api.config.OperationMode;
import appeng.api.config.Settings;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.storage.IStorageService;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCells;
import appeng.api.storage.cells.StorageCell;
import appeng.me.helpers.CellTransferSource;
import appeng.util.ConfigManager;
import appeng.util.inv.AppEngInternalInventory;

class IOPortBlockEntityTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void shortFillKeepsBothCellsAndRetriesOnlyTheUnreturnedRemainder() throws ReflectiveOperationException {
        var port = mock(IOPortBlockEntity.class);
        var node = mock(IGridNode.class);
        var main = mock(IManagedGridNode.class);
        var grid = mock(IGrid.class);
        var storage = mock(IStorageService.class);
        var network = mock(MEStorage.class);
        when(port.getMainNode()).thenReturn(main);
        when(main.isActive()).thenReturn(true);
        when(main.getGrid()).thenReturn(grid);
        when(grid.getStorageService()).thenReturn(storage);
        when(storage.getInventory()).thenReturn(network);
        when(port.getOperationsPerTick()).thenReturn(256L);
        when(port.tickingRequest(node, 1)).thenCallRealMethod();
        when(port.matchesFullnessMode(any())).thenCallRealMethod();
        var manager = new ConfigManager(() -> {
        });
        manager.registerSetting(Settings.OPERATION_MODE, OperationMode.FILL);
        manager.registerSetting(Settings.FULLNESS_MODE, FullnessMode.HALF);
        var inputs = new AppEngInternalInventory(6);
        var outputs = new AppEngInternalInventory(6);
        var source = new CellTransferSource(port);
        set(port, "manager", manager);
        set(port, "inputCells", inputs);
        set(port, "outputCells", outputs);
        set(port, "mySrc", source);

        var key = mock(AEKey.class, withSettings().useConstructor());
        when(key.getAmountPerOperation()).thenReturn(1);
        var contents = new KeyCounter();
        contents.set(key, 10);
        when(storage.getCachedInventory()).thenReturn(contents);
        var first = new ItemStack(Items.STONE);
        var second = new ItemStack(Items.DIRT);
        inputs.setItemDirect(0, first);
        inputs.setItemDirect(1, second);
        var cell = mock(StorageCell.class);
        var other = mock(StorageCell.class);
        try (var lookup = mockStatic(StorageCells.class)) {
            lookup.when(() -> StorageCells.getCellInventory(first, null)).thenReturn(cell);
            lookup.when(() -> StorageCells.getCellInventory(second, null)).thenReturn(other);
            when(cell.insert(key, 10, Actionable.SIMULATE, source)).thenReturn(10L);
            when(network.extract(key, 10, Actionable.MODULATE, source)).thenReturn(10L);
            when(cell.insert(key, 10, Actionable.MODULATE, source)).thenReturn(3L);
            when(network.insert(key, 7, Actionable.MODULATE, source)).thenReturn(2L);
            assertEquals(TickRateModulation.URGENT, port.tickingRequest(node, 1));
            verify(port).saveChanges();
            verifyNoInteractions(other);
            assertTrue(outputs.isEmpty());
            assertSame(first, inputs.getStackInSlot(0));
            assertSame(second, inputs.getStackInSlot(1));

            when(cell.insert(key, 5, Actionable.MODULATE, source)).thenReturn(4L);
            when(cell.insert(key, 1, Actionable.MODULATE, source)).thenReturn(1L);
            assertEquals(TickRateModulation.URGENT, port.tickingRequest(node, 1));
            assertFalse(port.matchesFullnessMode(cell));
            assertEquals(TickRateModulation.URGENT, port.tickingRequest(node, 1));
            assertTrue(port.matchesFullnessMode(cell));
            verify(port, times(3)).saveChanges();
            verify(network).extract(key, 10, Actionable.MODULATE, source);
            verifyNoInteractions(other);
        }
    }

    @Test
    void partialEjectionKeepsOnlyTheRemainderAndRetriesWhenOutputFreesUp() throws ReflectiveOperationException {
        var port = mock(IOPortBlockEntity.class);
        var node = mock(IGridNode.class);
        var main = mock(IManagedGridNode.class);
        when(port.getMainNode()).thenReturn(main);
        when(main.isActive()).thenReturn(true);
        when(main.getGrid()).thenReturn(mock(IGrid.class));
        when(port.getOperationsPerTick()).thenReturn(256L);
        when(port.tickingRequest(node, 1)).thenCallRealMethod();
        var inputs = new AppEngInternalInventory(6);
        var outputs = new AppEngInternalInventory(6);
        set(port, "inputCells", inputs);
        set(port, "outputCells", outputs);

        // Automation can insert stackable non-cell items into the port.
        inputs.setItemDirect(0, new ItemStack(Items.STONE, 3));
        outputs.setItemDirect(0, new ItemStack(Items.STONE, 63));
        for (int i = 1; i < outputs.size(); i++) {
            outputs.setItemDirect(i, new ItemStack(Items.DIRT, 64));
        }

        var result = port.tickingRequest(node, 1);
        assertEquals(64, outputs.getStackInSlot(0).getCount());
        assertEquals(2, inputs.getStackInSlot(0).getCount());
        assertEquals(TickRateModulation.URGENT, result);
        assertEquals(TickRateModulation.IDLE, port.tickingRequest(node, 1));
        assertEquals(2, inputs.getStackInSlot(0).getCount());

        outputs.extractItem(0, 64, false);
        port.tickingRequest(node, 1);
        assertTrue(inputs.isEmpty());
        assertEquals(2, outputs.getStackInSlot(0).getCount());
    }

    private static void set(IOPortBlockEntity port, String name, Object value) throws ReflectiveOperationException {
        var field = IOPortBlockEntity.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(port, value);
    }
}

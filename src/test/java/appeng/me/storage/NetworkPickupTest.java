package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.items.ItemStackHandler;

import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.util.prioritylist.PrecisePriorityList;

class NetworkPickupTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void sharedCapacityHonorsPerKeyLimitAndCountsAllDrops() {
        var wheat = new ItemStack(Items.WHEAT);
        var seeds = new ItemStack(Items.WHEAT_SEEDS, 2);
        var grain = mock(AEItemKey.class);
        var seed = mock(AEItemKey.class);
        var network = new NetworkStorage();
        var storage = mock(MEStorage.class);
        when(storage.supportsKeyType(any())).thenReturn(true);
        when(storage.getSharedItemCapacity()).thenReturn(3L);
        when(storage.insert(any(), anyLong(), any(), any())).thenAnswer(call -> {
            long requested = call.getArgument(1);
            return call.getArgument(0) == grain ? Math.min(1, requested) : requested;
        });
        network.mount(0, storage);
        var source = IActionSource.empty();
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            keys.when(() -> AEItemKey.of(seeds)).thenReturn(seed);
            assertTrue(network.canInsertAll(List.of(wheat, seeds), source));
            assertFalse(network.canInsertAll(List.of(wheat, wheat), source));
            assertFalse(network.canInsertAll(List.of(seeds, seeds), source));
            when(storage.getSharedItemCapacity()).thenReturn(2L);
            assertFalse(network.canInsertAll(List.of(wheat, seeds), source));
        }
    }

    @Test
    void overflowCardAcceptsMultipleDropsOnFullBusButHonorsFilters() {
        var wheat = new ItemStack(Items.WHEAT);
        var seeds = new ItemStack(Items.WHEAT_SEEDS, 2);
        var drops = List.of(wheat, seeds);
        var grain = mock(AEItemKey.class);
        var seed = mock(AEItemKey.class);
        when(grain.toStack(1)).thenReturn(wheat);
        when(seed.toStack(2)).thenReturn(seeds);
        var chest = new ItemStackHandler(1);
        chest.setStackInSlot(0, new ItemStack(Items.STONE, 64));
        var bus = new MEInventoryHandler(ExternalStorageFacade.of(chest));
        var network = new NetworkStorage();
        network.mount(0, bus);
        var source = IActionSource.empty();
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            keys.when(() -> AEItemKey.of(seeds)).thenReturn(seed);
            assertFalse(network.canInsertAll(drops, source));
            bus.setVoidOverflow(true);
            assertTrue(network.canInsertAll(drops, source));
            var allowed = new KeyCounter();
            allowed.add(grain, 1);
            bus.setPartitionList(new PrecisePriorityList(allowed));
            assertFalse(network.canInsertAll(drops, source));
            assertTrue(network.canInsertAll(List.of(wheat), source));
            bus.setAllowInsertion(false);
            assertFalse(network.canInsertAll(List.of(wheat), source));
            assertEquals(64, chest.getStackInSlot(0).getCount());
        }
    }
}

package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.items.ItemStackHandler;

import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.util.ConfigInventory;
import appeng.util.prioritylist.DefaultPriorityList;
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

    @Test
    void missingBlacklistDoesNotVoidOverflowOnBus() {
        var key = mock(AEItemKey.class);
        when(key.getType()).thenReturn(AEKeyTypes.ITEMS);
        when(key.getMaxStackSize()).thenReturn(64);
        var inventory = ConfigInventory.storage(1, null);
        inventory.useRegisteredCapacities();
        var bus = new MEInventoryHandler(inventory);
        bus.setVoidOverflow(true);
        var config = ConfigInventory.configTypes(1, null);
        var missing = new CompoundTag();
        missing.putString("#c", "missing:channel");
        var saved = new ListTag();
        saved.add(missing);
        try (var keys = mockStatic(AEKey.class)) {
            keys.when(() -> AEKey.fromTagGeneric(missing)).thenReturn(null);
            config.readFromTag(saved);
        }
        bus.setPartitionList(config.createPartitionList(1, null));
        var source = IActionSource.empty();
        assertEquals(0, bus.insert(key, 65, Actionable.SIMULATE, source));
        bus.setWhitelist(IncludeExclude.BLACKLIST);
        assertEquals(64, bus.insert(key, 65, Actionable.SIMULATE, source));
        var network = new NetworkStorage();
        network.mount(0, bus);
        var stack = new ItemStack(Items.WHEAT, 33);
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(stack)).thenReturn(key);
            assertFalse(network.canInsertAll(List.of(stack, stack), source));
        }
        assertTrue(inventory.isEmpty());
        assertEquals(64, bus.insert(key, 65, Actionable.MODULATE, source));
        assertEquals(64, inventory.getAmount(0));
        assertEquals(0, bus.insert(key, 1, Actionable.MODULATE, source));
        assertEquals(saved, config.writeToTag());
        bus.setPartitionList(DefaultPriorityList.INSTANCE);
        assertEquals(1, bus.insert(key, 1, Actionable.MODULATE, source));
        assertEquals(64, inventory.getAmount(0));
    }

    @Test
    void voidingRouteOnlyReservesWhatItsDelegateCanStore() {
        var wheat = new ItemStack(Items.WHEAT, 2);
        var seeds = new ItemStack(Items.WHEAT_SEEDS);
        var grain = mock(AEItemKey.class);
        var seed = mock(AEItemKey.class);
        var storage = mock(MEStorage.class);
        when(storage.supportsKeyType(any())).thenReturn(true);
        when(storage.getSharedItemCapacity()).thenReturn(2L);
        when(storage.insert(any(), anyLong(), any(), any())).thenReturn(1L);
        var bus = new MEInventoryHandler(storage);
        var filter = new KeyCounter();
        filter.add(grain, 1);
        bus.setPartitionList(new PrecisePriorityList(filter));
        bus.setVoidOverflow(true);
        var network = new NetworkStorage();
        network.mount(1, bus);
        network.mount(0, storage);
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            keys.when(() -> AEItemKey.of(seeds)).thenReturn(seed);
            assertTrue(network.canInsertAll(List.of(wheat, seeds), IActionSource.empty()));
            when(storage.getSharedItemCapacity()).thenReturn(1L);
            assertFalse(network.canInsertAll(List.of(wheat, seeds), IActionSource.empty()));
        }
    }

    @Test
    void subnetAndLocalBusCannotBothClaimTheSameChestSlot() {
        var wheat = new ItemStack(Items.WHEAT);
        var seeds = new ItemStack(Items.WHEAT_SEEDS);
        var grain = mock(AEItemKey.class);
        var seed = mock(AEItemKey.class);
        when(grain.getType()).thenReturn(AEKeyTypes.ITEMS);
        when(seed.getType()).thenReturn(AEKeyTypes.ITEMS);
        when(grain.toStack(1)).thenAnswer(call -> wheat.copy());
        when(seed.toStack(1)).thenAnswer(call -> seeds.copy());
        var chest = new ItemStackHandler(1);
        var subnet = new NetworkStorage();
        subnet.mount(0, new MEInventoryHandler(ExternalStorageFacade.of(chest)));
        var parent = new NetworkStorage();
        parent.mount(1, new MEInventoryHandler(subnet));
        parent.mount(0, new MEInventoryHandler(ExternalStorageFacade.of(chest)));
        var source = IActionSource.empty();
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            keys.when(() -> AEItemKey.of(seeds)).thenReturn(seed);
            assertFalse(parent.canInsertAll(List.of(wheat, seeds), source));
            assertTrue(chest.getStackInSlot(0).isEmpty());
            assertEquals(1, parent.insert(grain, 1, Actionable.MODULATE, source));
            assertEquals(0, parent.insert(seed, 1, Actionable.MODULATE, source));
            assertEquals(1, chest.getStackInSlot(0).getCount());
        }
    }

    @Test
    void rejectedOrInterruptedSubnetPreviewDoesNotBypassTheMountOrLeaveItBusy() {
        var wheat = new ItemStack(Items.WHEAT);
        var grain = mock(AEItemKey.class);
        when(grain.getType()).thenReturn(AEKeyTypes.ITEMS);
        when(grain.getMaxStackSize()).thenReturn(64);
        var source = IActionSource.empty();
        var denied = mock(IActionSource.class);
        var storage = ConfigInventory.storage(1, null);
        storage.useRegisteredCapacities();
        var subnet = new NetworkStorage();
        subnet.mount(0, storage);
        var parent = new NetworkStorage();
        var drops = List.of(wheat, wheat);
        var gate = new DelegatingMEInventory(subnet) {
            @Override
            public long insert(AEKey what, long amount, Actionable mode, IActionSource actor) {
                if (actor == denied)
                    return 0;
                assertFalse(parent.canInsertAll(drops, actor));
                parent.unmount(this);
                throw new IllegalStateException("Target disconnected");
            }
        };
        parent.mount(0, gate);
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            assertFalse(parent.canInsertAll(drops, denied));
            assertThrows(IllegalStateException.class, () -> parent.canInsertAll(drops, source));
            assertFalse(parent.canInsertAll(drops, source));
            parent.mount(0, subnet);
            assertTrue(parent.canInsertAll(drops, source));
            assertTrue(storage.isEmpty());
            assertEquals(2, parent.insert(grain, 2, Actionable.MODULATE, source));
            assertEquals(2, storage.getAmount(0));
        }
    }

    @Test
    void interfaceSlotsAndSubnetRespectSharedSpaceAndFilters() {
        var wheat = new ItemStack(Items.WHEAT);
        var seeds = new ItemStack(Items.WHEAT_SEEDS, 2);
        var grain = mock(AEItemKey.class);
        var seed = mock(AEItemKey.class);
        for (var key : List.of(grain, seed)) {
            when(key.getType()).thenReturn(AEKeyTypes.ITEMS);
            when(key.getMaxStackSize()).thenReturn(64);
        }
        var inventory = ConfigInventory.storage(2, null);
        inventory.useRegisteredCapacities();
        var local = new NetworkStorage();
        local.mount(0, new MEInventoryHandler(inventory));
        var parent = new NetworkStorage();
        var bus = new MEInventoryHandler(local);
        parent.mount(1, bus);
        var source = IActionSource.empty();
        var drops = List.of(wheat, seeds);
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(wheat)).thenReturn(grain);
            keys.when(() -> AEItemKey.of(seeds)).thenReturn(seed);
            assertTrue(local.canInsertAll(drops, source));
            assertTrue(parent.canInsertAll(drops, source));
            bus.setAllowInsertion(false);
            assertFalse(parent.canInsertAll(drops, source));
            bus.setAllowInsertion(true);
            var filter = new KeyCounter();
            filter.add(grain, 1);
            bus.setPartitionList(new PrecisePriorityList(filter));
            assertFalse(parent.canInsertAll(drops, source));
            parent.mount(0, new MEInventoryHandler(local));
            local.mount(1, new MEInventoryHandler(parent));
            assertTrue(parent.canInsertAll(drops, source));
            assertTrue(inventory.isEmpty());
            assertEquals(64, inventory.insert(grain, 64, Actionable.MODULATE, source));
            assertFalse(parent.canInsertAll(drops, source));
            assertTrue(parent.canInsertAll(List.of(seeds, seeds), source));
            bus.setVoidOverflow(true);
            assertFalse(parent.canInsertAll(drops, source));
            bus.setVoidOverflow(false);
            var overflow = new ItemStack(Items.WHEAT, 65);
            keys.when(() -> AEItemKey.of(overflow)).thenReturn(grain);
            assertFalse(parent.canInsertAll(List.of(overflow), source));
            var fallback = ConfigInventory.storage(1, null);
            fallback.useRegisteredCapacities();
            parent.mount(-1, fallback);
            assertTrue(parent.canInsertAll(drops, source));
            assertEquals(1, parent.insert(grain, 1, Actionable.MODULATE, source));
            assertEquals(2, parent.insert(seed, 2, Actionable.MODULATE, source));
            assertEquals(1, inventory.getAmount(1));
            assertEquals(2, fallback.getAmount(0));
        }
    }
}

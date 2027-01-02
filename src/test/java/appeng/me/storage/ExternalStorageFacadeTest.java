package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.items.ItemStackHandler;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;

class ExternalStorageFacadeTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void nestedListingDoesNotIndexTheSameSlotTwice(boolean warmIndex) {
        var handler = new ItemStackHandler(9) {
            ExternalStorageFacade facade;

            @Override
            public ItemStack getStackInSlot(int slot) {
                if (slot == 8 && facade != null) {
                    var nested = facade;
                    facade = null;
                    nested.getAvailableStacks(new KeyCounter());
                }
                return super.getStackInSlot(slot);
            }
        };
        var stack = new ItemStack(Items.STICK, 2);
        handler.setStackInSlot(8, stack);
        var facade = ExternalStorageFacade.of(handler);
        var key = mock(AEItemKey.class);
        when(key.matches(any(ItemStack.class))).thenAnswer(call -> call.<ItemStack>getArgument(0).is(Items.STICK));
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(stack)).thenReturn(key);
            if (warmIndex) {
                facade.getAvailableStacks(new KeyCounter());
                facade.getAvailableStacks(new KeyCounter());
            }
            handler.facade = facade;
            var snapshot = new KeyCounter();
            facade.getAvailableStacks(snapshot);
            assertEquals(2, snapshot.get(key));
        }
        assertEquals(2, facade.extract(key, 8, Actionable.SIMULATE, IActionSource.empty()));
        assertEquals(2, facade.extract(key, 8, Actionable.MODULATE, IActionSource.empty()));
    }

    @Test
    void indexHitsSkipEmptySlotsAndMissesFindExternalChangesWithoutDoubleCounting() {
        var handler = new ItemStackHandler(54) {
            int reads;

            @Override
            public ItemStack getStackInSlot(int slot) {
                reads++;
                return super.getStackInSlot(slot);
            }
        };
        var stack = new ItemStack(Items.STICK, 2);
        handler.setStackInSlot(53, stack);
        var facade = ExternalStorageFacade.of(handler);
        var key = mock(AEItemKey.class);
        when(key.matches(any(ItemStack.class))).thenAnswer(call -> call.<ItemStack>getArgument(0).is(Items.STICK));
        try (var keys = mockStatic(AEItemKey.class)) {
            keys.when(() -> AEItemKey.of(stack)).thenReturn(key);
            facade.getAvailableStacks(new KeyCounter());
        }
        handler.reads = 0;
        assertEquals(2, facade.extract(key, 2, Actionable.SIMULATE, IActionSource.empty()));
        assertEquals(1, handler.reads);
        // The external handler can change independently without invalidating our candidate list.
        handler.setStackInSlot(3, new ItemStack(Items.STICK, 1));
        assertEquals(3, facade.extract(key, 8, Actionable.SIMULATE, IActionSource.empty()));
        assertEquals(3, facade.extract(key, 8, Actionable.MODULATE, IActionSource.empty()));
        assertTrue(facade.isEmpty());
    }
}

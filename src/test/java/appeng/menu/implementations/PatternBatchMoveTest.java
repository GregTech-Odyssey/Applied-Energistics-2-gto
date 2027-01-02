package appeng.menu.implementations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.inventories.InternalInventory;
import appeng.helpers.patternprovider.PatternContainer;
import appeng.menu.implementations.PatternAccessTermMenu.ContainerTracker;
import appeng.util.inv.AppEngInternalInventory;

class PatternBatchMoveTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final Inventory player = mock(Inventory.class);

    private void expectRollback(InternalInventory source, InternalInventory target) {
        var sources = new ObjectArrayList<ContainerTracker>(source.size());
        var slots = new IntArrayList(source.size());
        var stacks = new ObjectArrayList<ItemStack>(source.size());
        var tracker = new ContainerTracker(mock(PatternContainer.class), source, null);
        for (int i = 0; i < source.size(); i++) {
            var pattern = new ItemStack(Items.PAPER);
            source.setItemDirect(i, pattern);
            sources.add(tracker);
            slots.add(i);
            stacks.add(pattern.copy());
        }
        assertFalse(PatternAccessTermMenu.movePatterns(sources, slots, stacks,
                new ContainerTracker(mock(PatternContainer.class), target, null), slots.toIntArray(), player));
        verifyNoInteractions(player);
    }

    @Test
    void rewrittenDestinationIsNotRefundedWhenNextSlotRejects() {
        var source = new AppEngInternalInventory(2);
        var target = new AppEngInternalInventory(2) {
            @Override
            public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                if (slot == 1)
                    return stack;
                stack.getOrCreateTag().putBoolean("changed", true);
                setItemDirect(slot, stack);
                return ItemStack.EMPTY;
            }
        };
        expectRollback(source, target);
        assertTrue(source.getStackInSlot(0).isEmpty());
        assertTrue(target.getStackInSlot(0).hasTag());
        assertTrue(source.getStackInSlot(1).is(Items.PAPER));
        assertTrue(target.getStackInSlot(1).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void extractionFailureOnlyRestoresClearedSlot(boolean cleared) {
        var source = new AppEngInternalInventory(1) {
            @Override
            public ItemStack extractItem(int slot, int amount, boolean simulate) {
                if (cleared) {
                    setItemDirect(slot, ItemStack.EMPTY);
                } else {
                    getStackInSlot(slot).getOrCreateTag().putBoolean("changed", true);
                }
                throw new IllegalStateException("source callback");
            }
        };
        var target = new AppEngInternalInventory(1);
        expectRollback(source, target);
        assertTrue(target.isEmpty());
        assertTrue(source.getStackInSlot(0).is(Items.PAPER));
        assertEquals(!cleared, source.getStackInSlot(0).hasTag());
    }

    @Test
    void failureAfterWritingDestinationRollsBackBothSlots() {
        var source = new AppEngInternalInventory(1);
        var target = new AppEngInternalInventory(1) {
            @Override
            public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                setItemDirect(slot, stack);
                throw new IllegalStateException("destination callback");
            }
        };
        expectRollback(source, target);
        assertTrue(target.isEmpty());
        assertTrue(source.getStackInSlot(0).is(Items.PAPER));
    }

    @Test
    void periodicUpdateSkipsUnreplacedStacksButForcedCheckComparesTags() {
        var inventory = new AppEngInternalInventory(2);
        var tracker = new ContainerTracker(mock(PatternContainer.class), inventory, null);
        inventory.setItemDirect(0, new ItemStack(Items.PAPER));
        assertNotNull(tracker.createUpdatePacket(false));
        assertNull(tracker.createUpdatePacket(false));

        inventory.getStackInSlot(0).getOrCreateTag().putBoolean("changed", true);
        assertNull(tracker.createUpdatePacket(false));
        assertNotNull(tracker.createUpdatePacket(true));
        assertNull(tracker.createUpdatePacket(true));

        inventory.setItemDirect(0, inventory.getStackInSlot(0).copy());
        assertNull(tracker.createUpdatePacket(false));
        inventory.setItemDirect(0, new ItemStack(Items.PAPER));
        assertNotNull(tracker.createUpdatePacket(false));
        inventory.setItemDirect(0, ItemStack.EMPTY);
        assertNotNull(tracker.createUpdatePacket(false));
        assertNull(tracker.createUpdatePacket(false));
    }
}

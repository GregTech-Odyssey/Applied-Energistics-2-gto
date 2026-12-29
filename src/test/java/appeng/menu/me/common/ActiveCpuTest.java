package appeng.menu.me.common;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.google.common.collect.ImmutableSet;

import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;

import appeng.api.networking.IGridNode;
import appeng.api.stacks.AEKey;
import appeng.crafting.execution.CraftingCpuLogic;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.cluster.implementations.CraftingCPUCluster;

class ActiveCpuTest {
    @Test
    void blockedRefundDoesNotCountAsJob() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var menu = mock(MEStorageMenu.class);
        var node = mock(IGridNode.class, RETURNS_DEEP_STUBS);
        var field = MEStorageMenu.class.getDeclaredField("networkNode");
        field.setAccessible(true);
        field.set(menu, node);
        var update = MEStorageMenu.class.getDeclaredMethod("updateActiveCraftingJobs");
        update.setAccessible(true);
        var cpu = new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO);
        cpu.craftingLogic = mock(CraftingCpuLogic.class);
        var inv = new ListCraftingInventory(k -> {
        });
        when(cpu.craftingLogic.getInventory()).thenReturn(inv);
        when(node.getGrid().getCraftingService().getCpus()).thenReturn(ImmutableSet.of(cpu));
        inv.list.add(mock(AEKey.class), 1);
        when(cpu.craftingLogic.hasJob()).thenReturn(true);
        update.invoke(menu);
        assertEquals(1, menu.activeCraftingJobs);
        when(cpu.craftingLogic.hasJob()).thenReturn(false);
        assertTrue(cpu.isBusy());
        update.invoke(menu);
        assertEquals(0, menu.activeCraftingJobs);
        inv.list.clear();
        assertFalse(cpu.isBusy());
    }
}

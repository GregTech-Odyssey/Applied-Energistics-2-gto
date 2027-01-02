package appeng.me.cluster.implementations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;

import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.blockentity.spatial.SpatialPylonBlockEntity;

class CraftingCPUCalculatorTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void rejectsOtherMultiblocksEvenAfterFindingStorage() {
        var level = mock(ServerLevel.class);
        var cpu = mock(CraftingBlockEntity.class);
        var pylon = mock(SpatialPylonBlockEntity.class);
        when(cpu.isValid()).thenCallRealMethod();
        when(cpu.getStorageBytes()).thenReturn(1024L);
        when(pylon.isValid()).thenCallRealMethod();
        var corner = new BlockPos(0, 1, 1);
        when(level.getBlockEntity(any(BlockPos.class))).thenAnswer(call -> {
            BlockPos pos = call.getArgument(0);
            if (pos.getX() < 0 || pos.getX() > 1 || pos.getY() < 0 || pos.getY() > 1 || pos.getZ() < 0
                    || pos.getZ() > 1) {
                return null;
            }
            return pos.equals(corner) ? pylon : cpu;
        });
        var calc = new CraftingCPUCalculator(cpu);
        assertFalse(calc.verifyInternalStructure(level, BlockPos.ZERO, new BlockPos(1, 1, 1)));
        calc.calculateMultiblock(level, BlockPos.ZERO);
        verify(cpu, never()).updateStatus(any(CraftingCPUCluster.class));
    }

    @Test
    void needsAValidStorageBlock() {
        var level = mock(ServerLevel.class);
        var cpu = mock(CraftingBlockEntity.class);
        var calc = new CraftingCPUCalculator(cpu);
        when(level.getBlockEntity(any(BlockPos.class))).thenReturn(cpu);
        when(cpu.isValid()).thenReturn(true);
        assertFalse(calc.verifyInternalStructure(level, BlockPos.ZERO, BlockPos.ZERO));
        when(cpu.getStorageBytes()).thenReturn(1024L);
        assertTrue(calc.verifyInternalStructure(level, BlockPos.ZERO, BlockPos.ZERO));
        when(cpu.isValid()).thenReturn(false);
        assertFalse(calc.verifyInternalStructure(level, BlockPos.ZERO, BlockPos.ZERO));
    }
}

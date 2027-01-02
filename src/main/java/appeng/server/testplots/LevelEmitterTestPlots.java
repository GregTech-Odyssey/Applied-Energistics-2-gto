package appeng.server.testplots;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.hooks.ticking.TickHandler;
import appeng.me.helpers.BaseActionSource;
import appeng.me.service.StorageService;
import appeng.parts.automation.StorageLevelEmitterPart;
import appeng.server.testworld.PlotBuilder;
import appeng.server.testworld.PlotTestHelper;

public final class LevelEmitterTestPlots {
    private LevelEmitterTestPlots() {
    }

    @TestPlot("level_emitter_same_tick")
    public static void sameTick(PlotBuilder plot) {
        var origin = BlockPos.ZERO;
        plot.creativeEnergyCell(origin.below());
        plot.storageDrive(origin.west());
        plot.cable(origin)
                .part(Direction.NORTH, AEParts.LEVEL_EMITTER, part -> {
                    part.getConfig().addFilter(Items.STICK);
                    part.setReportingValue(10);
                })
                .part(Direction.SOUTH, AEParts.LEVEL_EMITTER, part -> {
                    part.getConfig().addFilter(Items.STICK);
                    part.getUpgrades().addItems(AEItems.FUZZY_CARD.stack());
                    part.setReportingValue(10);
                })
                .part(Direction.UP, AEParts.LEVEL_EMITTER, part -> part.setReportingValue(10));

        plot.test(helper -> helper.startSequence()
                .thenWaitUntil(() -> {
                    helper.check(helper.getGridNode(origin).isActive(), "Grid inactive");
                    var storage = helper.getGrid(origin).getStorageService();
                    helper.check((TickHandler.INSTANCE.getCurrentTick() + storage.hashCode() % 10) % 10 == 0,
                            "Waiting for the grid's storage publication tick");
                })
                .thenExecute(() -> {
                    var storage = (StorageService) helper.getGrid(origin).getStorageService();
                    var server = helper.getLevel().getServer();
                    var key = AEItemKey.of(Items.STICK);
                    var source = new BaseActionSource();
                    checkOutputs(helper, 0);
                    helper.check(storage.getInventory().insert(key, 10, Actionable.MODULATE, source) == 10,
                            "Insert failed");
                    storage.onServerEndTick(server);
                    checkOutputs(helper, 15);
                    helper.check(storage.getInventory().extract(key, 1, Actionable.MODULATE, source) == 1,
                            "Extract failed");
                    storage.onServerEndTick(server);
                    checkOutputs(helper, 0);
                })
                .thenSucceed());
    }

    private static void checkOutputs(PlotTestHelper helper, int expected) {
        for (var side : new Direction[] { Direction.NORTH, Direction.SOUTH, Direction.UP }) {
            var part = helper.getPart(BlockPos.ZERO, side, StorageLevelEmitterPart.class);
            helper.check(part.isProvidingStrongPower() == expected && part.isProvidingWeakPower() == expected,
                    side + " expected " + expected + ", got " + part.isProvidingStrongPower());
        }
    }
}

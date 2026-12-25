package appeng.parts.automation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.entity.BlockEntity;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.behaviors.ExternalStorageStrategy;
import appeng.api.behaviors.PickupStrategy;
import appeng.api.behaviors.PlacementStrategy;
import appeng.api.behaviors.StackExportStrategy;
import appeng.api.behaviors.StackImportStrategy;
import appeng.api.config.KeyTypeSelection;
import appeng.api.identity.IdentityKeyObjectMap;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.storage.AEKeyFilter;
import appeng.util.CowMap;

public final class StackWorldBehaviors {
    private static final CowMap<AEKeyType, StackImportStrategy.Factory> importStrategies = CowMap.identityKeyHashMap();
    private static final CowMap<AEKeyType, StackExportStrategy.Factory> exportStrategies = CowMap.identityKeyHashMap();
    private static final CowMap<AEKeyType, ExternalStorageStrategy.Factory> externalStorageStrategies = CowMap
            .identityKeyHashMap();
    private static final CowMap<AEKeyType, PlacementStrategy.Factory> placementStrategies = CowMap.identityKeyHashMap();
    private static final CowMap<AEKeyType, PickupStrategy.Factory> pickupStrategies = CowMap.identityKeyHashMap();

    static {
        registerImportStrategy(AEKeyTypes.ITEMS, StorageImportStrategy::createItem);
        registerImportStrategy(AEKeyTypes.FLUIDS, StorageImportStrategy::createFluid);
        registerExportStrategy(AEKeyTypes.ITEMS, StorageExportStrategy::createItem);
        registerExportStrategy(AEKeyTypes.FLUIDS, StorageExportStrategy::createFluid);
        registerExternalStorageStrategy(AEKeyTypes.ITEMS, ForgeExternalStorageStrategy::createItem);
        registerExternalStorageStrategy(AEKeyTypes.FLUIDS, ForgeExternalStorageStrategy::createFluid);
        registerPlacementStrategy(AEKeyTypes.FLUIDS, FluidPlacementStrategy::new);
        registerPlacementStrategy(AEKeyTypes.ITEMS, ItemPlacementStrategy::new);
        registerPickupStrategy(AEKeyTypes.FLUIDS, FluidPickupStrategy::new);
        registerPickupStrategy(AEKeyTypes.ITEMS, ItemPickupStrategy::new);
    }

    private StackWorldBehaviors() {
    }

    public static void registerImportStrategy(AEKeyType type, StackImportStrategy.Factory factory) {
        importStrategies.putIfAbsent(type, factory);
    }

    public static void registerExportStrategy(AEKeyType type, StackExportStrategy.Factory factory) {
        exportStrategies.putIfAbsent(type, factory);
    }

    public static void registerExternalStorageStrategy(AEKeyType type, ExternalStorageStrategy.Factory factory) {
        externalStorageStrategies.putIfAbsent(type, factory);
    }

    public static void registerPlacementStrategy(AEKeyType type, PlacementStrategy.Factory factory) {
        placementStrategies.putIfAbsent(type, factory);
    }

    public static void registerPickupStrategy(AEKeyType type, PickupStrategy.Factory factory) {
        pickupStrategies.putIfAbsent(type, factory);
    }

    /**
     * {@return filter matching any key for which there is an import strategy}
     */
    public static AEKeyFilter hasImportStrategyFilter() {
        return what -> importStrategies.getMap().containsKey(what.getType());
    }

    /**
     * {@return filter matching any key for which there is an export strategy}
     */
    public static AEKeyFilter hasExportStrategyFilter() {
        return what -> exportStrategies.getMap().containsKey(what.getType());
    }

    /**
     * {@return filter matching any key for which there is an export strategy}
     */
    public static AEKeyFilter hasPlacementStrategy() {
        return what -> placementStrategies.getMap().containsKey(what.getType());
    }

    public static boolean hasImportStrategy(AEKeyType<?> type) {
        return importStrategies.getMap().containsKey(type);
    }

    public static StackImportStrategy createImportFacade(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return createImportFacade(level, fromPos, fromSide, KeyTypeSelection.ALL);
    }

    public static StackImportStrategy createImportFacade(ServerLevel level, BlockPos fromPos, Direction fromSide,
            KeyTypeSelection selection) {
        var factories = importStrategies.getMap();
        var strategies = new ObjectArrayList<StackImportStrategy>(factories.size());
        factories.forEach((type, factory) -> {
            if (selection.includes(type)) {
                strategies.add(factory.create(level, fromPos, fromSide));
            }
        });
        return new StackImportFacade(strategies);
    }

    public static StackExportStrategy createExportFacade(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        var strategies = new ArrayList<StackExportStrategy>(exportStrategies.getMap().size());
        for (var supplier : exportStrategies.getMap().values()) {
            strategies.add(supplier.create(level, fromPos, fromSide));
        }
        return new StackExportFacade(strategies);
    }

    public static Map<AEKeyType, ExternalStorageStrategy> createExternalStorageStrategies(ServerLevel level,
            BlockPos fromPos, Direction fromSide) {
        var strategies = new IdentityKeyObjectMap<AEKeyType, ExternalStorageStrategy>(
                externalStorageStrategies.getMap().size());
        for (var entry : externalStorageStrategies.getMap().entrySet()) {
            strategies.put(entry.getKey(), entry.getValue().create(level, fromPos, fromSide));
        }
        return strategies;
    }

    public static Map<AEKeyType, ExternalStorageStrategy> createExtraExternalStorageStrategies(ServerLevel level,
            BlockPos fromPos, Direction fromSide) {
        var strategies = new IdentityKeyObjectMap<AEKeyType, ExternalStorageStrategy>();
        for (var entry : externalStorageStrategies.getMap().entrySet()) {
            var type = entry.getKey();
            if (type != AEKeyTypes.ITEMS && type != AEKeyTypes.FLUIDS) {
                strategies.put(type, entry.getValue().create(level, fromPos, fromSide));
            }
        }
        return strategies;
    }

    public static PlacementStrategy createPlacementStrategies(ServerLevel level, BlockPos fromPos, Direction fromSide,
            BlockEntity host, @Nullable UUID owningPlayerId) {
        var strategies = new IdentityKeyObjectMap<AEKeyType, PlacementStrategy>(placementStrategies.getMap().size());
        for (var entry : placementStrategies.getMap().entrySet()) {
            strategies.put(entry.getKey(), entry.getValue().create(level, fromPos, fromSide, host, owningPlayerId));
        }
        return new PlacementStrategyFacade(strategies);
    }

    public static List<PickupStrategy> createPickupStrategies(ServerLevel level, BlockPos fromPos, Direction fromSide,
            BlockEntity host, Map<Enchantment, Integer> enchantments, @Nullable UUID owningPlayerId) {
        return pickupStrategies.getMap().values()
                .stream()
                .map(f -> f.create(level, fromPos, fromSide, host, enchantments, owningPlayerId))
                .toList();
    }

}

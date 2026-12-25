package appeng.parts.automation;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.behaviors.StackImportStrategy;
import appeng.api.behaviors.StackTransferContext;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.api.storage.*;
import appeng.core.AELog;

/**
 * Strategy for efficiently importing stacks from external storage into an internal
 * {@link appeng.api.storage.MEStorage}.
 */
public class StorageImportStrategy implements StackImportStrategy {
    private final ExternalStorageLookup lookup;
    private final AEKeyType keyType;
    private final ObjectArrayList<AEKey> pendingKeys = new ObjectArrayList<>();
    private final LongArrayList pendingAmounts = new LongArrayList();
    private long remainingBudget;

    public StorageImportStrategy(AEKeyType keyType, ServerLevel level, BlockPos fromPos, Direction fromSide) {
        this.lookup = ExternalStorageLookup.create(level, fromPos, fromSide);
        this.keyType = keyType;
    }

    @Override
    public boolean transfer(StackTransferContext context) {
        var keyType = this.keyType;
        if (!context.isKeyTypeEnabled(keyType)) {
            return false;
        }

        var lookup = this.lookup;
        var adjacentStorage = lookup.find(keyType, StorageAccess.EXTRACT);
        if (adjacentStorage == null) {
            return false;
        }

        var inv = context.getInternalStorage().getInventory();
        var source = context.getActionSource();
        var inverted = context.isInverted();
        var stats = context.getStats();
        var amountPerOperation = keyType.getAmountPerOperation();
        long remaining = (long) context.getOperationsRemaining() * amountPerOperation;
        if (remaining <= 0) {
            return false;
        }

        var pendingKeys = this.pendingKeys;
        var pendingAmounts = this.pendingAmounts;
        pendingKeys.clear();
        pendingAmounts.clear();
        this.remainingBudget = remaining;

        if (lookup.tier() == StorageTargetResolver.Tier.STORAGE && adjacentStorage instanceof KeyTypedStorage typed) {
            typed.forEachKey((k, v) -> collect(inv, source, inverted, k, v, context, adjacentStorage), true);
        } else {
            adjacentStorage.forEachKey((k, v) -> collect(inv, source, inverted, k, v, context, adjacentStorage));
        }

        for (int i = 0, len = pendingKeys.size(); i < len; i++) {
            var what = pendingKeys.get(i);
            var budget = (long) context.getOperationsRemaining() * amountPerOperation;
            if (budget <= 0) {
                break;
            }
            // An earlier insert can have used the space this entry saw during collection.
            var amount = inv.insert(what, Math.min(pendingAmounts.getLong(i), budget), Actionable.SIMULATE, source);
            if (amount <= 0) {
                continue;
            }
            var extracted = adjacentStorage.extract(what, amount, Actionable.MODULATE, source);
            if (extracted <= 0) {
                continue;
            }
            var inserted = inv.insert(what, extracted, Actionable.MODULATE, source);
            if (inserted < extracted) {
                var leftover = extracted - inserted;
                leftover -= adjacentStorage.insert(what, leftover, Actionable.MODULATE, source);
                if (leftover > 0) {
                    AELog.warn("Extracted %dx%s from adjacent storage and voided it because network refused insert",
                            leftover, what);
                }
            }
            if (inserted > 0) {
                stats.add(what, inserted);
                context.reduceOperationsRemaining(Math.max(1, inserted / amountPerOperation));
            }
        }
        pendingKeys.clear();
        pendingAmounts.clear();
        return !context.hasOperationsLeft();
    }

    private boolean collect(MEStorage inv, IActionSource source, boolean inverted,
            AEKey what, long amount, StackTransferContext context, MEStorage adjacentStorage) {
        var r = this.remainingBudget;
        if (r <= 0) {
            return true;
        }
        if (amount <= 0 || what.getType() != keyType || context.isInFilter(what) == inverted) {
            return false;
        }
        var toExtract = Math.min(amount, r);
        var extractable = adjacentStorage.extract(what, toExtract, Actionable.SIMULATE, source);
        if (extractable <= 0) {
            return false;
        }
        var insertable = inv.insert(what, extractable, Actionable.SIMULATE, source);
        if (insertable <= 0) {
            return false;
        }
        this.pendingKeys.add(what);
        this.pendingAmounts.add(insertable);
        r -= insertable;
        this.remainingBudget = r;
        return r <= 0;
    }

    public static StackImportStrategy createItem(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return new StorageImportStrategy(AEKeyTypes.ITEMS, level, fromPos, fromSide);
    }

    public static StackImportStrategy createFluid(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return new StorageImportStrategy(AEKeyTypes.FLUIDS, level, fromPos, fromSide);
    }
}

package appeng.api.behaviors;

import java.util.List;

import org.jetbrains.annotations.ApiStatus;

import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;

@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface PickupSink {
    long insert(AEKey what, long amount, Actionable mode);

    // A single-key sink cannot prove that different keys fit at the same time.
    default boolean canInsertAll(List<ItemStack> drops) {
        if (drops.isEmpty())
            return true;
        var first = AEItemKey.of(drops.get(0));
        long total = 0;
        for (var drop : drops) {
            if (AEItemKey.of(drop) != first)
                return false;
            total += drop.getCount();
        }
        return first != null && insert(first, total, Actionable.SIMULATE) == total;
    }
}

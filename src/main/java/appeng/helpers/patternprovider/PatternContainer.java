package appeng.helpers.patternprovider;

import org.jetbrains.annotations.Nullable;

import net.minecraft.world.item.ItemStack;

import appeng.api.implementations.blockentities.PatternContainerGroup;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.IGrid;

/**
 * Interface implemented by machines connected to the network if they support storing
 * {@link appeng.crafting.pattern.EncodedPatternItem}, such as the pattern provider.
 */
public interface PatternContainer {
    /**
     * Get the grid the container is currently connected to. Used to track if the container disconnects, so it can be
     * removed from the terminal.
     */
    @Nullable
    IGrid getGrid();

    /**
     * @return True if this container should be shown in the pattern access terminal.
     */
    default boolean isVisibleInTerminal() {
        return true;
    }

    /**
     * @return The inventory to store patterns in.
     */
    InternalInventory getTerminalPatternInventory();

    /** Pattern slots with irreversible callbacks stage a batch until every inventory has accepted its changes. */
    interface BatchInventory extends InternalInventory {
        boolean requiresDistinctOutputs();

        /** Advance this revision whenever any write path changes the visible slot contents. */
        long getRevision();

        /**
         * Replace the slot immediately without invoking irreversible callbacks. The terminal may call this again to
         * restore the previous contents. A fully rolled back slot receives no commit.
         */
        void stagePattern(int slot, ItemStack stack);

        /** Publish the final change once all slots have been staged, including changes that survived rollback. */
        void commitPattern(int slot);
    }

    /**
     * Order for sorting providers in the terminal. Providers are sorted in ascending order.
     */
    default long getTerminalSortOrder() {
        return 0;
    }

    /**
     * @return The group in which this pattern container should be grouped visually in the pattern access terminal.
     */
    PatternContainerGroup getTerminalGroup();
}

package appeng.util.prioritylist;

import java.util.Collections;

import appeng.api.stacks.AEKey;

/**
 * Non-empty partition list representing slots whose serialized {@link AEKey} could not be resolved. Matches nothing in
 * whitelist mode so missing-mod filters never silently widen to match everything.
 */
public final class UnresolvedPriorityList implements IPartitionList {
    public static final UnresolvedPriorityList INSTANCE = new UnresolvedPriorityList();

    private UnresolvedPriorityList() {
    }

    @Override
    public boolean isListed(AEKey input) {
        return false;
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public Iterable<AEKey> getItems() {
        return Collections.emptyList();
    }

    @Override
    public boolean isStrict() {
        return true;
    }
}

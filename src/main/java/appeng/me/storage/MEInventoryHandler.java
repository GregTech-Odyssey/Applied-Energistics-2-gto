/*
 * This file is part of Applied Energistics 2.
 * Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved.
 *
 * Applied Energistics 2 is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Applied Energistics 2 is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Applied Energistics 2.  If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.me.storage;

import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.stacks.KeyVisitor;
import appeng.api.storage.MEStorage;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.IPartitionList;
import appeng.util.prioritylist.UnresolvedPriorityList;

public class MEInventoryHandler extends DelegatingMEInventory {
    private long configStamp = MEStorage.nextChangeVersion();
    private long drainedConfigStamp;

    protected IPartitionList partitionList = DefaultPriorityList.INSTANCE;
    protected IncludeExclude partitionListMode = IncludeExclude.WHITELIST;
    protected boolean filterOnExtraction;
    protected boolean filterAvailableContents;
    protected boolean allowExtraction = true;
    protected boolean allowInsertion = true;
    protected boolean voidOverflow;

    protected boolean gettingAvailableContent = false;

    protected final KeyCounter cache = new KeyCounter();
    private final KeyCounter filterCache = new KeyCounter();

    public MEInventoryHandler(MEStorage inventory) {
        super(inventory);
    }

    public void setAllowExtraction(boolean allowExtraction) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.allowExtraction = allowExtraction;
    }

    public void setAllowInsertion(boolean allowInsertion) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.allowInsertion = allowInsertion;
    }

    protected IncludeExclude getWhitelist() {
        return this.partitionListMode;
    }

    public void setWhitelist(IncludeExclude myWhitelist) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.partitionListMode = myWhitelist;
    }

    protected IPartitionList getPartitionList() {
        return this.partitionList;
    }

    public void setPartitionList(IPartitionList myPartitionList) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.partitionList = myPartitionList;
    }

    public void setExtractFiltering(boolean filterOnExtraction, boolean filterAvailableContents) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.filterOnExtraction = filterOnExtraction;
        this.filterAvailableContents = filterAvailableContents;
    }

    public void setVoidOverflow(boolean voidOverflow) {
        this.configStamp = MEStorage.nextChangeVersion();
        this.voidOverflow = voidOverflow;
    }

    boolean voidsOverflow() {
        return voidOverflow && partitionList != UnresolvedPriorityList.INSTANCE;
    }

    @Override
    public int operationTime() {
        return super.operationTime() + (partitionList.isEmpty() ? 0 : 1);
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (!this.allowInsertion || !passesBlackOrWhitelist(what)) {
            return 0;
        }

        final var inserted = super.insert(what, amount, mode, source);
        return voidsOverflow() ? amount : inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (!this.allowExtraction || this.filterOnExtraction && !passesBlackOrWhitelist(what)) {
            return 0;
        }

        return super.extract(what, amount, mode, source);
    }

    @Override
    public boolean drainChanges(Object reader, java.util.function.ObjLongConsumer<AEKey> changed) {
        if (drainedConfigStamp != configStamp) {
            drainedConfigStamp = configStamp;
            super.drainChanges(reader, IGNORE_CHANGES);
            return false;
        }
        if (!this.allowExtraction) {
            return super.drainChanges(reader, IGNORE_CHANGES);
        }
        var list = this.partitionList;
        if (!this.filterAvailableContents || list.isEmpty()) {
            return super.drainChanges(reader, changed);
        }
        var mode = this.partitionListMode;
        return super.drainChanges(reader,
                (key, amount) -> changed.accept(key, list.matchesFilter(key, mode) ? amount : 0));
    }

    @Override
    public long getChangeVersion() {
        long v = super.getChangeVersion();
        return v < 0 ? -1 : v ^ (configStamp * 0xC2B2AE3D27D4EB4FL);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!this.allowExtraction || this.gettingAvailableContent) {
            // Prevent recursion in case the internal inventory somehow calls this when the available items are
            // queried.
            // This is handled by the NetworkInventoryHandler when the initial query is coming from the network.
            // However, this function might be called from the storage bus code directly,
            // so we have to do this check manually.
            return;
        }

        this.gettingAvailableContent = true;
        try {
            var list = this.partitionList;
            if (!this.filterAvailableContents || list.isEmpty()) {
                super.getAvailableStacks(out);
            } else {
                var mode = this.partitionListMode;
                var cache = this.filterCache;
                cache.clear();
                var query = StorageQuery.current();
                if (query != null) {
                    query.filterDepth++;
                }
                try {
                    super.getAvailableStacks(cache);
                } finally {
                    if (query != null) {
                        query.filterDepth--;
                    }
                }
                if (mode == IncludeExclude.WHITELIST && list.isStrict() && list.size() < cache.size()) {
                    for (var key : list.getItems()) {
                        var entry = cache.get(key);
                        if (entry > 0) {
                            out.add(key, entry);
                        }
                    }
                } else {
                    for (var entry : cache) {
                        var key = entry.getKey();
                        if (list.matchesFilter(key, mode)) {
                            out.add(entry.getKey(), entry.getLongValue());
                        }
                    }
                }
                cache.clear();
            }
        } finally {
            this.gettingAvailableContent = false;
        }
    }

    @Override
    public boolean forEachKey(KeyVisitor visitor) {
        if (!this.allowExtraction || this.gettingAvailableContent) {
            return false;
        }

        this.gettingAvailableContent = true;
        try {
            var list = this.partitionList;
            if (!this.filterAvailableContents || list.isEmpty()) {
                return super.forEachKey(visitor);
            } else {
                var mode = this.partitionListMode;
                return super.forEachKey((k, a) -> {
                    if (list.matchesFilter(k, mode)) {
                        return visitor.visit(k, a);
                    }
                    return false;
                });
            }
        } finally {
            this.gettingAvailableContent = false;
        }
    }

    @Override
    public KeyCounter getAvailableStacks() {
        var cache = this.cache;
        cache.clear();
        getAvailableStacks(cache);
        return cache;
    }

    protected boolean canExtract(AEKey request) {
        return allowExtraction && passesBlackOrWhitelist(request);
    }

    // Applies the black/whitelist, but only if any item is listed at all
    private boolean passesBlackOrWhitelist(AEKey input) {
        return this.partitionList.matchesFilter(input, this.partitionListMode);
    }
}

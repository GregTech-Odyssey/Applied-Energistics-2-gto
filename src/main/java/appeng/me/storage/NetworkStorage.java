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

import java.util.*;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.*;
import appeng.api.storage.MEStorage;
import appeng.api.storage.cells.StorageCell;
import appeng.core.localization.GuiText;
import appeng.me.cells.BasicCellInventory;
import appeng.util.ConfigInventory;

/**
 * Manages all available {@link MEStorage} on the network.
 */
public final class NetworkStorage implements MEStorage {

    // This flag prevents both concurrent modifications of the mounted storage while
    // they're being iterated, and recursive extract/insert/list operations.
    private boolean mountsInUse;
    private boolean getInUse;
    private boolean scanningType;
    private static int typeScanDepth;
    private static boolean typeScanCycleHit;
    private static final boolean[] EMPTY_FLAGS = new boolean[0];

    /**
     * 某个类型的挂载列表，以及与 {@link #storages} 下标对齐的查询去重令牌（{@link StorageQuery#tokenOf}）。
     * 令牌只在走共享拓扑的追踪提取时才会用到，因此按需计算并缓存，普通插入/提取不承担这份开销。
     */
    private static final class TypeMounts {
        static final TypeMounts EMPTY = new TypeMounts(new MEStorage[0]);

        final MEStorage[] storages;
        @Nullable
        private Object[] tokens;

        private TypeMounts(MEStorage[] storages) {
            this.storages = storages;
        }

        Object[] tokens() {
            var tokens = this.tokens;
            if (tokens == null) {
                var storages = this.storages;
                var size = storages.length;
                tokens = new Object[size];
                for (var i = 0; i < size; i++) {
                    tokens[i] = StorageQuery.tokenOf(storages[i]);
                }
                this.tokens = tokens;
            }
            return tokens;
        }
    }

    final ObjectArrayList<MountOperation> priorityInventory;
    private final Reference2ReferenceOpenHashMap<MEStorage, Object> storages;
    private final ReferenceOpenHashSet<Object> identities;

    // Queued mount/unmount operations that occurred while an insert/extract was ongoing
    // Is only non-null if something is queued
    @Nullable
    private ArrayList<QueuedOperation> queuedOperations;
    public final KeyCounter cache;
    private final KeyCounter queryContent = new KeyCounter();
    private boolean queryContentReady;
    private final ReferenceOpenHashSet<MEStorage> networkLinks = new ReferenceOpenHashSet<>();
    private long topologyVersion = -1;
    private boolean topologyShared;
    private boolean firstMountExclusive;
    long enteredEpoch = -1;

    // 按类型过滤后的挂载列表（优先级从高到低，附带与之下标对齐的去重令牌），按 StorageQuery 的拓扑版本缓存，
    // 避免每次 IO 都重扫挂载、重算令牌。挂载变化、子网挂载变化，以及存储自身支持类型变化（如储物总线换目标，
    // 见 StorageBusPart#updateTarget）都会推进拓扑版本；任何会让 supportsKeyType 或 getResourceIdentity 结果
    // 改变的实现都必须调用 markTopologyChanged()，否则这里会继续用旧列表。
    private final Int2ObjectArrayMap<TypeMounts> storageByType = new Int2ObjectArrayMap<>();
    private long storageByTypeVersion = -1;
    private final Consumer<MEStorage> onUnmount;

    public NetworkStorage() {
        this(storage -> {
        });
    }

    public NetworkStorage(Consumer<MEStorage> onUnmount) {
        this.onUnmount = onUnmount;
        this.priorityInventory = new ObjectArrayList<>();
        this.storages = new Reference2ReferenceOpenHashMap<>();
        this.storages.defaultReturnValue(NetworkStorage.class);
        this.identities = new ReferenceOpenHashSet<>();
        this.cache = new KeyCounter();
    }

    @Override
    public boolean isInfinite() {
        if (getInUse)
            return false;
        getInUse = true;
        for (var it = storages.keySet().iterator(); it.hasNext();) {
            if (it.next().isInfinite()) {
                getInUse = false;
                return true;
            }
        }
        getInUse = false;
        return false;
    }

    public void mount(int priority, MEStorage inventory) {
        var operation = new MountOperation(priority, inventory);
        if (mountsInUse) {
            if (queuedOperations == null) {
                queuedOperations = new ArrayList<>();
            }
            queuedOperations.add(operation);
        } else {
            if (storages.containsKey(inventory)) {
                return;
            }
            var link = StorageQuery.isNetworkLink(inventory);
            var identity = link ? null : inventory.getResourceIdentity();
            if (identity != null) {
                if (identity instanceof Set<?> set) {
                    for (var i : set) {
                        if (identities.contains(i)) {
                            return;
                        }
                    }
                    identities.addAll(set);
                } else {
                    if (identities.contains(identity)) {
                        return;
                    }
                    identities.add(identity);
                }
            }
            storages.put(inventory, identity);
            if (link)
                networkLinks.add(inventory);
            StorageQuery.topologyChanged();
            priorityInventory.add(operation);
            priorityInventory.sort(MountOperation.PRIORITY_SORTER);
            inventory.onMount(this);
        }
    }

    public void unmount(MEStorage inventory) {
        if (mountsInUse) {
            if (queuedOperations == null) {
                queuedOperations = new ArrayList<>();
            }
            queuedOperations.add(new UnmountOperation(inventory));
        } else {
            var identity = storages.remove(inventory);
            if (identity != NetworkStorage.class) {
                if (identity != null) {
                    if (identity instanceof Set<?> set) {
                        identities.removeAll(set);
                    } else {
                        identities.remove(identity);
                    }
                }
                priorityInventory.removeIf(obj -> obj.storage == inventory);
                networkLinks.remove(inventory);
                storageByType.clear();
                StorageQuery.topologyChanged();
                onUnmount.accept(inventory);
                inventory.onUnmount(this);
            }
        }
    }

    @Override
    public boolean supportsKeyType(AEKeyType<?> type) {
        return getTypeMounts(type).storages.length > 0;
    }

    @Override
    public int operationTime() {
        if (getInUse) {
            return 0;
        }
        getInUse = true;
        try {
            var opt = 0;
            for (var mountOperation : priorityInventory) {
                opt += mountOperation.storage.operationTime();
            }
            return opt;
        } finally {
            getInUse = false;
        }
    }

    /**
     * 取该类型的挂载列表（优先级从高到低），结果按拓扑版本缓存，避免每次 IO 都重扫全部挂载。
     */
    private TypeMounts getTypeMounts(AEKeyType<?> type) {
        var version = StorageQuery.topologyVersion();
        if (storageByTypeVersion != version) {
            storageByTypeVersion = version;
            storageByType.clear();
        }
        var mounts = storageByType.get(type.uid);
        return mounts != null ? mounts : resolveTypeMounts(type, version);
    }

    private TypeMounts resolveTypeMounts(AEKeyType<?> type, long version) {
        var result = computeTypeMounts(type, version);
        if (typeScanDepth != 0) {
            return result;
        }
        for (int attempt = 0; attempt < 4; attempt++) {
            var latest = StorageQuery.topologyVersion();
            if (latest == version) {
                return result;
            }
            version = latest;
            storageByTypeVersion = version;
            storageByType.clear();
            var cached = storageByType.get(type.uid);
            if (cached != null) {
                return cached;
            }
            result = computeTypeMounts(type, version);
        }
        return result;
    }

    @Nullable
    private TypeMounts getCachedTypeMounts(AEKeyType<?> type, long version) {
        if (storageByTypeVersion != version) {
            storageByTypeVersion = version;
            storageByType.clear();
            return null;
        }
        return storageByType.get(type.uid);
    }

    @Nullable
    private static NetworkStorage unwrapNetwork(MEStorage storage) {
        var current = storage;
        while (current instanceof DelegatingMEInventory delegating) {
            delegating.syncDelegate();
            var delegate = delegating.getDelegate();
            if (delegate == null) {
                return null;
            }
            current = delegate;
        }
        return current instanceof NetworkStorage network ? network : null;
    }

    private TypeMounts computeTypeMounts(AEKeyType<?> type, long version) {
        if (scanningType) {
            typeScanCycleHit = true;
            return TypeMounts.EMPTY;
        }
        var mounts = priorityInventory;
        var size = mounts.size();
        if (size == 0) {
            storageByType.put(type.uid, TypeMounts.EMPTY);
            return TypeMounts.EMPTY;
        }
        var storages = new ObjectArrayList<MEStorage>(size);
        boolean prevCycleHit = typeScanCycleHit;
        if (typeScanDepth == 0) {
            typeScanCycleHit = false;
        }
        typeScanDepth++;
        scanningType = true;
        try {
            for (var i = 0; i < size; i++) {
                var storage = mounts.get(i).storage;
                var nested = unwrapNetwork(storage);
                if (nested != null) {
                    var cached = nested.getCachedTypeMounts(type, version);
                    if (cached == null) {
                        scanningType = false;
                        return computeTypeMountsGraph(type, version);
                    }
                    if (cached.storages.length > 0) {
                        storages.add(storage);
                    }
                } else if (storage.supportsKeyType(type)) {
                    storages.add(storage);
                }
            }
            var result = storages.isEmpty() ? TypeMounts.EMPTY : new TypeMounts(storages.toArray(MEStorage[]::new));
            if (!typeScanCycleHit && StorageQuery.topologyVersion() == version) {
                storageByTypeVersion = version;
                storageByType.put(type.uid, result);
            }
            return result;
        } finally {
            scanningType = false;
            typeScanDepth--;
            if (typeScanDepth > 0) {
                typeScanCycleHit |= prevCycleHit;
            } else {
                typeScanCycleHit = false;
            }
        }
    }

    private TypeMounts computeTypeMountsGraph(AEKeyType<?> type, long version) {
        var nodeIndex = new Reference2IntOpenHashMap<NetworkStorage>();
        nodeIndex.defaultReturnValue(-1);
        var nodes = new ObjectArrayList<NetworkStorage>();
        var reverseEdges = new ObjectArrayList<IntArrayList>();
        var mountSupported = new ObjectArrayList<boolean[]>();
        var supported = new BooleanArrayList();
        var queue = new IntArrayList();

        nodeIndex.put(this, 0);
        nodes.add(this);
        reverseEdges.add(new IntArrayList());
        supported.add(false);

        for (int idx = 0; idx < nodes.size(); idx++) {
            var node = nodes.get(idx);
            var mounts = node.priorityInventory;
            var size = mounts.size();
            var flags = size == 0 ? EMPTY_FLAGS : new boolean[size];
            mountSupported.add(flags);
            if (size == 0) {
                continue;
            }
            boolean nodeSupported = false;
            node.scanningType = true;
            try {
                for (int j = 0; j < size; j++) {
                    var storage = mounts.get(j).storage;
                    var target = unwrapNetwork(storage);
                    if (target == null) {
                        if (storage.supportsKeyType(type)) {
                            flags[j] = true;
                            nodeSupported = true;
                        }
                    } else {
                        var cached = target.getCachedTypeMounts(type, version);
                        if (cached != null) {
                            if (cached.storages.length > 0) {
                                nodeSupported = true;
                            }
                        } else {
                            int targetIdx = nodeIndex.getInt(target);
                            if (targetIdx < 0) {
                                targetIdx = nodes.size();
                                nodeIndex.put(target, targetIdx);
                                nodes.add(target);
                                reverseEdges.add(new IntArrayList());
                                supported.add(false);
                            }
                            if (targetIdx != idx) {
                                reverseEdges.get(targetIdx).add(idx);
                            }
                        }
                    }
                }
            } finally {
                node.scanningType = false;
            }
            if (nodeSupported) {
                supported.set(idx, true);
                queue.add(idx);
            }
        }

        for (int head = 0; head < queue.size(); head++) {
            int v = queue.getInt(head);
            var callers = reverseEdges.get(v);
            for (int i = 0, n = callers.size(); i < n; i++) {
                int u = callers.getInt(i);
                if (!supported.getBoolean(u)) {
                    supported.set(u, true);
                    queue.add(u);
                }
            }
        }

        boolean canCache = !typeScanCycleHit && StorageQuery.topologyVersion() == version;
        TypeMounts rootResult = TypeMounts.EMPTY;
        var selected = new ObjectArrayList<MEStorage>();
        for (int idx = 0, n = nodes.size(); idx < n; idx++) {
            var node = nodes.get(idx);
            var mounts = node.priorityInventory;
            var size = mounts.size();
            TypeMounts tm;
            if (size == 0) {
                tm = TypeMounts.EMPTY;
            } else {
                selected.clear();
                var flags = mountSupported.get(idx);
                for (int j = 0; j < size; j++) {
                    var storage = mounts.get(j).storage;
                    var target = unwrapNetwork(storage);
                    boolean ok;
                    if (target == null) {
                        ok = flags[j];
                    } else {
                        int targetIdx = nodeIndex.getInt(target);
                        if (targetIdx >= 0) {
                            ok = supported.getBoolean(targetIdx);
                        } else {
                            var cached = target.getCachedTypeMounts(type, version);
                            ok = cached != null && cached.storages.length > 0;
                        }
                    }
                    if (ok) {
                        selected.add(storage);
                    }
                }
                tm = selected.isEmpty() ? TypeMounts.EMPTY : new TypeMounts(selected.toArray(MEStorage[]::new));
            }
            if (canCache) {
                node.storageByTypeVersion = version;
                node.storageByType.put(type.uid, tm);
            }
            if (idx == 0) {
                rootResult = tm;
            }
        }
        return rootResult;
    }

    private static final class PickupSpace {
        private final long capacity;
        private final ExternalStorageFacade.PickupSlots slots;
        private final AEKeyLongMap<AEItemKey> added;
        private final AEItemKey[] interfaceKeys;
        private final long[] interfaceAmounts;
        private BasicCellInventory.PickupSpace cellSpace;
        private AEItemKey claimed;
        private long used;

        PickupSpace(MEStorage target, @Nullable IItemHandler handler) {
            capacity = target.getSharedItemCapacity();
            slots = handler == null ? null : new ExternalStorageFacade.PickupSlots(handler);
            added = capacity > 0 ? new AEKeyLongMap<>(2) : null;
            if (target instanceof ConfigInventory inventory) {
                interfaceKeys = new AEItemKey[inventory.size()];
                interfaceAmounts = new long[inventory.size()];
            } else {
                interfaceKeys = null;
                interfaceAmounts = null;
            }
        }

        long reserve(MEStorage mount, MEStorage target, AEItemKey key, long amount, IActionSource source) {
            if (capacity == used || claimed != null && claimed != key)
                return 0;
            long previous = added == null ? used : added.getAmount(key);
            if (previous > 0) {
                amount = mount.insert(key, previous + amount, Actionable.SIMULATE, source) - previous;
                if (amount <= 0)
                    return 0;
            }
            if (added != null) {
                amount = Math.min(amount, capacity - used);
                added.addTo(key, amount);
                used += amount;
            } else if (target instanceof BasicCellInventory cell) {
                if (cellSpace == null)
                    cellSpace = cell.new PickupSpace();
                return cellSpace.reserve(key, amount, source);
            } else if (target instanceof ConfigInventory inventory) {
                return reserveInterface(inventory, key, amount);
            } else if (slots != null) {
                return slots.reserve(key, (int) amount);
            } else {
                // An opaque inventory can only safely promise space for one distinct key.
                claimed = key;
                used += amount;
            }
            return amount;
        }

        private long reserveInterface(ConfigInventory inventory, AEItemKey key, long amount) {
            long left = amount;
            for (int i = 0; i < interfaceKeys.length && left > 0; i++) {
                if (interfaceKeys[i] != null && interfaceKeys[i] != key)
                    continue;
                long reserved = interfaceAmounts[i];
                long accepted = inventory.insert(i, key, reserved + left, Actionable.SIMULATE);
                if (accepted > reserved) {
                    interfaceKeys[i] = key;
                    interfaceAmounts[i] = accepted;
                    left -= accepted - reserved;
                }
            }
            return amount - left;
        }
    }

    /** Replay actual insertion order, sharing reservations across all paths to the same inventory. */
    public boolean canInsertAll(List<ItemStack> drops, IActionSource source) {
        var reservations = new Reference2ReferenceOpenHashMap<Object, PickupSpace>(2);
        for (var drop : drops) {
            var key = AEItemKey.of(drop);
            int count = drop.getCount();
            if (key == null || reservePickup(key, count, source, reservations) != count)
                return false;
        }
        return true;
    }

    private long reservePickup(AEItemKey key, long amount, IActionSource source,
            Reference2ReferenceOpenHashMap<Object, PickupSpace> reservations) {
        if (mountsInUse)
            return 0;
        var mounts = getTypeMounts(AEKeyTypes.ITEMS).storages;
        long remaining = amount;
        mountsInUse = true;
        try {
            for (var mount : mounts) {
                if (isQueuedForRemoval(mount))
                    continue;
                var target = mount;
                MEStorage voidDelegate = null;
                while (target instanceof DelegatingMEInventory wrapper) {
                    wrapper.syncDelegate();
                    target = wrapper.getDelegate();
                    if (voidDelegate == null && wrapper instanceof MEInventoryHandler handler
                            && handler.voidsOverflow())
                        voidDelegate = target;
                }
                if (target instanceof CompositeStorage composite)
                    target = composite.forKeyType(AEKeyTypes.ITEMS);
                if (target == null)
                    continue;

                // Check the entire route first, including access restrictions and filters.
                long allowed = mount.insert(key, remaining, Actionable.SIMULATE, source);
                if (allowed <= 0)
                    continue;
                // Voided overflow consumes no space, but another route can reach the same delegate.
                long accepted = voidDelegate == null ? allowed
                        : voidDelegate.insert(key, allowed, Actionable.SIMULATE, source);
                if (target instanceof NetworkStorage network) {
                    if (accepted > 0)
                        accepted = network.reservePickup(key, accepted, source, reservations);
                } else if (accepted > 0 && !(target instanceof StorageCell cell && cell.isInfinite())) {
                    // Separate buses can wrap the same Forge handler in distinct facades.
                    var handler = ExternalStorageFacade.pickupHandler(target);
                    var identity = handler == null ? target.getResourceIdentity() : handler;
                    if (identity == null)
                        identity = target;
                    var space = reservations.get(identity);
                    if (space == null) {
                        space = new PickupSpace(target, handler);
                        reservations.put(identity, space);
                    }
                    accepted = space.reserve(voidDelegate == null ? mount : voidDelegate, target, key, accepted,
                            source);
                }
                remaining -= voidDelegate == null ? accepted : allowed;
                if (remaining == 0)
                    break;
            }
            return amount - remaining;
        } finally {
            mountsInUse = false;
            flushQueuedOperations();
        }
    }

    @Override
    public long insert(AEKey what, long amount, Actionable type, IActionSource src) {
        if (what == null || mountsInUse) {
            return 0;
        }
        var storages = getTypeMounts(what.getType()).storages;
        var size = storages.length;
        var remaining = amount;
        this.mountsInUse = true;
        try {
            for (var i = 0; i < size && remaining > 0; i++) {
                var inv = storages[i];
                if (isQueuedForRemoval(inv)) {
                    continue;
                }
                remaining -= inv.insert(what, remaining, type, src);
            }
        } finally {
            this.mountsInUse = false;
            flushQueuedOperations();
        }
        return amount - remaining;
    }

    private void flushQueuedOperations() {
        var queuedOperations = this.queuedOperations;
        if (queuedOperations != null) {
            this.queuedOperations = null;
            for (var op : queuedOperations) {
                if (op instanceof MountOperation(int priority, MEStorage storage1)) {
                    mount(priority, storage1);
                } else if (op instanceof UnmountOperation(MEStorage storage)) {
                    unmount(storage);
                } else {
                    throw new IllegalStateException("Unknown operation: " + op);
                }
            }
        }
    }

    private boolean isQueuedForRemoval(MEStorage inv) {
        if (queuedOperations != null) {
            for (var queuedOperation : queuedOperations) {
                if (queuedOperation instanceof UnmountOperation(MEStorage storage) && storage == inv) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        if (what == null || mountsInUse) {
            return 0;
        }
        if (StorageQuery.owned() || (!networkLinks.isEmpty() && sharedTopology())) {
            return extractTracked(what, amount, mode, source);
        }
        var storages = getTypeMounts(what.getType()).storages;
        var size = storages.length;
        var extracted = 0L;
        this.mountsInUse = true;
        try {
            for (var i = size - 1; i >= 0 && extracted < amount; i--) {
                var inv = storages[i];
                if (isQueuedForRemoval(inv)) {
                    continue;
                }
                extracted += inv.extract(what, amount - extracted, mode, source);
            }
        } finally {
            this.mountsInUse = false;
            flushQueuedOperations();
        }
        return extracted;
    }

    private long extractTracked(AEKey what, long amount, Actionable mode, IActionSource source) {
        var query = StorageQuery.current();
        var mounts = getTypeMounts(what.getType());
        var storages = mounts.storages;
        var last = storages.length - 1;
        if (query != null && query.extractDepth > 0) {
            if (!query.sameExtract(what, mode)) {
                return extractFrom(what, amount, mode, source, null, storages, null, last);
            }
            if (!query.enter(this)) {
                return 0;
            }
            query.extractDepth++;
            try {
                return extractFrom(what, amount, mode, source, query, storages, mounts.tokens(), last);
            } finally {
                query.extractDepth--;
            }
        }
        if (networkLinks.isEmpty() || !sharedTopology()) {
            return extractFrom(what, amount, mode, source, null, storages, null, last);
        }
        var tokens = mounts.tokens();
        var extracted = 0L;
        var start = last;
        Object firstToken = null;
        var first = last >= 0 ? storages[last] : null;
        // firstMountExclusive 是按优先级最低的那个挂载算出来的，只有过滤后剩下的最低优先级挂载就是它时才成立。
        var firstExclusive = firstMountExclusive
                && first != null
                && first == priorityInventory.getLast().storage;
        if (firstExclusive && !isQueuedForRemoval(first)) {
            this.mountsInUse = true;
            try {
                extracted = first.extract(what, amount, mode, source);
            } finally {
                this.mountsInUse = false;
            }
            if (extracted >= amount) {
                flushQueuedOperations();
                return extracted;
            }
            if (extracted > 0 || StorageQuery.extractsUnfiltered(first)) {
                firstToken = tokens[last];
            }
            start = last - 1;
        }
        query = StorageQuery.acquire();
        query.beginExtract(what, mode);
        try {
            if (firstToken instanceof NetworkStorage network) {
                query.enter(network);
            } else if (firstToken != null && extracted > 0 && mode == Actionable.SIMULATE) {
                query.markDrained(firstToken);
            }
            return extracted + extractFrom(what, amount - extracted, mode, source, query, storages, tokens, start);
        } finally {
            query.endExtract();
            StorageQuery.release();
        }
    }

    private long extractFrom(AEKey what, long amount, Actionable mode, IActionSource source,
            @Nullable StorageQuery query, MEStorage[] storages, @Nullable Object[] tokens, int start) {
        var extracted = 0L;
        var tracked = query != null && mode == Actionable.SIMULATE;
        this.mountsInUse = true;
        try {
            for (int i = start; i >= 0 && extracted < amount; i--) {
                var inv = storages[i];
                if (isQueuedForRemoval(inv)) {
                    continue;
                }
                if (!tracked) {
                    extracted += inv.extract(what, amount - extracted, mode, source);
                    continue;
                }
                var token = query.hasDrained() ? tokens[i] : null;
                if (token != null && query.isDrained(token)) {
                    continue;
                }
                var got = inv.extract(what, amount - extracted, mode, source);
                if (got > 0) {
                    extracted += got;
                    if (token == null)
                        token = tokens[i];
                    if (token != null)
                        query.markDrained(token);
                }
            }
        } finally {
            this.mountsInUse = false;
            flushQueuedOperations();
        }
        return extracted;
    }

    public boolean usesTrackedQuery() {
        return StorageQuery.owned() || (!networkLinks.isEmpty() && sharedTopology());
    }

    public void readMounts(Consumer<MEStorage> visitor) {
        if (getInUse) {
            return;
        }
        getInUse = true;
        try {
            for (int i = 0; i < priorityInventory.size(); i++) {
                visitor.accept(priorityInventory.get(i).storage);
            }
        } finally {
            getInUse = false;
        }
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (getInUse) {
            return;
        }
        if (StorageQuery.owned() || (!networkLinks.isEmpty() && sharedTopology())) {
            getAvailableStacksTracked(out);
            return;
        }
        getInUse = true;
        try {
            priorityInventory.forEach(entry -> entry.storage.getAvailableStacks(out));
        } finally {
            getInUse = false;
        }
    }

    private void getAvailableStacksTracked(KeyCounter out) {
        var query = StorageQuery.current();
        if (query != null && query.readDepth > 0) {
            if (query.needsCache(this)) {
                if (!queryContentReady) {
                    queryContent.clear();
                    fill(queryContent, query);
                    queryContentReady = true;
                    query.filled(this);
                }
                out.addAll(queryContent);
            } else {
                fill(out, query);
            }
            return;
        }
        if (networkLinks.isEmpty() || !sharedTopology()) {
            getInUse = true;
            try {
                priorityInventory.forEach(entry -> entry.storage.getAvailableStacks(out));
            } finally {
                getInUse = false;
            }
            return;
        }
        query = StorageQuery.acquire();
        query.readDepth = 1;
        try {
            scanMounts(query);
            fill(out, query);
        } finally {
            query.readDepth = 0;
            query.endRead();
            StorageQuery.release();
        }
    }

    public static void markTopologyChanged() {
        StorageQuery.topologyChanged();
    }

    public static long topologyVersion() {
        return StorageQuery.topologyVersion();
    }

    private boolean sharedTopology() {
        var version = StorageQuery.topologyVersion();
        if (topologyVersion != version) {
            var mounts = priorityInventory;
            var size = mounts.size();
            var reached = StorageQuery.reachCounts(this);
            topologyShared = StorageQuery.anyShared(reached);
            firstMountExclusive = size > 0
                    && StorageQuery.exclusiveSubtree(StorageQuery.tokenOf(mounts.get(size - 1).storage), reached);
            topologyVersion = version;
        }
        return topologyShared;
    }

    void forEachMount(Consumer<MEStorage> action) {
        for (var entry : priorityInventory) {
            action.accept(entry.storage);
        }
    }

    private void scanMounts(StorageQuery query) {
        if (!query.scan(this))
            return;
        for (var entry : priorityInventory) {
            var storage = entry.storage;
            if (storage instanceof MEInventoryHandler handler && !handler.allowExtraction)
                continue;
            var token = StorageQuery.tokenOf(storage);
            if (token == null)
                continue;
            query.reach(token, StorageQuery.isTransparent(storage));
            if (token instanceof NetworkStorage nested)
                nested.scanMounts(query);
        }
    }

    private void fill(KeyCounter out, StorageQuery query) {
        getInUse = true;
        try {
            for (var entry : priorityInventory) {
                var storage = entry.storage;
                var token = query.anyShared ? StorageQuery.tokenOf(storage) : null;
                if (token == null || !query.isShared(token)) {
                    storage.getAvailableStacks(out);
                    continue;
                }
                if (query.isFull(token))
                    continue;
                if (query.filterDepth > 0) {
                    storage.getAvailableStacks(out);
                    continue;
                }
                var transparent = StorageQuery.isTransparent(storage);
                if (transparent && !query.hasEmitted(token)) {
                    storage.getAvailableStacks(out);
                    query.markFull(token);
                    continue;
                }
                var temp = query.borrow();
                try {
                    storage.getAvailableStacks(temp);
                    query.addOnce(token, temp, out);
                } finally {
                    query.release(temp);
                }
                if (transparent)
                    query.markFull(token);
            }
        } finally {
            getInUse = false;
        }
    }

    void clearQueryContent() {
        queryContent.clear();
        queryContentReady = false;
    }

    @Override
    public KeyCounter getAvailableStacks() {
        var cache = this.cache;
        cache.clear();
        getAvailableStacks(cache);
        return cache;
    }

    @Override
    public Component getDescription() {
        return GuiText.MENetworkStorage.text();
    }

    sealed interface QueuedOperation permits MountOperation, UnmountOperation {
    }

    record MountOperation(int priority, MEStorage storage) implements QueuedOperation {
        public static final Comparator<MountOperation> PRIORITY_SORTER = (a, b) -> Integer.compare(b.priority,
                a.priority);

    }

    private record UnmountOperation(MEStorage storage) implements QueuedOperation {
    }
}

/*
 * The MIT License (MIT)
 *
 * Copyright (c) 2021 TeamAppliedEnergistics
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of
 * the Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
 * IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN
 * CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package appeng.api.stacks;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongLists;
import it.unimi.dsi.fastutil.objects.*;

import appeng.api.config.FuzzyMode;

import com.gto.fastcollection.fastutil.OpenCacheHashSet;

/**
 * Associates a generic value of type T with AE keys and makes key/value pairs searchable with fuzzy mode semantics.
 */
public final class KeyCounter implements Iterable<Reference2LongMap.Entry<AEKey>>, KeyVisitor {

    public static final KeyCounter EMPTY = new KeyCounter();

    private AEKeyLongMap<AEKey> map;

    private Int2ObjectOpenHashMap<VariantCounter> fuzzyMap;

    private boolean fuzzyUpdate;

    public KeyCounter() {
    }

    public KeyCounter(AEKeyLongMap<AEKey> map) {
        this.map = map;
    }

    public static KeyCounter empty() {
        EMPTY.map = null;
        return EMPTY;
    }

    public KeyCounter copy() {
        var copy = new KeyCounter();
        var map = this.map;
        if (map != null) {
            copy.map = map.clone();
        }
        return copy;
    }

    public AEKeyLongMap<AEKey> getMap() {
        if (map == null) {
            return AEKeyLongMap.EMPTY;
        }
        return map;
    }

    public boolean forEachKey(KeyVisitor visitor) {
        if (map == null) {
            return false;
        }
        return map.forEachKey(visitor);
    }

    @Override
    public void forEach(Consumer<? super Reference2LongMap.Entry<AEKey>> consumer) {
        if (map == null) {
            return;
        }
        map.reference2LongEntrySet().fastForEach(consumer);
    }

    public void fastForEach(ObjLongConsumer<AEKey> consumer) {
        if (map == null) {
            return;
        }
        map.fastForEach(consumer);
    }

    public boolean containsFuzzy(AEKey key, FuzzyMode fuzzy) {
        if (map != null) {
            var uid = key.getUid();
            if (uid != 0) {
                if (fuzzyUpdate || fuzzyMap == null) {
                    buildFuzzyMap();
                }
                var map = fuzzyMap.get(uid);
                if (map != null) {
                    return map.containsFuzzy(key, fuzzy);
                }
            } else {
                return map.getOrDefault(key, Long.MIN_VALUE) > Long.MIN_VALUE;
            }
        }
        return false;
    }

    public Set<AEKey> findFuzzyKey(AEKey key, FuzzyMode fuzzy) {
        if (map != null) {
            var uid = key.getUid();
            if (uid != 0) {
                if (fuzzyUpdate || fuzzyMap == null) {
                    buildFuzzyMap();
                }
                var map = fuzzyMap.get(uid);
                if (map != null) {
                    return map.findFuzzyKey(key, fuzzy);
                }
            } else {
                long value = map.getOrDefault(key, Long.MIN_VALUE);
                if (value > Long.MIN_VALUE) {
                    return Collections.singleton(key);
                }
            }
        }
        return Collections.emptySet();
    }

    /**
     * Same order and strict stopping rule as summing {@link #findFuzzyValue} for a level emitter. Avoid creating a
     * singleton collection and iterator for the common case of a single stored variant.
     */
    public long getFuzzyAmountUntilAbove(AEKey key, FuzzyMode fuzzy, long limit) {
        if (map == null) {
            return 0;
        }
        int uid = key.getUid();
        if (uid == 0) {
            long value = map.getAmount(key);
            return value == Long.MIN_VALUE ? 0 : value;
        }
        if (fuzzyUpdate || fuzzyMap == null) {
            buildFuzzyMap();
        }
        var variants = fuzzyMap.get(uid);
        if (variants == null) {
            return 0;
        }
        if (variants instanceof VariantCounter.Single single) {
            return single.containsFuzzy(key, fuzzy) ? single.getLongValue() : 0;
        }
        long amount = 0;
        var amounts = variants.findFuzzyValue(key, fuzzy).iterator();
        while (amounts.hasNext()) {
            amount += amounts.nextLong();
            if (amount > limit) {
                break;
            }
        }
        return amount;
    }

    public LongCollection findFuzzyValue(AEKey key, FuzzyMode fuzzy) {
        if (map != null) {
            var uid = key.getUid();
            if (uid != 0) {
                if (fuzzyUpdate || fuzzyMap == null) {
                    buildFuzzyMap();
                }
                var map = fuzzyMap.get(uid);
                if (map != null) {
                    return map.findFuzzyValue(key, fuzzy);
                }
            } else {
                long value = map.getOrDefault(key, Long.MIN_VALUE);
                if (value > Long.MIN_VALUE) {
                    return LongLists.singleton(value);
                }
            }
        }
        return LongLists.EMPTY_LIST;
    }

    public Collection<Object2LongMap.Entry<AEKey>> findFuzzy(AEKey key, FuzzyMode fuzzy) {
        if (map != null) {
            var uid = key.getUid();
            if (uid != 0) {
                if (fuzzyUpdate || fuzzyMap == null) {
                    buildFuzzyMap();
                }
                var map = fuzzyMap.get(uid);
                if (map != null) {
                    return map.findFuzzy(key, fuzzy);
                }
            } else {
                long value = map.getOrDefault(key, Long.MIN_VALUE);
                if (value > Long.MIN_VALUE) {
                    return Collections.singleton(new VariantCounter.Single(key, value));
                }
            }
        }
        return Collections.emptyList();
    }

    private void buildFuzzyMap() {
        fuzzyUpdate = false;
        if (fuzzyMap == null) {
            fuzzyMap = new Int2ObjectOpenHashMap<>(map.size());
        } else {
            fuzzyMap.clear();
        }
        map.fastForEach((k, v) -> {
            var kuid = k.getUid();
            if (kuid != 0) {
                var vc = fuzzyMap.get(kuid);
                var next = VariantCounter.add(vc, k, v);
                if (next != vc) {
                    fuzzyMap.put(kuid, next);
                }
            }
        });
    }

    public void removeZeros() {
        if (map == null) {
            return;
        }
        var it = map.iterator();
        while (it.hasNext()) {
            if (it.next().getLongValue() == 0) {
                it.remove();
            }
        }
        fuzzyUpdate = true;
    }

    public void removeEmptySubmaps() {
    }

    public void addAll(KeyCounter other) {
        var m = other.map;
        if (m == null || m.isEmpty()) {
            return;
        }
        if (map == null) {
            map = m.clone();
        } else {
            map.addAll(m);
        }
        fuzzyUpdate = true;
    }

    public void removeAll(KeyCounter other) {
        var m = other.map;
        if (m == null || m.isEmpty()) {
            return;
        }
        var size = m.size();
        var map = this.map;
        if (map == null) {
            this.map = map = new AEKeyLongMap<>(size);
        }
        map.removeAll(m);
        fuzzyUpdate = true;
    }

    public void add(AEKey key, long amount) {
        var map = this.map;
        if (map == null) {
            this.map = map = new AEKeyLongMap<>();
        }
        map.addTo(key, amount);
        fuzzyUpdate = true;
    }

    public void remove(AEKey key, long amount) {
        var map = this.map;
        if (map == null) {
            this.map = map = new AEKeyLongMap<>();
        }
        map.addTo(key, -amount);
        fuzzyUpdate = true;
    }

    public long remove(AEKey key) {
        var map = this.map;
        if (map == null) {
            return 0;
        }
        fuzzyUpdate = true;
        return map.removeLong(key);
    }

    public void set(AEKey key, long amount) {
        var map = this.map;
        if (map == null) {
            this.map = map = new AEKeyLongMap<>();
        }
        map.set(key, amount);
        fuzzyUpdate = true;
    }

    public long get(AEKey key) {
        var map = this.map;
        if (map == null) {
            return 0;
        }
        return map.getAmount(key);
    }

    public void reset() {
        var map = this.map;
        if (map == null) {
            return;
        }
        map.reset();
        fuzzyUpdate = true;
    }

    public void clear() {
        var map = this.map;
        if (map == null) {
            return;
        }
        map.clear();
        fuzzyUpdate = true;
    }

    public boolean isEmpty() {
        var map = this.map;
        if (map == null) {
            return true;
        }
        return map.isEmpty();
    }

    public int size() {
        var map = this.map;
        if (map == null) {
            return 0;
        }
        return map.size();
    }

    @Override
    public @NotNull Iterator<Reference2LongMap.Entry<AEKey>> iterator() {
        var map = this.map;
        if (map == null) {
            return Collections.emptyIterator();
        }
        return map.iterator();
    }

    public @Nullable AEKey getFirstKey() {
        var e = getFirstEntry();
        return e != null ? e.getKey() : null;
    }

    @Nullable
    public <T extends AEKey> T getFirstKey(Class<T> keyClass) {
        var e = getFirstEntry(keyClass);
        return e != null ? keyClass.cast(e.getKey()) : null;
    }

    @Nullable
    public Object2LongMap.Entry<AEKey> getFirstEntry() {
        var map = this.map;
        if (map == null) {
            return null;
        }
        for (var e : map) {
            return new VariantCounter.Single(e.getKey(), e.getLongValue());
        }
        return null;
    }

    @Nullable
    public <T extends AEKey> Object2LongMap.Entry<AEKey> getFirstEntry(Class<T> keyClass) {
        var map = this.map;
        if (map == null) {
            return null;
        }
        for (var e : map) {
            if (keyClass.isInstance(e.getKey())) {
                return new VariantCounter.Single(e.getKey(), e.getLongValue());
            }
        }
        return null;
    }

    public Set<AEKey> keySet() {
        var map = this.map;
        if (map == null) {
            return Collections.emptySet();
        }
        return map.keySet();
    }

    public Set<GenericStack> genericStackSet() {
        var map = this.map;
        if (map == null) {
            return Collections.emptySet();
        }
        var keys = new OpenCacheHashSet<GenericStack>(map.size());
        map.fastForEach((k, v) -> keys.add(new GenericStack(k, v)));
        return keys;
    }

    public boolean contains(AEKey key) {
        var map = this.map;
        if (map == null) {
            return false;
        }
        return map.contains(key);
    }

    public void ensureCapacity(int capacity) {
        sized(capacity);
    }

    private AEKeyLongMap<AEKey> sized(int capacity) {
        var map = this.map;
        if (map == null) {
            return this.map = new AEKeyLongMap<>(Math.max(capacity, Hash.DEFAULT_INITIAL_SIZE));
        }
        map.ensureCapacity(capacity);
        return map;
    }

    public void addAll(AEKeyBigMap<AEKey> other) {
        var size = other.size();
        if (size < 1) {
            return;
        }
        var map = sized(size);
        other.fastForEachLong(map::insert);
        fuzzyUpdate = true;
    }

    public void addAll(AEKeyLongMap<AEKey> other) {
        var size = other.size();
        if (size < 1) {
            return;
        }
        var map = sized(size);
        other.fastForEach(map::insert);
        fuzzyUpdate = true;
    }

    public void addAll(int size, Consumer<AEKeyLongMap<AEKey>> consumer) {
        if (size < 1) {
            return;
        }
        var map = sized(size);
        consumer.accept(map);
        fuzzyUpdate = true;
    }

    @Override
    public boolean visit(AEKey key, long amount) {
        var map = this.map;
        if (map == null) {
            this.map = map = new AEKeyLongMap<>();
        }
        map.insert(key, amount);
        fuzzyUpdate = true;
        return false;
    }
}

package appeng.me.service.helpers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.google.common.collect.Iterators;

import org.jetbrains.annotations.Nullable;

import it.unimi.dsi.fastutil.objects.*;

import appeng.api.config.FuzzyMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyIntMap;
import appeng.api.stacks.AEKeyObjectMap;
import appeng.api.stacks.AEKeySet;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AEKeyFilter;
import appeng.hooks.ticking.TickHandler;

import com.gto.fastcollection.fastutil.O2OOpenCacheHashMap;
import com.gto.fastcollection.fastutil.OpenCacheHashSet;

/**
 * Keeps track of the crafting patterns in the network, and related information.
 */
public class NetworkCraftingProviders {

    private final Map<IGridNode, ProviderState> craftingProviders = new Reference2ObjectOpenHashMap<>();
    private final Object2ObjectOpenHashMap<IPatternDetails, CraftingProviderList> craftingMethods = new O2OOpenCacheHashMap<>();
    private final AEKeyObjectMap<AEKey, PatternsForKey> craftableItems = new AEKeyObjectMap<>();
    /**
     * Used for looking up craftable alternatives using fuzzy search (i.e. ignore NBT).
     */
    private final KeyCounter craftableItemsList = new KeyCounter();
    private final AEKeyIntMap<AEKey> emitableItems = new AEKeyIntMap<>();

    private final Set<AEKey> craftableKeys = craftableItems.keySet();
    private final Set<AEKey> emittableKeys = emitableItems.keySet();

    private long lastModifiedOnTick = TickHandler.INSTANCE.getCurrentTick();
    private volatile long revision;
    @Nullable
    private volatile PlanningSnapshot planningSnapshot;

    public void addProvider(IGridNode node) {
        var provider = node.getService(ICraftingProvider.class);
        if (provider != null) {
            if (craftingProviders.containsKey(node)) {
                throw new IllegalArgumentException("Duplicate crafting provider registration for node " + node);
            }
            var state = new ProviderState(provider);
            state.mount(this);
            craftingProviders.put(node, state);
            setLastModifiedOnTick();
        }
    }

    public void removeProvider(IGridNode node) {
        var provider = node.getService(ICraftingProvider.class);
        if (provider != null) {
            var state = craftingProviders.remove(node);
            if (state != null) {
                state.unmount(this);
                setLastModifiedOnTick();
            }
        }
    }

    public Set<AEKey> getCraftables(AEKeyFilter filter) {
        var result = new AEKeySet<AEKey>();

        // add craftable items!
        this.craftableItems.keySet().forEach(stack -> {
            if (filter.matches(stack)) {
                result.add(stack);
            }
        });

        this.emitableItems.keySet().forEach(stack -> {
            if (filter.matches(stack)) {
                result.add(stack);
            }
        });

        return result;
    }

    public Set<AEKey> getCraftableKeys() {
        return craftableKeys;
    }

    public Set<AEKey> getEmittableKeys() {
        return emittableKeys;
    }

    public Collection<IPatternDetails> getCraftingFor(AEKey whatToCraft) {
        var patterns = this.craftableItems.get(whatToCraft);
        if (patterns != null) {
            return patterns.getSortedPatterns();
        }
        return Collections.emptyList();
    }

    @Nullable
    public AEKey getFuzzyCraftable(AEKey whatToCraft, AEKeyFilter filter) {
        for (var fuzzy : craftableItemsList.findFuzzyKey(whatToCraft, FuzzyMode.IGNORE_ALL)) {
            if (filter.matches(fuzzy)) {
                return fuzzy;
            }
        }
        return null;
    }

    public boolean canEmitFor(AEKey someItem) {
        return this.emitableItems.containsKey(someItem);
    }

    public Iterable<ICraftingProvider> getMediums(IPatternDetails key) {
        var mediumList = this.craftingMethods.get(key);
        return Objects.requireNonNullElse(mediumList, Collections.emptyList());
    }

    private static class CraftingProviderList implements Iterable<ICraftingProvider> {
        private final List<ICraftingProvider> providers = new ArrayList<>();
        /**
         * Cycling iterator for round-robin. Has to be refreshed after every addition or removal to providers to prevent
         * CMEs.
         */
        private Iterator<ICraftingProvider> cycleIterator = Iterators.cycle(providers);

        private void add(ICraftingProvider provider) {
            providers.add(provider);
            cycleIterator = Iterators.cycle(providers);
        }

        private void remove(ICraftingProvider provider) {
            providers.remove(provider);
            cycleIterator = Iterators.cycle(providers);
        }

        @Override
        public Iterator<ICraftingProvider> iterator() {
            return Iterators.limit(cycleIterator, providers.size());
        }
    }

    public static class ProviderState {
        private final ICraftingProvider provider;
        private final AEKeySet<AEKey> emitableItems;
        private final List<IPatternDetails> patterns;
        private final int priority;

        private ProviderState(ICraftingProvider provider) {
            this.provider = provider;
            this.emitableItems = new AEKeySet<>(provider.getEmitableItems());
            this.patterns = new ArrayList<>(provider.getAvailablePatterns());
            this.priority = provider.getPatternPriority();
        }

        private void mount(NetworkCraftingProviders methods) {
            for (var emitable : emitableItems) {
                methods.emitableItems.addTo(emitable, 1);
            }
            for (var pattern : patterns) {
                // output -> pattern (for simulation)
                var primaryOutput = pattern.getPrimaryOutput();

                methods.craftableItemsList.add(primaryOutput.what(), 1);

                var patternsForKey = methods.craftableItems.computeIfAbsent(primaryOutput.what(),
                        k -> new PatternsForKey());
                patternsForKey.add(new PatternInfo(pattern, this));

                // pattern -> method (for execution)
                methods.craftingMethods.computeIfAbsent(pattern, d -> new CraftingProviderList()).add(provider);
            }
        }

        private void unmount(NetworkCraftingProviders methods) {
            for (var emitable : emitableItems) {
                if (methods.emitableItems.addTo(emitable, -1) == 1) {
                    methods.emitableItems.removeInt(emitable);
                }
            }
            for (var pattern : patterns) {
                var primaryOutput = pattern.getPrimaryOutput();

                methods.craftableItemsList.remove(primaryOutput.what(), 1);

                methods.craftableItems.computeIfPresent(primaryOutput.what(), (key, patternsForKey) -> {
                    patternsForKey.remove(new PatternInfo(pattern, this));
                    return patternsForKey.patterns.isEmpty() ? null : patternsForKey;
                });

                methods.craftingMethods.computeIfPresent(pattern, (pat, list) -> {
                    list.remove(provider);
                    return list.providers.isEmpty() ? null : list;
                });
            }
        }

        public List<IPatternDetails> getPatterns() {
            return patterns;
        }

    }

    private static class PatternsForKey {
        private static final Comparator<PatternInfo> PRIORITY_DESC = (a, b) -> Integer.compare(b.state.priority,
                a.state.priority);

        private final Set<PatternInfo> patterns = new HashSet<>();
        private volatile List<IPatternDetails> sortedPatterns = Collections.emptyList();

        private void add(PatternInfo info) {
            if (patterns.add(info)) {
                rebuildSortedPatterns();
            }
        }

        private void remove(PatternInfo info) {
            if (patterns.remove(info)) {
                rebuildSortedPatterns();
            }
        }

        private void rebuildSortedPatterns() {
            int size = patterns.size();
            if (size == 0) {
                sortedPatterns = Collections.emptyList();
                return;
            }
            if (size == 1) {
                sortedPatterns = List.of(patterns.iterator().next().pattern);
                return;
            }
            var sorted = new ObjectArrayList<PatternInfo>(patterns);
            sorted.sort(PRIORITY_DESC);
            var seen = new OpenCacheHashSet<IPatternDetails>(sorted.size());
            var result = new ObjectArrayList<IPatternDetails>(sorted.size());
            for (int i = 0; i < sorted.size(); i++) {
                var pattern = sorted.get(i).pattern;
                if (seen.add(pattern)) {
                    result.add(pattern);
                }
            }
            // Publish complete snapshot once on server thread; async planners read lock-free without CME.
            sortedPatterns = result;
        }

        private List<IPatternDetails> getSortedPatterns() {
            return sortedPatterns;
        }
    }

    private record PatternInfo(IPatternDetails pattern, ProviderState state) {
    }

    private void setLastModifiedOnTick() {
        lastModifiedOnTick = TickHandler.INSTANCE.getCurrentTick();
        revision++;
        planningSnapshot = null;
    }

    public long getRevision() {
        return revision;
    }

    /**
     * Returns an immutable planning snapshot published via a single volatile reference so off-thread crafting planners
     * never read mutable provider maps concurrently. Call from the server thread before dispatching an async
     * calculation.
     */
    public PlanningSnapshot getPlanningSnapshot() {
        var snap = this.planningSnapshot;
        if (snap != null) {
            return snap;
        }
        var craftables = new AEKeyObjectMap<AEKey, List<IPatternDetails>>(this.craftableItems.size());
        for (var it = this.craftableItems.reference2ObjectEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            var list = entry.getValue().getSortedPatterns();
            if (!list.isEmpty()) {
                craftables.put(entry.getKey(), list);
            }
        }
        var emittables = new AEKeySet<AEKey>(this.emitableItems.size());
        emittables.addAll(this.emitableItems.keySet());
        snap = new PlanningSnapshot(this.revision, craftables, emittables);
        this.planningSnapshot = snap;
        return snap;
    }

    public static final class PlanningSnapshot {
        private final long revision;
        private final AEKeyObjectMap<AEKey, List<IPatternDetails>> craftables;
        private final AEKeySet<AEKey> emittables;

        PlanningSnapshot(long revision, AEKeyObjectMap<AEKey, List<IPatternDetails>> craftables,
                AEKeySet<AEKey> emittables) {
            this.revision = revision;
            this.craftables = craftables;
            this.emittables = emittables;
        }

        public long revision() {
            return revision;
        }

        public List<IPatternDetails> getCraftingFor(AEKey what) {
            var list = craftables.get(what);
            return list != null ? list : Collections.emptyList();
        }

        public AEKeySet<AEKey> emittableKeys() {
            return emittables;
        }
    }

    /**
     * @see TickHandler#getCurrentTick()
     */
    public long getLastModifiedOnTick() {
        return lastModifiedOnTick;
    }

    public Map<IGridNode, ProviderState> getCraftingProviders() {
        return craftingProviders;
    }
}

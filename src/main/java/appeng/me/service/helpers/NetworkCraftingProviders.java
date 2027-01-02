package appeng.me.service.helpers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.google.common.collect.ImmutableList;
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
    @Nullable
    private AEKeySet<AEKey> pendingCraftableChanges;
    private int pendingCraftableCapacity;

    private long lastModifiedOnTick = TickHandler.INSTANCE.getCurrentTick();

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

    // Only transitions of the union of pattern outputs and emitters count. Two transitions
    // before the next notification cancel out, including a provider being unmounted and remounted.
    private void toggleCraftable(AEKey key, int expected) {
        // A set sized for a smaller provider would shrink again as each refresh cancels out.
        if (pendingCraftableChanges == null
                || expected > pendingCraftableCapacity && pendingCraftableChanges.isEmpty()) {
            pendingCraftableChanges = new AEKeySet<>(expected);
            pendingCraftableCapacity = expected;
        }
        if (!pendingCraftableChanges.add(key)) {
            pendingCraftableChanges.remove(key);
        }
    }

    /**
     * Detach the current batch before invoking watchers. Updates triggered by a watcher belong to the next batch.
     */
    @Nullable
    public AEKeySet<AEKey> takeCraftableChanges() {
        if (pendingCraftableChanges == null || pendingCraftableChanges.isEmpty()) {
            return null;
        }
        var changes = pendingCraftableChanges;
        pendingCraftableChanges = null;
        pendingCraftableCapacity = 0;
        return changes;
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

    public boolean hasPattern(IPatternDetails pattern) {
        return craftingMethods.containsKey(pattern);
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
                if (methods.emitableItems.addTo(emitable, 1) == 0 && !methods.craftableItems.containsKey(emitable)) {
                    methods.toggleCraftable(emitable, emitableItems.size());
                }
            }
            for (var pattern : patterns) {
                // output -> pattern (for simulation)
                var primaryOutput = pattern.getPrimaryOutput();

                methods.craftableItemsList.add(primaryOutput.what(), 1);

                var patternsForKey = methods.craftableItems.computeIfAbsent(primaryOutput.what(),
                        k -> new PatternsForKey());
                if (patternsForKey.patterns.isEmpty() && !methods.emitableItems.containsKey(primaryOutput.what())) {
                    methods.toggleCraftable(primaryOutput.what(), patterns.size());
                }
                patternsForKey.add(new PatternInfo(pattern, this));

                // pattern -> method (for execution)
                methods.craftingMethods.computeIfAbsent(pattern, d -> new CraftingProviderList()).add(provider);
            }
        }

        private void unmount(NetworkCraftingProviders methods) {
            for (var emitable : emitableItems) {
                if (methods.emitableItems.addTo(emitable, -1) == 1) {
                    methods.emitableItems.removeInt(emitable);
                    if (!methods.craftableItems.containsKey(emitable)) {
                        methods.toggleCraftable(emitable, emitableItems.size());
                    }
                }
            }
            for (var pattern : patterns) {
                var primaryOutput = pattern.getPrimaryOutput();

                methods.craftableItems.computeIfPresent(primaryOutput.what(), (key, patternsForKey) -> {
                    patternsForKey.remove(new PatternInfo(pattern, this));
                    if (patternsForKey.patterns.isEmpty()) {
                        if (!methods.emitableItems.containsKey(key)) {
                            methods.toggleCraftable(key, patterns.size());
                        }
                        methods.craftableItemsList.remove(key);
                        return null;
                    }
                    methods.craftableItemsList.remove(key, 1);
                    return patternsForKey;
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

        private final OpenCacheHashSet<PatternInfo> patterns = new OpenCacheHashSet<>();
        private volatile List<IPatternDetails> sortedPatterns = Collections.emptyList();

        private synchronized void add(PatternInfo info) {
            if (patterns.add(info)) {
                sortedPatterns = null;
            }
        }

        private synchronized void remove(PatternInfo info) {
            if (patterns.remove(info)) {
                sortedPatterns = null;
            }
        }

        private synchronized List<IPatternDetails> rebuildSortedPatterns() {
            if (sortedPatterns != null) {
                return sortedPatterns;
            }
            int size = patterns.size();
            if (size == 0) {
                return sortedPatterns = Collections.emptyList();
            }
            if (size == 1) {
                return sortedPatterns = List.of(patterns.iterator().next().pattern);
            }
            var sorted = new ObjectArrayList<PatternInfo>(patterns);
            sorted.sort(PRIORITY_DESC);
            var seen = new OpenCacheHashSet<IPatternDetails>(sorted.size());
            var result = ImmutableList.<IPatternDetails>builderWithExpectedSize(sorted.size());
            for (int i = 0; i < sorted.size(); i++) {
                var pattern = sorted.get(i).pattern;
                if (seen.add(pattern)) {
                    result.add(pattern);
                }
            }
            return sortedPatterns = result.build();
        }

        private List<IPatternDetails> getSortedPatterns() {
            var snapshot = sortedPatterns;
            return snapshot != null ? snapshot : rebuildSortedPatterns();
        }
    }

    private record PatternInfo(IPatternDetails pattern, ProviderState state) {
    }

    private void setLastModifiedOnTick() {
        lastModifiedOnTick = TickHandler.INSTANCE.getCurrentTick();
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

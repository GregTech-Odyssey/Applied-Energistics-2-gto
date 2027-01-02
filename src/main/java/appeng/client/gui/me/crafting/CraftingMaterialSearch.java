package appeng.client.gui.me.crafting;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyObjectMap;

/**
 * Filters immutable crafting entry snapshots without changing the complete plan or CPU status.
 */
final class CraftingMaterialSearch<T> {
    private final Function<T, AEKey> keyExtractor;
    private AEKeyObjectMap<AEKey, String> names = new AEKeyObjectMap<>();
    private AEKeyObjectMap<AEKey, String> nextNames = new AEKeyObjectMap<>();
    private final ObjectArrayList<T> matches = new ObjectArrayList<>();
    private List<T> lastEntries = Collections.emptyList();
    private String searchTerm = "";
    private boolean dirty;

    CraftingMaterialSearch(Function<T, AEKey> keyExtractor) {
        this.keyExtractor = keyExtractor;
    }

    void setSearchTerm(String searchTerm) {
        var normalized = searchTerm.strip().toLowerCase(Locale.ROOT);
        if (!this.searchTerm.equals(normalized)) {
            this.searchTerm = normalized;
            if (normalized.isEmpty()) {
                names.clear();
                matches.clear();
                lastEntries = Collections.emptyList();
            }
            dirty = true;
        }
    }

    List<T> filter(List<T> entries) {
        if (searchTerm.isEmpty()) {
            return entries;
        }
        if (dirty || entries != lastEntries) {
            // CPU updates replace the list even when most materials are unchanged.
            boolean newSnapshot = entries != lastEntries;
            if (newSnapshot) {
                nextNames.ensureCapacity(entries.size());
            }
            matches.clear();
            matches.ensureCapacity(entries.size());
            for (int i = 0; i < entries.size(); i++) {
                var entry = entries.get(i);
                var key = keyExtractor.apply(entry);
                if (key == null) {
                    continue;
                }
                var name = names.get(key);
                if (name == null) {
                    name = key.getDisplayName().getString().toLowerCase(Locale.ROOT);
                }
                if (newSnapshot) {
                    nextNames.put(key, name);
                }
                if (name.contains(searchTerm)) {
                    matches.add(entry);
                }
            }
            if (newSnapshot) {
                names.clear();
                var oldNames = names;
                names = nextNames;
                nextNames = oldNames;
            }
            lastEntries = entries;
            dirty = false;
        }
        return matches;
    }
}

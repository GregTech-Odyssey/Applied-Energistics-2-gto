package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.hooks.ticking.TickHandler;

class AvailableStacksCacheTest {
    private final long savedTick = TickHandler.INSTANCE.tickCounter;
    private final AEKey first = mock(AEKey.class);
    private final AEKey second = mock(AEKey.class);
    private final KeyCounter contents = new KeyCounter();
    private final MEStorage.AvailableStacksCache cache = new MEStorage.AvailableStacksCache(
            out -> out.addAll(contents));

    @AfterEach
    void restoreTick() {
        TickHandler.INSTANCE.tickCounter = savedTick;
    }

    @Test
    void pendingIteratorSurvivesCellBeingEmptied() {
        cache.setTickUpdate(false);
        contents.add(first, 35);
        contents.add(second, 9876543210L);
        var snapshot = cache.getAvailableStacksCache();
        var entries = snapshot.iterator();
        var seen = new KeyCounter();
        var entry = entries.next();
        seen.add(entry.getKey(), entry.getLongValue());

        contents.clear();
        cache.markAsDirty(first);
        assertSame(snapshot, cache.getAvailableStacksCache());
        TickHandler.INSTANCE.tickCounter++;
        var empty = cache.getAvailableStacksCache();
        assertTrue(empty.isEmpty());
        TickHandler.INSTANCE.tickCounter++;
        assertSame(empty, cache.getAvailableStacksCache());

        entry = entries.next();
        seen.add(entry.getKey(), entry.getLongValue());
        assertFalse(entries.hasNext());
        assertEquals(35, seen.get(first));
        assertEquals(9876543210L, seen.get(second));
    }

    @Test
    void refreshKeepsLastCompleteSnapshotVisibleToNestedReads() {
        TickHandler.INSTANCE.tickCounter = 0;
        cache.invalidateCache();
        cache.setAdder(out -> {
            out.add(first, 1);
            assertTrue(cache.getAvailableStacksCache().isEmpty());
        });
        var original = cache.getAvailableStacksCache();
        assertEquals(1, original.get(first));

        TickHandler.INSTANCE.tickCounter++;
        cache.setAdder(out -> {
            out.add(second, 2);
            assertSame(original, cache.getAvailableStacksCache());
        });
        assertEquals(2, cache.getAvailableStacksCache().get(second));
        assertEquals(1, original.get(first));
    }

    @Test
    void failedRefreshLeavesTheSnapshotInvalidUntilTheNextRead() {
        cache.setTickUpdate(false);
        contents.add(first, 12);
        var original = cache.getAvailableStacksCache();
        long version = cache.getVersion();

        cache.markAsDirty(first);
        TickHandler.INSTANCE.tickCounter++;
        var failure = new IllegalStateException();
        cache.setAdder(out -> {
            out.add(second, 1);
            assertSame(original, cache.getAvailableStacksCache());
            assertEquals(version, cache.getVersion());
            throw failure;
        });
        assertSame(failure, assertThrows(IllegalStateException.class, cache::getAvailableStacksCache));
        assertEquals(-1, cache.getVersion());

        cache.setAdder(out -> out.add(first, 24));
        var refreshed = cache.getAvailableStacksCache();
        assertEquals(24, refreshed.get(first));
        assertEquals(0, refreshed.get(second));
        assertEquals(12, original.get(first));
        assertTrue(cache.getVersion() > version);
        TickHandler.INSTANCE.tickCounter++;
        assertSame(refreshed, cache.getAvailableStacksCache());
    }

    @Test
    void explicitRefreshDetectsChangesWithoutMutatingEarlierResults() {
        contents.add(first, 12);
        assertTrue(cache.updateCache());
        var original = cache.getAvailableStacksCache();
        assertFalse(cache.updateCache());
        contents.set(first, 24);
        assertTrue(cache.updateCache());
        assertEquals(12, original.get(first));
        var changed = cache.getAvailableStacksCache();
        contents.clear();
        contents.add(second, 24);
        assertTrue(cache.updateCache());
        assertEquals(24, changed.get(first));
        assertEquals(24, cache.getAvailableStacksCache().get(second));
    }
}

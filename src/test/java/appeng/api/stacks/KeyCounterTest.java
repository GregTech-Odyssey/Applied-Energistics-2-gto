package appeng.api.stacks;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import appeng.api.config.FuzzyMode;

class KeyCounterTest {
    @Test
    void releasesRemovedVariantsWithoutWaitingForAnotherLookup() throws ReflectiveOperationException {
        var first = mock(AEKey.class);
        var second = mock(AEKey.class);
        when(first.getUid()).thenReturn(1);
        when(second.getUid()).thenReturn(2);
        var counter = new KeyCounter();
        counter.add(first, 2);
        counter.add(second, 5);
        counter.containsFuzzy(first, FuzzyMode.IGNORE_ALL);

        // A public fuzzy lookup would rebuild the index and mask retained references.
        var field = KeyCounter.class.getDeclaredField("fuzzyMap");
        field.setAccessible(true);
        var index = (Int2ObjectOpenHashMap<?>) field.get(counter);
        assertEquals(2, index.size());
        counter.remove(first, 2);
        counter.removeZeros();
        assertFalse(index.containsKey(1));
        assertEquals(5, counter.get(second));
        counter.clear();
        assertTrue(index.isEmpty());
        counter.add(second, 4);
        counter.containsFuzzy(second, FuzzyMode.IGNORE_ALL);
        assertTrue(index.containsKey(2));
        counter.remove(second);
        assertTrue(index.isEmpty());
    }
}

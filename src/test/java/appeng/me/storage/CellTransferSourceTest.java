package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.KeyTypedStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.SupplierStorage;
import appeng.me.helpers.BaseActionSource;
import appeng.me.helpers.CellTransferSource;

class CellTransferSourceTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void filtersIndividualEndpointsOfSuppliedMixedStorage() {
        var source = new CellTransferSource(() -> null);
        var item = mock(AEItemKey.class);
        var fluid = mock(AEFluidKey.class);
        var items = mock(MEStorage.class);
        var fluids = mock(MEStorage.class);
        when(fluids.isInfinite()).thenReturn(true);
        var mixed = new ExtractableOnlyStorage(new CompositeStorage(items, fluids));
        var storage = new SupplierStorage(() -> mixed);
        assertTrue(storage.isInfinite());
        assertFalse(NetworkStorage.skipInfinite(storage, source));
        for (var mode : Actionable.values()) {
            when(items.insert(item, 8, mode, source)).thenReturn(7L);
            when(items.extract(item, 8, mode, source)).thenReturn(6L);
            assertEquals(7, storage.insert(item, 8, mode, source));
            assertEquals(6, storage.extract(item, 8, mode, source));
            assertEquals(0, storage.insert(fluid, 8, mode, source));
            assertEquals(0, storage.extract(fluid, 8, mode, source));
            verify(fluids, never()).insert(fluid, 8, mode, source);
            verify(fluids, never()).extract(fluid, 8, mode, source);
        }
        storage.extract(fluid, 8, Actionable.MODULATE, BaseActionSource.EMPTY);
        verify(fluids).extract(fluid, 8, Actionable.MODULATE, BaseActionSource.EMPTY);
    }

    @Test
    void extractableOnlyViewStillSkipsInfiniteLeaves() {
        var source = new CellTransferSource(() -> null);
        var item = mock(AEItemKey.class);
        var leaf = mock(KeyTypedStorage.class);
        when(leaf.isInfinite()).thenReturn(true);
        var view = new ExtractableOnlyStorage(leaf);
        for (var mode : Actionable.values()) {
            assertEquals(0, view.insert(item, 8, mode, source));
            assertEquals(0, view.extract(item, 8, mode, source));
            verify(leaf, never()).insert(item, 8, mode, source);
            verify(leaf, never()).extract(item, 8, mode, source);
        }
    }

    @Test
    void checksTheCurrentSupplierDelegateBeforeForwarding() {
        var source = new CellTransferSource(() -> null);
        var item = mock(AEItemKey.class);
        var finite = mock(MEStorage.class);
        var infinite = mock(MEStorage.class);
        when(infinite.isInfinite()).thenReturn(true);
        when(finite.insert(item, 8, Actionable.SIMULATE, source)).thenReturn(8L);
        var delegate = new AtomicReference<>(finite);
        var storage = new SupplierStorage(delegate::get);
        assertEquals(8, storage.insert(item, 8, Actionable.SIMULATE, source));
        delegate.set(infinite);
        assertEquals(0, storage.insert(item, 8, Actionable.MODULATE, source));
        verify(infinite, never()).insert(item, 8, Actionable.MODULATE, source);
    }
}

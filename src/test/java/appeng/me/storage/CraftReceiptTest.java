package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.*;
import appeng.api.storage.MEStorage;
import appeng.me.service.helpers.CraftingServiceStorage;

class CraftReceiptTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void multipleClaimsCannotOverflowOrDuplicateStorageReceipts() {
        var key = mock(AEKey.class);
        doReturn(mock(AEKeyType.class)).when(key).getType();
        var net = new NetworkStorage();
        var credited = new AtomicLong();
        net.mount(100, new CraftingServiceStorage(null) {
            public long insert(AEKey k, long n, Actionable mode, IActionSource s) {
                net.confirmCraftingOnStorage(-1, (x, c) -> fail("negative claim"), mode);
                net.confirmCraftingOnStorage(0, (x, c) -> fail("zero claim"), mode);
                net.confirmCraftingOnStorage(n, (x, c) -> credited.addAndGet(c), mode);
                net.confirmCraftingOnStorage(n, (x, c) -> fail("duplicate credit"), mode);
                return 1;
            }
        });
        net.mount(0, new MEStorage() {
            public boolean supportsKeyType(AEKeyType<?> type) {
                return true;
            }

            public int operationTime() {
                return 1;
            }

            public Component getDescription() {
                return Component.empty();
            }

            public long insert(AEKey k, long n, Actionable mode, IActionSource src) {
                return n;
            }
        });
        assertEquals(Long.MAX_VALUE, net.insert(key, Long.MAX_VALUE, Actionable.SIMULATE, IActionSource.empty()));
        assertEquals(0, credited.get());
        assertEquals(Long.MAX_VALUE, net.insert(key, Long.MAX_VALUE, Actionable.MODULATE, IActionSource.empty()));
        assertEquals(Long.MAX_VALUE - 1, credited.get());
    }

    @Test
    void proxyReportingLessThanChildCpuDoesNotIncreaseParentReservation() {
        var key = mock(AEKey.class);
        doReturn(mock(AEKeyType.class)).when(key).getType();
        var parent = new NetworkStorage();
        var child = new NetworkStorage();
        var credited = new AtomicLong();
        parent.mount(100, new CraftingServiceStorage(null) {
            public long insert(AEKey k, long n, Actionable mode, IActionSource s) {
                parent.confirmCraftingOnStorage(2, (x, c) -> credited.addAndGet(c), mode);
                return 0;
            }
        });
        child.mount(100, new CraftingServiceStorage(null) {
            public long insert(AEKey k, long n, Actionable mode, IActionSource s) {
                return n;
            }
        });
        parent.mount(50, new DelegatingMEInventory(child) {
            public long insert(AEKey k, long n, Actionable mode, IActionSource s) {
                return Math.min(1, super.insert(k, n, mode, s));
            }
        });
        var storage = mock(MEStorage.class);
        when(storage.supportsKeyType(any())).thenReturn(true);
        when(storage.insert(eq(key), anyLong(), eq(Actionable.MODULATE), any())).thenReturn(2L);
        parent.mount(0, storage);
        assertEquals(3, parent.insert(key, 8, Actionable.MODULATE, IActionSource.empty()));
        assertEquals(2, credited.get());
    }
}

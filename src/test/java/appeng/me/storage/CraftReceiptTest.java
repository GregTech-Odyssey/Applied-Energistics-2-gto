package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.atomic.AtomicLong;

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
    @Test
    void multipleClaimsCannotOverflowOrDuplicateStorageReceipts() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var key = mock(AEKey.class);
        doReturn(mock(AEKeyType.class)).when(key).getType();
        var net = new NetworkStorage();
        var credited = new AtomicLong();
        net.mount(100, new CraftingServiceStorage(null) {
            public long insert(AEKey k, long n, Actionable mode, IActionSource s) {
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
}

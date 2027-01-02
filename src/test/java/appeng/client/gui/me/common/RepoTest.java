package appeng.client.gui.me.common;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import appeng.api.stacks.AEKey;
import appeng.client.gui.widgets.ISortSource;
import appeng.menu.me.common.GridInventoryEntry;

class RepoTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void serialOnlyUpdatesKeepTheCraftableIndexInSync() {
        var repo = new Repo(() -> 0, ISortSource.DEFAULT);
        var key = mock(AEKey.class, withSettings().useConstructor());
        repo.handleUpdate(true, List.of(new GridInventoryEntry(1, key, 5, 0, true)));
        assertTrue(repo.isCraftable(key));

        repo.handleUpdate(false, List.of(new GridInventoryEntry(1, null, 5, 0, false)));
        assertFalse(repo.getByKey(key).isCraftable());
        assertFalse(repo.isCraftable(key));

        repo.handleUpdate(false, List.of(new GridInventoryEntry(1, null, 0, 0, true)));
        assertTrue(repo.isCraftable(key));
        assertSame(key, repo.getByKey(key).getWhat());
        repo.handleUpdate(false, List.of(new GridInventoryEntry(1, null, 0, 0, false)));
        assertTrue(repo.getCraftableKeys().isEmpty());
        assertNull(repo.getByKey(key));
    }
}

package appeng.me.storage;

import org.jetbrains.annotations.Nullable;

import net.minecraft.network.chat.Component;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.KeyCounter;
import appeng.api.stacks.KeyVisitor;
import appeng.api.storage.KeyTypedStorage;
import appeng.me.helpers.CellTransferSource;

public final class ExtractableOnlyStorage implements CellTransferSource.ForwardingStorage {

    private final KeyTypedStorage storage;

    public ExtractableOnlyStorage(KeyTypedStorage storage) {
        this.storage = storage;
    }

    public KeyTypedStorage storage() {
        return storage;
    }

    @Override
    public boolean isInfinite() {
        return storage.isInfinite();
    }

    @Override
    public boolean supportsKeyType(AEKeyType<?> type) {
        return storage.supportsKeyType(type);
    }

    @Override
    public int operationTime() {
        return storage.operationTime();
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, IActionSource source) {
        return NetworkStorage.skipInfinite(storage, source) ? 0 : storage.insert(what, amount, mode, source);
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, IActionSource source) {
        return NetworkStorage.skipInfinite(storage, source) ? 0 : storage.extract(what, amount, mode, source);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        storage.getAvailableStacks(out, true);
    }

    @Override
    public boolean forEachKey(KeyVisitor visitor) {
        return storage.forEachKey(visitor, true);
    }

    @Override
    public Component getDescription() {
        return storage.getDescription();
    }

    @Nullable
    @Override
    public Object getResourceIdentity() {
        return storage.getResourceIdentity();
    }
}

package appeng.api.config;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypes;
import appeng.menu.guisync.PacketWritable;

/**
 * Immutable selection of storage {@link AEKeyType}s used by terminals and import buses. A {@code null} internal set
 * represents all storage types (including types registered later).
 */
public final class KeyTypeSelection implements PacketWritable {
    public static final String NBT_KEY = "keyTypes";
    public static final String NBT_ALL = "all";
    public static final String NBT_TYPES = "types";

    public static final KeyTypeSelection ALL = new KeyTypeSelection((ReferenceOpenHashSet<AEKeyType<?>>) null);
    public static final KeyTypeSelection EMPTY = new KeyTypeSelection(new ReferenceOpenHashSet<>(0));

    @Nullable
    private final ReferenceOpenHashSet<AEKeyType<?>> enabled;
    @Nullable
    private final String[] unresolvedIds;

    private KeyTypeSelection(@Nullable ReferenceOpenHashSet<AEKeyType<?>> enabled) {
        this(enabled, null);
    }

    private KeyTypeSelection(@Nullable ReferenceOpenHashSet<AEKeyType<?>> enabled, @Nullable String[] unresolvedIds) {
        this.enabled = enabled;
        this.unresolvedIds = unresolvedIds != null && unresolvedIds.length > 0 ? unresolvedIds : null;
    }

    public KeyTypeSelection(FriendlyByteBuf buf) {
        if (buf.readBoolean()) {
            this.enabled = null;
        } else {
            int count = buf.readVarInt();
            if (count < 0 || count > Byte.MAX_VALUE + 1) {
                throw new IllegalArgumentException("Invalid key type count: " + count);
            }
            var set = new ReferenceOpenHashSet<AEKeyType<?>>(count);
            for (int i = 0; i < count; i++) {
                var type = AEKeyType.fromRawId(buf.readVarInt());
                if (type != null) {
                    set.add(type);
                }
            }
            this.enabled = set;
        }
        this.unresolvedIds = null;
    }

    public static KeyTypeSelection of(AEKeyType<?>... types) {
        if (types.length == 0) {
            return EMPTY;
        }
        var set = new ReferenceOpenHashSet<AEKeyType<?>>(types.length);
        Collections.addAll(set, types);
        return new KeyTypeSelection(set);
    }

    public static KeyTypeSelection fromEnabled(Set<AEKeyType<?>> types) {
        if (types.isEmpty()) {
            return EMPTY;
        }
        var set = new ReferenceOpenHashSet<AEKeyType<?>>(types.size());
        set.addAll(types);
        return new KeyTypeSelection(set);
    }

    public static KeyTypeSelection fromTypeFilter(TypeFilter filter) {
        return switch (filter) {
            case ALL -> ALL;
            case ITEMS -> of(AEKeyTypes.ITEMS);
            case FLUIDS -> of(AEKeyTypes.FLUIDS);
        };
    }

    public boolean isAll() {
        return enabled == null;
    }

    public boolean isEmpty() {
        return enabled != null && enabled.isEmpty();
    }

    public boolean includes(AEKeyType<?> type) {
        return enabled == null || enabled.contains(type);
    }

    /**
     * Restricts explicit selections to supported types, preserving missing ids and the dynamic all-types preset.
     */
    public KeyTypeSelection filter(Predicate<AEKeyType<?>> supported) {
        if (enabled == null || enabled.isEmpty()) {
            return this;
        }
        ReferenceOpenHashSet<AEKeyType<?>> filtered = null;
        for (var type : enabled) {
            if (!supported.test(type)) {
                if (filtered == null) {
                    filtered = enabled.clone();
                }
                filtered.remove(type);
            }
        }
        if (filtered == null) {
            return this;
        }
        return filtered.isEmpty() && unresolvedIds == null ? EMPTY : new KeyTypeSelection(filtered, unresolvedIds);
    }

    public KeyTypeSelection with(AEKeyType<?> type, boolean selected) {
        if (enabled == null) {
            if (selected) {
                return this;
            }
            var set = new ReferenceOpenHashSet<AEKeyType<?>>();
            for (AEKeyType<?> candidate : AEKeyTypes.getAll()) {
                if (candidate.isStorageType() && candidate != type) {
                    set.add(candidate);
                }
            }
            return set.isEmpty() && unresolvedIds == null ? EMPTY : new KeyTypeSelection(set, unresolvedIds);
        }

        if (enabled.contains(type) == selected) {
            return this;
        }

        var next = enabled.clone();
        if (selected) {
            next.add(type);
            if (unresolvedIds == null) {
                boolean allStorageSelected = true;
                for (AEKeyType<?> candidate : AEKeyTypes.getAll()) {
                    if (candidate.isStorageType() && !next.contains(candidate)) {
                        allStorageSelected = false;
                        break;
                    }
                }
                if (allStorageSelected) {
                    return ALL;
                }
            }
        } else {
            next.remove(type);
        }
        return next.isEmpty() && unresolvedIds == null ? EMPTY : new KeyTypeSelection(next, unresolvedIds);
    }

    public KeyTypeSelection toggle(AEKeyType<?> type) {
        return with(type, !includes(type));
    }

    // Only the server knows the missing types. Explicit all/none selections replace the entire filter.
    public KeyTypeSelection withUnresolvedFrom(KeyTypeSelection previous) {
        if (previous.unresolvedIds == null) {
            return this;
        }
        if (isAll()) {
            // A row edit can select every visible type without selecting future types.
            var visible = new ReferenceOpenHashSet<AEKeyType<?>>();
            for (var type : AEKeyTypes.getAll()) {
                if (type.isStorageType())
                    visible.add(type);
            }
            return new KeyTypeSelection(visible, previous.unresolvedIds);
        }
        return new KeyTypeSelection(enabled, previous.unresolvedIds);
    }

    public TypeFilter toTypeFilter() {
        if (enabled == null) {
            return TypeFilter.ALL;
        }
        if (enabled.size() == 1) {
            if (enabled.contains(AEKeyTypes.ITEMS)) {
                return TypeFilter.ITEMS;
            }
            if (enabled.contains(AEKeyTypes.FLUIDS)) {
                return TypeFilter.FLUIDS;
            }
        }
        return TypeFilter.ALL;
    }

    @Override
    public void writeToPacket(FriendlyByteBuf buf) {
        if (enabled == null) {
            buf.writeBoolean(true);
            return;
        }
        buf.writeBoolean(false);
        buf.writeVarInt(enabled.size());
        for (var type : enabled) {
            buf.writeVarInt(type.getRawId());
        }
    }

    public void writeToNBT(CompoundTag tag) {
        if (enabled == null && unresolvedIds == null) {
            tag.remove(NBT_KEY);
            return;
        }
        var child = new CompoundTag();
        child.putBoolean(NBT_ALL, enabled == null);
        var list = new ListTag();
        if (enabled != null) {
            for (var type : enabled) {
                list.add(StringTag.valueOf(type.getId().toString()));
            }
        }
        if (unresolvedIds != null) {
            for (var rawId : unresolvedIds) {
                list.add(StringTag.valueOf(rawId));
            }
        }
        child.put(NBT_TYPES, list);
        tag.put(NBT_KEY, child);
    }

    public static KeyTypeSelection readFromNBT(CompoundTag tag) {
        if (!tag.contains(NBT_KEY, Tag.TAG_COMPOUND)) {
            if (tag.contains(Settings.TYPE_FILTER.getName(), Tag.TAG_STRING)) {
                try {
                    return fromTypeFilter(TypeFilter.valueOf(tag.getString(Settings.TYPE_FILTER.getName())));
                } catch (IllegalArgumentException ignored) {
                    return ALL;
                }
            }
            return ALL;
        }

        var child = tag.getCompound(NBT_KEY);
        if (child.getBoolean(NBT_ALL)) {
            return ALL;
        }

        var list = child.getList(NBT_TYPES, Tag.TAG_STRING);
        var set = new ReferenceOpenHashSet<AEKeyType<?>>(list.size());
        String[] unresolved = null;
        int unresolvedCount = 0;
        for (int i = 0; i < list.size(); i++) {
            var rawId = list.getString(i);
            var id = ResourceLocation.tryParse(rawId);
            if (id != null) {
                try {
                    set.add(AEKeyTypes.get(id));
                    continue;
                } catch (IllegalArgumentException ignored) {
                    // Preserve unknown key type ids so removing a mod temporarily does not drop user configuration.
                }
            }
            if (unresolved == null) {
                unresolved = new String[list.size() - i];
            }
            unresolved[unresolvedCount++] = rawId;
        }
        String[] trimmed = unresolved == null ? null : Arrays.copyOf(unresolved, unresolvedCount);
        if (set.isEmpty() && trimmed == null) {
            return EMPTY;
        }
        return new KeyTypeSelection(set, trimmed);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof KeyTypeSelection other)) {
            return false;
        }
        if (this.enabled == null || other.enabled == null) {
            return this.enabled == other.enabled && Arrays.equals(this.unresolvedIds, other.unresolvedIds);
        }
        return this.enabled.equals(other.enabled) && Arrays.equals(this.unresolvedIds, other.unresolvedIds);
    }

    @Override
    public int hashCode() {
        return (enabled == null ? 0 : enabled.hashCode()) * 31 + Arrays.hashCode(unresolvedIds);
    }

    @Override
    public String toString() {
        return enabled == null ? "KeyTypeSelection[ALL]" : "KeyTypeSelection" + enabled;
    }
}

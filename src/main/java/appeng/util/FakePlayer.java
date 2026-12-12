package appeng.util;

import java.util.Objects;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

public final class FakePlayer {
    public static UUID DEFAULT_UUID = UUID.fromString("60C173A5-E1E6-4B87-85B1-272CE424521D");

    private static final Reference2ObjectOpenHashMap<Level, net.minecraftforge.common.util.FakePlayer> FAKE_PLAYERS = new Reference2ObjectOpenHashMap<>();

    private FakePlayer() {
    }

    /**
     * DO NOT COPY THE PLAYER ANYWHERE! It will keep the world alive, always call this method if you need it.
     */
    static Player get(ServerLevel level, GameProfile profile) {
        Objects.requireNonNull(level);

        var wrp = FAKE_PLAYERS.get(level);
        if (wrp != null) {
            return wrp;
        }

        var p = new net.minecraftforge.common.util.FakePlayer(level, profile);
        FAKE_PLAYERS.put(level, p);
        return p;
    }

    public static void clearLevel(Level level) {
        FAKE_PLAYERS.remove(level);
    }
}

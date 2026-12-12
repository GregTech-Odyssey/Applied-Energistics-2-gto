package appeng.util;

import java.util.Objects;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.suried.gtoutils.level.SharedFakePlayer;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;

public final class FakePlayer {
    public static UUID DEFAULT_UUID = SharedFakePlayer.PROFILE.getId();

    private FakePlayer() {
    }

    /**
     * DO NOT COPY THE PLAYER ANYWHERE! It will keep the world alive, always call this method if you need it.
     */
    static Player get(ServerLevel level, GameProfile profile) {
        Objects.requireNonNull(level);
        return SharedFakePlayer.get(level);
    }
}

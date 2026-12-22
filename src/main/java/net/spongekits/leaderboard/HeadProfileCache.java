package net.spongekits.leaderboard;

import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Resolves and caches player skins for leaderboard heads without blocking the server thread.
 *
 * <p>Online players use the profile from the player list. For offline players a profile is
 * created with {@link Bukkit#createProfile(UUID, String)} and updated asynchronously with
 * {@link PlayerProfile#update()}. When a lookup finishes, the registered callback runs on the
 * main server thread so open menus can redraw the affected head. Failed lookups are retried
 * after a short delay, so an unreachable skin service cannot cause a request storm.</p>
 */
public final class HeadProfileCache {

    /** How long to wait before trying again after a failed lookup. */
    private static final long RETRY_DELAY_MILLIS = 60_000L;

    private final Plugin plugin;
    /** Completed lookups, keyed by player UUID. */
    private final Map<UUID, PlayerProfile> resolved = new ConcurrentHashMap<>();
    /** Lookups that are running right now. */
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    /** Time before which a failed lookup is not tried again, keyed by player UUID. */
    private final Map<UUID, Long> retryAfter = new ConcurrentHashMap<>();
    private volatile Consumer<UUID> onResolved = uuid -> {
    };

    public HeadProfileCache(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Registers the callback that runs on the main server thread after a lookup finishes.
     */
    public void setOnResolved(Consumer<UUID> callback) {
        this.onResolved = callback;
    }

    /**
     * Returns a profile with skin textures for a player's head, or {@code null} when no
     * textured profile is available yet. Must be called on the main server thread. Offline
     * lookups start in the background; when one completes, {@link #setOnResolved(Consumer)} is
     * notified so the head can be redrawn.
     */
    public PlayerProfile profileFor(UUID uuid, String name) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            PlayerProfile profile = online.getPlayerProfile();
            if (profile.hasTextures()) {
                resolved.put(uuid, profile);
                return profile;
            }
        }
        PlayerProfile cached = resolved.get(uuid);
        if (cached != null) {
            return cached;
        }
        Long retry = retryAfter.get(uuid);
        if (retry != null) {
            if (System.currentTimeMillis() < retry) {
                return null;
            }
            retryAfter.remove(uuid);
        }
        if (!pending.add(uuid)) {
            return null;
        }
        PlayerProfile profile = createProfile(uuid, name);
        if (profile == null) {
            pending.remove(uuid);
            return null;
        }
        profile.update().whenComplete((updated, error) -> {
            // Runs on a background thread. All cache changes happen on the main thread.
            try {
                Bukkit.getScheduler().runTask(plugin, () -> finishLookup(uuid, updated, error));
            } catch (IllegalPluginAccessException e) {
                pending.remove(uuid);
            }
        });
        return null;
    }

    private static PlayerProfile createProfile(UUID uuid, String name) {
        try {
            if (name == null || name.isEmpty()) {
                return Bukkit.createProfile(uuid);
            }
            return Bukkit.createProfile(uuid, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void finishLookup(UUID uuid, PlayerProfile updated, Throwable error) {
        pending.remove(uuid);
        if (error != null || updated == null || !updated.hasTextures()) {
            retryAfter.put(uuid, System.currentTimeMillis() + RETRY_DELAY_MILLIS);
            return;
        }
        retryAfter.remove(uuid);
        resolved.put(uuid, updated);
        onResolved.accept(uuid);
    }
}

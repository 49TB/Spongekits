package net.spongekits.economy;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Creates an account for every joining player, keeps the cached name up to date and tracks the
 * playtime session of each online player.
 */
public final class PlayerAccountListener implements Listener {

    private final EconomyManager economy;

    public PlayerAccountListener(EconomyManager economy) {
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        economy.recordPlayer(player);
        economy.startPlaytimeSession(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        economy.endPlaytimeSession(event.getPlayer());
    }
}

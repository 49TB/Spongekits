package net.spongekits.economy;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Creates an account for every joining player and keeps the cached name up to date.
 */
public final class PlayerAccountListener implements Listener {

    private final EconomyManager economy;

    public PlayerAccountListener(EconomyManager economy) {
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        economy.recordPlayer(event.getPlayer());
    }
}

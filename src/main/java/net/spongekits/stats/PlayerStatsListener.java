package net.spongekits.stats;

import net.spongekits.economy.EconomyManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

/**
 * Counts player kills and deaths.
 *
 * <p>Every player death adds one death to the victim. When another player caused the death,
 * the killer also gets one kill. Self kills count as a death only.</p>
 */
public final class PlayerStatsListener implements Listener {

    private final EconomyManager economy;

    public PlayerStatsListener(EconomyManager economy) {
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        economy.addDeath(victim.getUniqueId(), victim.getName());
        Player killer = victim.getKiller();
        if (killer != null && !killer.getUniqueId().equals(victim.getUniqueId())) {
            economy.addKill(killer.getUniqueId(), killer.getName());
        }
    }
}

package net.spongekits.coin;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.economy.EconomyManager;
import net.spongekits.util.Text;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

/**
 * Pays the killer one virtual coin for every player kill.
 */
public final class PvpRewardListener implements Listener {

    /** Coins paid to the killer for one player kill. */
    public static final long KILL_REWARD = 1L;

    private static final String CHAT_MESSAGE =
            "<#FFE090>+1 Coin <#555555>| <gray>You defeated <white><victim></white>.";
    private static final String ACTION_BAR_MESSAGE =
            "<#FFE090>+1 Coin <#555555>| <gray>Kill reward";

    private final EconomyManager economy;

    public PvpRewardListener(EconomyManager economy) {
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        if (!economy.deposit(killer.getUniqueId(), killer.getName(), KILL_REWARD)) {
            return;
        }
        killer.sendMessage(Text.parse(CHAT_MESSAGE, Placeholder.unparsed("victim", victim.getName())));
        killer.sendActionBar(Text.parse(ACTION_BAR_MESSAGE));
    }
}

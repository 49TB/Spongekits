package net.spongekits.coin;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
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

    private final EconomyManager economy;
    private final PluginConfig config;

    public PvpRewardListener(EconomyManager economy, PluginConfig config) {
        this.economy = economy;
        this.config = config;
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
        long balance = economy.getBalance(killer.getUniqueId());
        TagResolver[] resolvers = {
                Placeholder.unparsed("amount", config.format(KILL_REWARD)),
                Placeholder.unparsed("raw_amount", config.raw(KILL_REWARD)),
                Placeholder.unparsed("victim", victim.getName()),
                Placeholder.unparsed("player", killer.getName()),
                Placeholder.unparsed("balance", config.format(balance)),
                Placeholder.unparsed("raw_balance", config.raw(balance)),
                Placeholder.unparsed("unit", config.unit(KILL_REWARD)),
                Placeholder.unparsed("unit_title", config.unitTitle(KILL_REWARD)),
                Placeholder.unparsed("amount_unit", config.unit(KILL_REWARD)),
                Placeholder.unparsed("amount_unit_title", config.unitTitle(KILL_REWARD)),
                Placeholder.unparsed("balance_unit", config.unit(balance)),
                Placeholder.unparsed("balance_unit_title", config.unitTitle(balance))
        };
        config.send(killer, "kill-reward", resolvers);
        config.sendActionBar(killer, "kill-reward-action-bar", resolvers);
    }
}

package net.spongekits;

import net.spongekits.leaderboard.HeadProfileCache;
import net.spongekits.bank.BankGuiManager;
import net.spongekits.bank.BankService;
import net.spongekits.coin.CoinItems;
import net.spongekits.coin.CoinProtectionListener;
import net.spongekits.coin.PvpRewardListener;
import net.spongekits.command.SpongeCommand;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.economy.PlayerAccountListener;
import net.spongekits.economy.YamlBalanceStore;
import net.spongekits.hologram.HologramManager;
import net.spongekits.leaderboard.LeaderboardGuiManager;
import net.spongekits.shop.ShopConfig;
import net.spongekits.shop.ShopGuiManager;
import net.spongekits.stats.PlayerStatsListener;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;

/**
 * SpongeKits: a standalone virtual and physical coin economy with stat tracking, leaderboard
 * menus and leaderboard holograms.
 */
public final class SpongeKitsPlugin extends JavaPlugin {

    /** Playtime is written to disk every 60 seconds (1200 ticks) while players are online. */
    private static final long PLAYTIME_FLUSH_PERIOD_TICKS = 1200L;

    private EconomyManager economy;
    private LeaderboardGuiManager leaderboardGuis;
    private HologramManager hologramManager;
    private BukkitTask guiRefreshTask;
    private BukkitTask playtimeTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "shop.yml").exists()) {
            saveResource("shop.yml", false);
        }
        PluginConfig config = new PluginConfig(this);
        if (!config.reload()) {
            getLogger().severe("Could not load config.yml. Using the built-in defaults until the file is fixed and /sponge reload succeeds.");
        }
        ShopConfig shopConfig = new ShopConfig(this);
        if (!shopConfig.reload()) {
            getLogger().severe("Could not load shop.yml. Using the built-in default shop until the file is fixed and /sponge reload succeeds.");
        }

        CoinItems coins = new CoinItems(this, config);
        economy = new EconomyManager(new YamlBalanceStore(getDataFolder(), getLogger()), getLogger());
        economy.load();
        for (Player online : getServer().getOnlinePlayers()) {
            economy.recordPlayer(online);
            economy.startPlaytimeSession(online);
        }

        BankService bankService = new BankService(economy, coins);
        BankGuiManager bankGuis = new BankGuiManager(economy, bankService, config);
        HeadProfileCache headProfiles = new HeadProfileCache(this);
        leaderboardGuis = new LeaderboardGuiManager(this, economy, headProfiles, config);
        ShopGuiManager shopGuis = new ShopGuiManager(this, economy, shopConfig, config);
        hologramManager = new HologramManager(this, economy, config);

        PluginCommand command = getCommand("sponge");
        if (command == null) {
            getLogger().severe("The /sponge command is missing from plugin.yml. Disabling SpongeKits.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        SpongeCommand commandHandler = new SpongeCommand(economy, bankGuis, leaderboardGuis, shopGuis,
                hologramManager, config, shopConfig);
        command.setExecutor(commandHandler);
        command.setTabCompleter(commandHandler);

        getServer().getPluginManager().registerEvents(new PlayerAccountListener(economy), this);
        getServer().getPluginManager().registerEvents(new PlayerStatsListener(economy), this);
        getServer().getPluginManager().registerEvents(new PvpRewardListener(economy, config), this);
        getServer().getPluginManager().registerEvents(new CoinProtectionListener(coins), this);
        getServer().getPluginManager().registerEvents(bankGuis, this);
        getServer().getPluginManager().registerEvents(leaderboardGuis, this);
        getServer().getPluginManager().registerEvents(shopGuis, this);
        getServer().getPluginManager().registerEvents(hologramManager, this);

        guiRefreshTask = getServer().getScheduler().runTaskTimer(this, () -> {
            bankGuis.refreshOpenGuis();
            shopGuis.refreshOpenGuis();
        }, 10L, 10L);
        playtimeTask = getServer().getScheduler().runTaskTimer(this, economy::flushPlaytime,
                PLAYTIME_FLUSH_PERIOD_TICKS, PLAYTIME_FLUSH_PERIOD_TICKS);
        hologramManager.start();
        getLogger().info("SpongeKits enabled. Balances and stats are stored in balances.yml, holograms in holograms.yml, settings in config.yml and shop data in shop.yml.");
    }

    @Override
    public void onDisable() {
        if (hologramManager != null) {
            hologramManager.shutdown();
            hologramManager = null;
        }
        if (leaderboardGuis != null) {
            leaderboardGuis.shutdown();
            leaderboardGuis = null;
        }
        if (playtimeTask != null) {
            playtimeTask.cancel();
            playtimeTask = null;
        }
        if (guiRefreshTask != null) {
            guiRefreshTask.cancel();
            guiRefreshTask = null;
        }
        if (economy != null) {
            economy.close();
            economy = null;
        }
    }
}

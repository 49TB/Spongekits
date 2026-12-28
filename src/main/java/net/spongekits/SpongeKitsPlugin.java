package net.spongekits;

import net.spongekits.leaderboard.HeadProfileCache;
import net.spongekits.bank.BankGuiManager;
import net.spongekits.bank.BankService;
import net.spongekits.coin.CoinItems;
import net.spongekits.coin.CoinProtectionListener;
import net.spongekits.coin.PvpRewardListener;
import net.spongekits.command.SpongeCommand;
import net.spongekits.config.PluginConfig;
import net.spongekits.duel.ArenaManager;
import net.spongekits.duel.DuelCommand;
import net.spongekits.duel.DuelGuiManager;
import net.spongekits.duel.DuelManager;
import net.spongekits.duel.DuelStatsService;
import net.spongekits.economy.EconomyManager;
import net.spongekits.economy.PlayerAccountListener;
import net.spongekits.economy.YamlBalanceStore;
import net.spongekits.hologram.HologramManager;
import net.spongekits.hook.PlaceholderApiHook;
import net.spongekits.hook.PlaceholderHook;
import net.spongekits.leaderboard.LeaderboardGuiManager;
import net.spongekits.mine.MineListener;
import net.spongekits.mine.MineManager;
import net.spongekits.ranks.RanksGuiManager;
import net.spongekits.shop.ShopConfig;
import net.spongekits.shop.ShopGuiManager;
import net.spongekits.stats.PlayerStatsListener;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.logging.Level;

/**
 * SpongeKits: a standalone virtual and physical coin economy with stat tracking, leaderboard
 * menus and leaderboard holograms.
 */
public final class SpongeKitsPlugin extends JavaPlugin {

    /** Playtime is written to disk every 60 seconds (1200 ticks) while players are online. */
    private static final long PLAYTIME_FLUSH_PERIOD_TICKS = 1200L;

    private PluginConfig config;
    private EconomyManager economy;
    private LeaderboardGuiManager leaderboardGuis;
    private HologramManager hologramManager;
    private MineManager mineManager;
    private DuelManager duelManager;
    private DuelGuiManager duelGuiManager;
    private PlaceholderHook placeholderHook;
    private BukkitTask guiRefreshTask;
    private BukkitTask playtimeTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "shop.yml").exists()) {
            saveResource("shop.yml", false);
        }
        config = new PluginConfig(this);
        // reload() merges new keys from the bundled config.yml into an existing config.yml.
        if (!config.reload()) {
            getLogger().severe("Could not load config.yml. Using the built-in defaults until the file is fixed and /sponge reload succeeds.");
        }
        ShopConfig shopConfig = new ShopConfig(this);
        if (!shopConfig.reload()) {
            getLogger().severe("Could not load shop.yml. Using the built-in default shop until the file is fixed and /sponge reload succeeds.");
        }

        CoinItems coins = new CoinItems(this, config);
        economy = new EconomyManager(new YamlBalanceStore(getDataFolder(), getLogger(), config.duelStartingElo()), getLogger());
        economy.setDefaultElo(config.duelStartingElo());
        economy.load();
        for (Player online : getServer().getOnlinePlayers()) {
            economy.recordPlayer(online);
            economy.startPlaytimeSession(online);
        }

        // Mines load from mines.yml and restart their timers; the ticker runs every second.
        mineManager = new MineManager(this, config);
        mineManager.start();

        // Duel arenas load from arenas.yml; requests and sessions live in DuelManager.
        ArenaManager arenaManager = new ArenaManager(this);
        if (!arenaManager.reload()) {
            getLogger().severe("Could not load arenas.yml. Duel arenas are empty until the file is fixed and /sponge reload succeeds.");
        }
        DuelStatsService duelStats = new DuelStatsService(economy, config);
        duelManager = new DuelManager(this, config, arenaManager, duelStats);
        duelGuiManager = new DuelGuiManager(this, config, duelManager);
        DuelCommand duelCommand = new DuelCommand(config, duelManager, arenaManager, duelGuiManager);

        placeholderHook = null;
        refreshPlaceholderHook();

        BankService bankService = new BankService(economy, coins);
        BankGuiManager bankGuis = new BankGuiManager(economy, bankService, config);
        HeadProfileCache headProfiles = new HeadProfileCache(this);
        leaderboardGuis = new LeaderboardGuiManager(this, economy, headProfiles, config);
        ShopGuiManager shopGuis = new ShopGuiManager(this, economy, shopConfig, config);
        RanksGuiManager ranksGuis = new RanksGuiManager(config);
        hologramManager = new HologramManager(this, economy, config);

        PluginCommand command = getCommand("sponge");
        if (command == null) {
            getLogger().severe("The /sponge command is missing from plugin.yml. Disabling SpongeKits.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        SpongeCommand commandHandler = new SpongeCommand(economy, bankGuis, leaderboardGuis, shopGuis, ranksGuis,
                hologramManager, mineManager, this::refreshPlaceholderHook, config, shopConfig, duelCommand);
        command.setExecutor(commandHandler);
        command.setTabCompleter(commandHandler);

        PluginCommand duelPluginCommand = getCommand("duel");
        if (duelPluginCommand == null) {
            getLogger().severe("The /duel command is missing from plugin.yml. Disabling SpongeKits.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        duelPluginCommand.setExecutor(duelCommand);
        duelPluginCommand.setTabCompleter(duelCommand);

        getServer().getPluginManager().registerEvents(new PlayerAccountListener(economy), this);
        getServer().getPluginManager().registerEvents(new PlayerStatsListener(economy), this);
        getServer().getPluginManager().registerEvents(new PvpRewardListener(economy, config), this);
        getServer().getPluginManager().registerEvents(new CoinProtectionListener(coins), this);
        getServer().getPluginManager().registerEvents(bankGuis, this);
        getServer().getPluginManager().registerEvents(leaderboardGuis, this);
        getServer().getPluginManager().registerEvents(ranksGuis, this);
        getServer().getPluginManager().registerEvents(shopGuis, this);
        getServer().getPluginManager().registerEvents(hologramManager, this);
        getServer().getPluginManager().registerEvents(new MineListener(mineManager), this);
        getServer().getPluginManager().registerEvents(duelManager, this);
        getServer().getPluginManager().registerEvents(duelGuiManager, this);
        duelManager.start();

        guiRefreshTask = getServer().getScheduler().runTaskTimer(this, () -> {
            bankGuis.refreshOpenGuis();
            shopGuis.refreshOpenGuis();
        }, 10L, 10L);
        playtimeTask = getServer().getScheduler().runTaskTimer(this, economy::flushPlaytime,
                PLAYTIME_FLUSH_PERIOD_TICKS, PLAYTIME_FLUSH_PERIOD_TICKS);
        hologramManager.start();
        getLogger().info("SpongeKits enabled. Balances, stats and duel ELO are stored in balances.yml, holograms in holograms.yml, mines in mines.yml, duel arenas in arenas.yml, settings in config.yml and shop data in shop.yml.");
    }

    /**
     * Makes sure the optional PlaceholderAPI expansion exists and is registered. Called on enable
     * and again on every {@code /sponge reload}, so the expansion is also picked up when
     * PlaceholderAPI is enabled after SpongeKits. Safe to call when PlaceholderAPI is absent.
     */
    private void refreshPlaceholderHook() {
        if (placeholderHook != null) {
            placeholderHook.register();
            return;
        }
        if (config == null || !getServer().getPluginManager().isPluginEnabled(PlaceholderApiHook.PLUGIN_NAME)) {
            return;
        }
        try {
            PlaceholderHook hook = new PlaceholderApiHook(this, economy, config, mineManager,
                    duelManager == null ? null : duelManager.statsService());
            hook.register();
            placeholderHook = hook;
        } catch (LinkageError | RuntimeException e) {
            getLogger().log(Level.WARNING, "PlaceholderAPI is installed, but the SpongeKits placeholder expansion could not be loaded. Placeholders are disabled.", e);
        }
    }

    @Override
    public void onDisable() {
        if (duelManager != null) {
            duelManager.shutdown();
            duelManager = null;
        }
        duelGuiManager = null;
        if (placeholderHook != null) {
            placeholderHook.unregister();
            placeholderHook = null;
        }
        if (hologramManager != null) {
            hologramManager.shutdown();
            hologramManager = null;
        }
        if (mineManager != null) {
            mineManager.shutdown();
            mineManager = null;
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

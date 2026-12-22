package net.spongekits;

import net.spongekits.baltop.BaltopGuiManager;
import net.spongekits.baltop.HeadProfileCache;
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
import net.spongekits.shop.ShopConfig;
import net.spongekits.shop.ShopGuiManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;

/**
 * SpongeKits: a standalone virtual and physical coin economy.
 */
public final class SpongeKitsPlugin extends JavaPlugin {

    private EconomyManager economy;
    private BaltopGuiManager baltopGuis;
    private BukkitTask guiRefreshTask;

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
        }

        BankService bankService = new BankService(economy, coins);
        BankGuiManager bankGuis = new BankGuiManager(economy, bankService, config);
        HeadProfileCache headProfiles = new HeadProfileCache(this);
        baltopGuis = new BaltopGuiManager(this, economy, headProfiles, config);
        ShopGuiManager shopGuis = new ShopGuiManager(this, economy, shopConfig, config);

        PluginCommand command = getCommand("sponge");
        if (command == null) {
            getLogger().severe("The /sponge command is missing from plugin.yml. Disabling SpongeKits.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        SpongeCommand commandHandler = new SpongeCommand(economy, bankGuis, baltopGuis, shopGuis, config, shopConfig);
        command.setExecutor(commandHandler);
        command.setTabCompleter(commandHandler);

        getServer().getPluginManager().registerEvents(new PlayerAccountListener(economy), this);
        getServer().getPluginManager().registerEvents(new PvpRewardListener(economy, config), this);
        getServer().getPluginManager().registerEvents(new CoinProtectionListener(coins), this);
        getServer().getPluginManager().registerEvents(bankGuis, this);
        getServer().getPluginManager().registerEvents(baltopGuis, this);
        getServer().getPluginManager().registerEvents(shopGuis, this);

        guiRefreshTask = getServer().getScheduler().runTaskTimer(this, () -> {
            bankGuis.refreshOpenGuis();
            shopGuis.refreshOpenGuis();
        }, 10L, 10L);
        getLogger().info("SpongeKits enabled. Balances are stored in balances.yml, settings in config.yml and shop data in shop.yml.");
    }

    @Override
    public void onDisable() {
        if (baltopGuis != null) {
            baltopGuis.shutdown();
            baltopGuis = null;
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

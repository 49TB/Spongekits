package net.spongekits.economy;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Flat-file YAML storage for player balances, cached player names and tracked stats.
 *
 * <p>File layout:</p>
 * <pre>
 * version: 3
 * players:
 *   &lt;uuid&gt;:
 *     name: Steve
 *     balance: 42
 *     kills: 3
 *     deaths: 1
 *     playtime-seconds: 3600
 *     elo: 1000
 *     duel-wins: 0
 *     duel-losses: 0
 *     duel-win-streak: 0
 *     duel-best-win-streak: 0
 * </pre>
 *
 * <p>Files written by older versions (version 1 without the stat fields, or version 2 without
 * the duel fields) load with zero stats, the configured starting ELO and an empty duel record.
 * Writes go to a temporary file first and are then moved over the real file, so a crash during
 * a save cannot leave a half-written balances file behind.</p>
 */
public final class YamlBalanceStore {

    public static final int FORMAT_VERSION = 3;

    private final Path file;
    private final Path tempFile;
    private final Logger logger;
    private final int defaultElo;

    public YamlBalanceStore(File dataFolder, Logger logger) {
        this(dataFolder, logger, 1000);
    }

    public YamlBalanceStore(File dataFolder, Logger logger, int defaultElo) {
        this.file = new File(dataFolder, "balances.yml").toPath();
        this.tempFile = file.resolveSibling(file.getFileName() + ".tmp");
        this.logger = logger;
        this.defaultElo = Math.max(0, defaultElo);
    }

    /**
     * Reads all stored accounts. A missing file returns an empty map. An unreadable file is
     * moved aside so it is never overwritten, and an empty map is returned.
     */
    public Map<UUID, Account> load() {
        Map<UUID, Account> accounts = new HashMap<>();
        if (!Files.exists(file)) {
            return accounts;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            quarantineCorruptFile(e);
            return accounts;
        }

        int version = yaml.getInt("version", FORMAT_VERSION);
        if (version > FORMAT_VERSION) {
            logger.warning("balances.yml uses format version " + version + ", which is newer than this plugin supports (" + FORMAT_VERSION + "). Loading it anyway.");
        }

        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) {
            return accounts;
        }

        for (String key : players.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                logger.warning("Skipping balance entry with an invalid UUID: " + key);
                continue;
            }

            String name = players.getString(key + ".name", "");
            if (name == null) {
                name = "";
            }
            long balance = players.getLong(key + ".balance", 0L);
            if (balance < 0L) {
                logger.warning("Balance of " + uuid + " was negative (" + balance + "). It was reset to 0.");
                balance = 0L;
            } else if (balance > EconomyManager.MAX_BALANCE) {
                logger.warning("Balance of " + uuid + " was above the maximum (" + balance + "). It was capped at " + EconomyManager.MAX_BALANCE + ".");
                balance = EconomyManager.MAX_BALANCE;
            }
            long kills = nonNegative(uuid, players.getLong(key + ".kills", 0L), "kills");
            long deaths = nonNegative(uuid, players.getLong(key + ".deaths", 0L), "deaths");
            long playtimeSeconds = nonNegative(uuid, players.getLong(key + ".playtime-seconds", 0L), "playtime");
            int elo = players.getInt(key + ".elo", defaultElo);
            if (elo < 0) {
                logger.warning("Stored ELO of " + uuid + " was negative (" + elo + "). It was reset to " + defaultElo + ".");
                elo = defaultElo;
            }
            int duelWins = nonNegative(uuid, players.getInt(key + ".duel-wins", 0), "duel wins");
            int duelLosses = nonNegative(uuid, players.getInt(key + ".duel-losses", 0), "duel losses");
            int duelWinStreak = nonNegative(uuid, players.getInt(key + ".duel-win-streak", 0), "duel win streak");
            int duelBestWinStreak = nonNegative(uuid, players.getInt(key + ".duel-best-win-streak", 0), "best duel win streak");
            accounts.put(uuid, new Account(name, balance, kills, deaths, playtimeSeconds,
                    elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak));
        }
        return accounts;
    }

    private long nonNegative(UUID uuid, long value, String statName) {
        if (value < 0L) {
            logger.warning("Stored " + statName + " of " + uuid + " was negative (" + value + "). It was reset to 0.");
            return 0L;
        }
        return value;
    }

    private int nonNegative(UUID uuid, int value, String statName) {
        if (value < 0) {
            logger.warning("Stored " + statName + " of " + uuid + " was negative (" + value + "). It was reset to 0.");
            return 0;
        }
        return value;
    }

    /**
     * Writes a complete snapshot to disk. The write is atomic when the file system supports it.
     */
    public void save(Map<UUID, Account> accounts) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of(
                "SpongeKits player data: coin balances, kills, deaths, playtime and duel stats (ELO, wins, losses, win streaks). Do not edit this file while the server is running."));
        yaml.set("version", FORMAT_VERSION);
        for (Map.Entry<UUID, Account> entry : new TreeMap<>(accounts).entrySet()) {
            String path = "players." + entry.getKey();
            Account account = entry.getValue();
            yaml.set(path + ".name", account.name());
            yaml.set(path + ".balance", account.balance());
            yaml.set(path + ".kills", account.kills());
            yaml.set(path + ".deaths", account.deaths());
            yaml.set(path + ".playtime-seconds", account.playtimeSeconds());
            yaml.set(path + ".elo", account.elo());
            yaml.set(path + ".duel-wins", account.duelWins());
            yaml.set(path + ".duel-losses", account.duelLosses());
            yaml.set(path + ".duel-win-streak", account.duelWinStreak());
            yaml.set(path + ".duel-best-win-streak", account.duelBestWinStreak());
        }

        yaml.save(tempFile.toFile());
        try {
            Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void quarantineCorruptFile(Exception cause) {
        Path backup = file.resolveSibling(file.getFileName() + ".corrupt-" + Instant.now().toEpochMilli());
        try {
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            logger.log(Level.SEVERE, "Could not read balances.yml. The file was moved to " + backup.getFileName() + ". Starting with empty balances.", cause);
        } catch (IOException moveError) {
            logger.log(Level.SEVERE, "Could not read balances.yml and could not move it aside. Starting with empty balances.", cause);
            logger.log(Level.SEVERE, "Failed to move balances.yml aside.", moveError);
        }
    }
}

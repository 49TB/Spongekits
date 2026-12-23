package net.spongekits.economy;

import net.spongekits.stats.StatEntry;
import net.spongekits.stats.StatType;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Owns all player balances, tracked stats (kills, deaths, playtime) and the cached player-name
 * lookup.
 *
 * <p>Data is kept in memory and saved to disk asynchronously after every change. Saves never
 * overlap: one background thread performs them, and several changes made in quick succession
 * are merged into the next pending save. On shutdown the pending work finishes and a final
 * snapshot is written synchronously.</p>
 *
 * <p>Playtime is stored in seconds. While a player is online, the session baseline is compared
 * with the vanilla play-time statistic ({@link Statistic#PLAY_ONE_MINUTE}, counted in ticks),
 * so live values stay accurate and existing players keep the time recorded in their vanilla
 * statistics. {@link #flushPlaytime()} writes the live values every 60 seconds and on quit.</p>
 *
 * <p>All public methods are synchronized, so a snapshot taken by the save thread is always
 * consistent with the latest committed data.</p>
 */
public final class EconomyManager {

    /** Largest balance a player can hold. Keeps all arithmetic far away from overflow. */
    public static final long MAX_BALANCE = 1_000_000_000_000_000L;

    /** How long a sorted leaderboard snapshot is reused before it is rebuilt. */
    private static final long LEADERBOARD_CACHE_MILLIS = 7_000L;
    /** Playtime changes every second, so playtime leaderboards use a shorter cache. */
    private static final long PLAYTIME_CACHE_MILLIS = 1_000L;
    private static final int TICKS_PER_SECOND = 20;

    private final YamlBalanceStore store;
    private final Logger logger;
    private final Map<UUID, Account> accounts = new HashMap<>();
    /** Lowercase player name to UUID, built from stored names and updated on every join. */
    private final Map<String, UUID> nameIndex = new HashMap<>();
    /** Cached leaderboard snapshots per stat; cleared by every change and rebuilt when expired. */
    private final EnumMap<StatType, CachedLeaderboard> leaderboardCache = new EnumMap<>(StatType.class);
    /** Playtime baseline of each online player, keyed by UUID. */
    private final Map<UUID, PlaytimeSession> playtimeSessions = new HashMap<>();

    private final Object saveLock = new Object();
    private final ExecutorService saveExecutor;
    private boolean saveQueued;
    private boolean closed;

    public EconomyManager(YamlBalanceStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
        this.saveExecutor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "SpongeKits-BalanceSaver");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Loads every stored account. Call once on plugin enable, before players can run commands.
     */
    public synchronized void load() {
        accounts.clear();
        nameIndex.clear();
        leaderboardCache.clear();
        playtimeSessions.clear();
        Map<UUID, Account> loaded = store.load();
        for (Map.Entry<UUID, Account> entry : loaded.entrySet()) {
            accounts.put(entry.getKey(), entry.getValue());
            indexName(entry.getValue().name(), entry.getKey());
        }
        if (!loaded.isEmpty()) {
            logger.info("Loaded " + loaded.size() + " stored account(s).");
        }
    }

    // ------------------------------------------------------------------ queries

    /**
     * Returns the virtual balance of a player, or 0 when no account exists yet.
     */
    public synchronized long getBalance(UUID uuid) {
        Account account = accounts.get(uuid);
        return account == null ? 0L : account.balance();
    }

    /**
     * Returns the kill count of a player, or 0 when no account exists yet.
     */
    public synchronized long getKills(UUID uuid) {
        Account account = accounts.get(uuid);
        return account == null ? 0L : account.kills();
    }

    /**
     * Returns the death count of a player, or 0 when no account exists yet.
     */
    public synchronized long getDeaths(UUID uuid) {
        Account account = accounts.get(uuid);
        return account == null ? 0L : account.deaths();
    }

    /**
     * Returns the total playtime of a player in seconds, including the current session, or 0
     * when no account exists yet.
     */
    public synchronized long getPlaytime(UUID uuid) {
        Account account = accounts.get(uuid);
        return account == null ? 0L : livePlaytime(uuid, account);
    }

    /**
     * Returns the current value of one stat for a player.
     */
    public synchronized long getStat(UUID uuid, StatType type) {
        Account account = accounts.get(uuid);
        return account == null ? 0L : statValue(uuid, account, type);
    }

    /**
     * Resolves a player name to a UUID. Online players are matched first, then the cached
     * names of players who joined before (offline lookup).
     *
     * @return the UUID, or {@code null} when the name is unknown
     */
    public synchronized UUID findUuid(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().equalsIgnoreCase(name)) {
                return player.getUniqueId();
            }
        }
        return nameIndex.get(normalize(name));
    }

    /**
     * Returns the cached name of an account, or {@code null} when no name is known.
     */
    public synchronized String getName(UUID uuid) {
        Account account = accounts.get(uuid);
        if (account != null && !account.name().isEmpty()) {
            return account.name();
        }
        Player online = Bukkit.getPlayer(uuid);
        return online == null ? null : online.getName();
    }

    /**
     * Returns every name that can be used with the offline balance lookup, sorted
     * case-insensitively. Includes online players and cached names.
     */
    public synchronized List<String> getKnownNames() {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        for (Account account : accounts.values()) {
            if (!account.name().isEmpty()) {
                names.add(account.name());
            }
        }
        return new ArrayList<>(names);
    }

    /**
     * Returns every account sorted by one stat from highest to lowest. Equal values are sorted
     * by name (case-insensitive) and then by UUID, so the order is always stable. The list is
     * cached for a few seconds and rebuilt after any change, so repeated or spammed lookups
     * never re-sort the accounts.
     */
    public synchronized List<StatEntry> getLeaderboard(StatType type) {
        return leaderboard(type).entries();
    }

    /**
     * Returns the current rank of a player on one leaderboard, or {@code 0} when the player has
     * no account. Rank {@code 1} is the highest value. Ranks are cached together with the sorted
     * leaderboard, so scoreboard placeholders stay cheap even when they refresh every tick.
     */
    public synchronized int getRank(UUID uuid, StatType type) {
        if (uuid == null || !accounts.containsKey(uuid)) {
            return 0;
        }
        Integer rank = leaderboard(type).ranks().get(uuid);
        return rank == null ? 0 : rank;
    }

    private CachedLeaderboard leaderboard(StatType type) {
        long now = System.currentTimeMillis();
        CachedLeaderboard cached = leaderboardCache.get(type);
        if (cached != null && now < cached.expiresAt()) {
            return cached;
        }
        List<StatEntry> entries = new ArrayList<>(accounts.size());
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            Account account = entry.getValue();
            entries.add(new StatEntry(entry.getKey(), account.name(), statValue(entry.getKey(), account, type)));
        }
        entries.sort(Comparator.comparingLong(StatEntry::value).reversed()
                .thenComparing(StatEntry::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(entry -> entry.uuid().toString()));
        Map<UUID, Integer> ranks = new HashMap<>(Math.max(16, entries.size() * 2));
        for (int i = 0; i < entries.size(); i++) {
            ranks.put(entries.get(i).uuid(), i + 1);
        }
        List<StatEntry> snapshot = Collections.unmodifiableList(entries);
        long ttl = type == StatType.PLAYTIME ? PLAYTIME_CACHE_MILLIS : LEADERBOARD_CACHE_MILLIS;
        CachedLeaderboard built = new CachedLeaderboard(snapshot, Collections.unmodifiableMap(ranks), now + ttl);
        leaderboardCache.put(type, built);
        return built;
    }

    private long statValue(UUID uuid, Account account, StatType type) {
        return switch (type) {
            case BALTOP -> account.balance();
            case KILLS -> account.kills();
            case DEATHS -> account.deaths();
            case PLAYTIME -> livePlaytime(uuid, account);
        };
    }

    private long livePlaytime(UUID uuid, Account account) {
        PlaytimeSession session = playtimeSessions.get(uuid);
        if (session == null) {
            return account.playtimeSeconds();
        }
        Player player = Bukkit.getPlayer(uuid);
        if (player == null) {
            return account.playtimeSeconds();
        }
        long ticks = player.getStatistic(Statistic.PLAY_ONE_MINUTE);
        long elapsedSeconds = Math.max(0L, ticks - session.baselineTicks()) / TICKS_PER_SECOND;
        return account.playtimeSeconds() + elapsedSeconds;
    }

    // ------------------------------------------------------------------ mutations

    /**
     * Records a joining player: creates the account with a balance of 0 when needed and
     * updates the cached name when the player renamed.
     */
    public synchronized void recordPlayer(Player player) {
        recordPlayer(player.getUniqueId(), player.getName());
    }

    /**
     * Records a player UUID and name. See {@link #recordPlayer(Player)}.
     */
    public synchronized void recordPlayer(UUID uuid, String name) {
        Account existing = accounts.get(uuid);
        if (existing != null && existing.name().equals(name)) {
            return;
        }
        Account updated = existing == null
                ? new Account(name, 0L, 0L, 0L, 0L)
                : existing.withName(name);
        if (existing != null && !existing.name().isEmpty()) {
            nameIndex.remove(normalize(existing.name()), uuid);
        }
        accounts.put(uuid, updated);
        indexName(name, uuid);
        leaderboardCache.clear();
        requestSave();
    }

    /**
     * Adds coins to an account, creating it when needed.
     *
     * @param uuid the account owner
     * @param fallbackName the name to store when the account is new
     * @param amount the number of coins to add, must be positive
     * @return {@code true} when the coins were added; {@code false} when the amount is not
     *         positive or would exceed {@link #MAX_BALANCE}
     */
    public synchronized boolean deposit(UUID uuid, String fallbackName, long amount) {
        if (amount <= 0L) {
            return false;
        }
        Account existing = accounts.get(uuid);
        long current = existing == null ? 0L : existing.balance();
        if (current > MAX_BALANCE - amount) {
            return false;
        }
        String name = existing != null && !existing.name().isEmpty()
                ? existing.name()
                : (fallbackName == null ? "" : fallbackName);
        Account updated = existing == null
                ? new Account(name, current + amount, 0L, 0L, 0L)
                : existing.withBalance(current + amount);
        accounts.put(uuid, updated);
        if (!name.isEmpty()) {
            indexName(name, uuid);
        }
        leaderboardCache.clear();
        requestSave();
        return true;
    }

    /**
     * Removes coins from an account when the balance is high enough.
     *
     * @return {@code true} when the coins were removed; {@code false} when the balance is too
     *         low or the amount is not positive
     */
    public synchronized boolean withdraw(UUID uuid, long amount) {
        if (amount <= 0L) {
            return false;
        }
        Account existing = accounts.get(uuid);
        if (existing == null || existing.balance() < amount) {
            return false;
        }
        accounts.put(uuid, existing.withBalance(existing.balance() - amount));
        leaderboardCache.clear();
        requestSave();
        return true;
    }

    /**
     * Moves coins from one account to another in one atomic step. Both accounts must exist.
     *
     * @param from the paying account
     * @param to the receiving account
     * @param amount the number of coins to move, must be positive
     * @return {@code true} when the coins moved; {@code false} when an account is missing, the
     *         source balance is too low, the target would exceed {@link #MAX_BALANCE}, or the
     *         amount is not positive
     */
    public synchronized boolean transfer(UUID from, UUID to, long amount) {
        if (amount <= 0L || from.equals(to)) {
            return false;
        }
        Account source = accounts.get(from);
        Account target = accounts.get(to);
        if (source == null || target == null || source.balance() < amount) {
            return false;
        }
        if (target.balance() > MAX_BALANCE - amount) {
            return false;
        }
        accounts.put(from, source.withBalance(source.balance() - amount));
        accounts.put(to, target.withBalance(target.balance() + amount));
        leaderboardCache.clear();
        requestSave();
        return true;
    }

    /**
     * Sets an exact balance, creating the account when needed.
     *
     * @return {@code true} when the balance is valid and stored
     */
    public synchronized boolean setBalance(UUID uuid, String fallbackName, long balance) {
        if (balance < 0L || balance > MAX_BALANCE) {
            return false;
        }
        Account existing = accounts.get(uuid);
        String name = existing != null && !existing.name().isEmpty()
                ? existing.name()
                : (fallbackName == null ? "" : fallbackName);
        if (existing != null && existing.balance() == balance && existing.name().equals(name)) {
            return true;
        }
        Account updated = existing == null
                ? new Account(name, balance, 0L, 0L, 0L)
                : existing.withBalance(balance);
        accounts.put(uuid, updated);
        if (!name.isEmpty()) {
            indexName(name, uuid);
        }
        leaderboardCache.clear();
        requestSave();
        return true;
    }

    /**
     * Adds one kill to a player's account and returns the new kill count. Creates the account
     * when needed.
     */
    public synchronized long addKill(UUID uuid, String fallbackName) {
        Account existing = accounts.get(uuid);
        Account updated;
        if (existing == null) {
            String name = fallbackName == null ? "" : fallbackName;
            updated = new Account(name, 0L, 1L, 0L, 0L);
            if (!name.isEmpty()) {
                indexName(name, uuid);
            }
        } else {
            updated = existing.withKills(existing.kills() + 1L);
        }
        accounts.put(uuid, updated);
        leaderboardCache.clear();
        requestSave();
        return updated.kills();
    }

    /**
     * Adds one death to a player's account and returns the new death count. Creates the
     * account when needed.
     */
    public synchronized long addDeath(UUID uuid, String fallbackName) {
        Account existing = accounts.get(uuid);
        Account updated;
        if (existing == null) {
            String name = fallbackName == null ? "" : fallbackName;
            updated = new Account(name, 0L, 0L, 1L, 0L);
            if (!name.isEmpty()) {
                indexName(name, uuid);
            }
        } else {
            updated = existing.withDeaths(existing.deaths() + 1L);
        }
        accounts.put(uuid, updated);
        leaderboardCache.clear();
        requestSave();
        return updated.deaths();
    }

    /**
     * Starts the playtime session of a joining player.
     *
     * <p>The stored playtime is raised to the vanilla play-time statistic when the player has
     * played longer than this plugin recorded, so players who joined before stat tracking keep
     * their history. The session baseline is the vanilla tick count at join time.</p>
     */
    public synchronized void startPlaytimeSession(Player player) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        Account existing = accounts.get(uuid);
        if (existing == null) {
            existing = new Account(name, 0L, 0L, 0L, 0L);
            accounts.put(uuid, existing);
            indexName(name, uuid);
            leaderboardCache.clear();
            requestSave();
        }
        long vanillaTicks = Math.max(0L, player.getStatistic(Statistic.PLAY_ONE_MINUTE));
        long vanillaSeconds = vanillaTicks / TICKS_PER_SECOND;
        if (vanillaSeconds > existing.playtimeSeconds()) {
            accounts.put(uuid, existing.withPlaytime(vanillaSeconds));
            leaderboardCache.remove(StatType.PLAYTIME);
            requestSave();
        }
        playtimeSessions.put(uuid, new PlaytimeSession(vanillaTicks));
    }

    /**
     * Writes the live playtime of every online player into their account and queues a save.
     * Call this every 60 seconds.
     */
    public synchronized void flushPlaytime() {
        boolean changed = false;
        for (UUID uuid : new ArrayList<>(playtimeSessions.keySet())) {
            PlaytimeSession session = playtimeSessions.get(uuid);
            Player player = Bukkit.getPlayer(uuid);
            Account account = accounts.get(uuid);
            if (session == null || player == null || !player.isOnline() || account == null) {
                playtimeSessions.remove(uuid);
                continue;
            }
            long ticks = Math.max(0L, player.getStatistic(Statistic.PLAY_ONE_MINUTE));
            long deltaTicks = ticks - session.baselineTicks();
            long elapsedSeconds = deltaTicks / TICKS_PER_SECOND;
            if (elapsedSeconds <= 0L) {
                continue;
            }
            // Keep the sub-second remainder in the baseline so no ticks are lost.
            playtimeSessions.put(uuid, new PlaytimeSession(session.baselineTicks() + elapsedSeconds * TICKS_PER_SECOND));
            accounts.put(uuid, account.withPlaytime(account.playtimeSeconds() + elapsedSeconds));
            changed = true;
        }
        if (changed) {
            leaderboardCache.remove(StatType.PLAYTIME);
            requestSave();
        }
    }

    /**
     * Ends the playtime session of a quitting player and stores the final value.
     */
    public synchronized void endPlaytimeSession(Player player) {
        UUID uuid = player.getUniqueId();
        PlaytimeSession session = playtimeSessions.remove(uuid);
        if (session == null) {
            return;
        }
        Account account = accounts.get(uuid);
        if (account == null) {
            return;
        }
        long ticks = Math.max(0L, player.getStatistic(Statistic.PLAY_ONE_MINUTE));
        long elapsedSeconds = Math.max(0L, ticks - session.baselineTicks()) / TICKS_PER_SECOND;
        if (elapsedSeconds <= 0L) {
            return;
        }
        accounts.put(uuid, account.withPlaytime(account.playtimeSeconds() + elapsedSeconds));
        leaderboardCache.remove(StatType.PLAYTIME);
        requestSave();
    }

    private static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private void indexName(String name, UUID uuid) {
        if (name == null || name.isEmpty()) {
            return;
        }
        nameIndex.put(normalize(name), uuid);
    }

    // ------------------------------------------------------------------ persistence

    private synchronized Map<UUID, Account> snapshot() {
        return new HashMap<>(accounts);
    }

    /**
     * Queues an asynchronous save. Must be called while holding the monitor of this instance.
     */
    private void requestSave() {
        synchronized (saveLock) {
            if (closed || saveQueued) {
                return;
            }
            saveQueued = true;
        }
        try {
            saveExecutor.execute(this::runAsyncSave);
        } catch (RejectedExecutionException e) {
            synchronized (saveLock) {
                saveQueued = false;
            }
        }
    }

    private void runAsyncSave() {
        // Clear the queued flag before taking the snapshot, so a change made while the file
        // is being written queues another save instead of being lost.
        synchronized (saveLock) {
            saveQueued = false;
        }
        try {
            store.save(snapshot());
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Could not save balances.yml", e);
        }
    }

    /**
     * Stops asynchronous saving, waits for pending writes to finish, and writes a final
     * snapshot synchronously. Safe to call more than once.
     */
    public void close() {
        synchronized (saveLock) {
            if (closed) {
                return;
            }
            closed = true;
        }
        flushPlaytime();
        saveExecutor.shutdown();
        try {
            if (!saveExecutor.awaitTermination(15L, TimeUnit.SECONDS)) {
                saveExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            saveExecutor.shutdownNow();
        }
        try {
            store.save(snapshot());
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Could not save balances.yml while disabling the plugin", e);
        }
    }

    private record CachedLeaderboard(List<StatEntry> entries, Map<UUID, Integer> ranks, long expiresAt) {
    }

    private record PlaytimeSession(long baselineTicks) {
    }
}

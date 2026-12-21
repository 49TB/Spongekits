package net.spongekits.economy;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
 * Owns all player balances and the cached player-name lookup.
 *
 * <p>Balances are kept in memory and saved to disk asynchronously after every change. Saves
 * never overlap: one background thread performs them, and several changes made in quick
 * succession are merged into the next pending save. On shutdown the pending work finishes and
 * a final snapshot is written synchronously.</p>
 *
 * <p>All public methods are synchronized, so a snapshot taken by the save thread is always
 * consistent with the latest committed balance.</p>
 */
public final class EconomyManager {

    /** Largest balance a player can hold. Keeps all arithmetic far away from overflow. */
    public static final long MAX_BALANCE = 1_000_000_000_000_000L;

    /** How long a sorted leaderboard snapshot is reused before it is rebuilt. */
    private static final long LEADERBOARD_CACHE_MILLIS = 7_000L;

    private final YamlBalanceStore store;
    private final Logger logger;
    private final Map<UUID, Account> accounts = new HashMap<>();
    /** Lowercase player name to UUID, built from stored names and updated on every join. */
    private final Map<String, UUID> nameIndex = new HashMap<>();
    /** Cached leaderboard snapshot; cleared by every change and rebuilt when it expires. */
    private List<LeaderboardEntry> leaderboardCache;
    private long leaderboardCacheExpiresAt;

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
        leaderboardCache = null;
        Map<UUID, Account> loaded = store.load();
        for (Map.Entry<UUID, Account> entry : loaded.entrySet()) {
            accounts.put(entry.getKey(), entry.getValue());
            indexName(entry.getValue().name(), entry.getKey());
        }
        if (!loaded.isEmpty()) {
            logger.info("Loaded " + loaded.size() + " stored balance(s).");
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
     * Returns every account sorted by balance from highest to lowest. Equal balances are sorted
     * by name (case-insensitive) and then by UUID, so the order is always stable. The list is
     * cached for a few seconds and rebuilt after any balance or name change, so repeated or
     * spammed lookups never re-sort the accounts.
     */
    public synchronized List<LeaderboardEntry> getLeaderboard() {
        long now = System.currentTimeMillis();
        if (leaderboardCache != null && now < leaderboardCacheExpiresAt) {
            return leaderboardCache;
        }
        List<LeaderboardEntry> entries = new ArrayList<>(accounts.size());
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            Account account = entry.getValue();
            String name = account.name().isEmpty() ? "Unknown" : account.name();
            entries.add(new LeaderboardEntry(entry.getKey(), name, account.balance()));
        }
        entries.sort(Comparator.comparingLong(LeaderboardEntry::balance).reversed()
                .thenComparing(LeaderboardEntry::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(entry -> entry.uuid().toString()));
        leaderboardCache = Collections.unmodifiableList(entries);
        leaderboardCacheExpiresAt = now + LEADERBOARD_CACHE_MILLIS;
        return leaderboardCache;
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
        long balance = existing == null ? 0L : existing.balance();
        if (existing != null && !existing.name().isEmpty()) {
            nameIndex.remove(normalize(existing.name()), uuid);
        }
        accounts.put(uuid, new Account(name, balance));
        indexName(name, uuid);
        leaderboardCache = null;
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
        accounts.put(uuid, new Account(name, current + amount));
        if (!name.isEmpty()) {
            indexName(name, uuid);
        }
        leaderboardCache = null;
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
        accounts.put(uuid, new Account(existing.name(), existing.balance() - amount));
        leaderboardCache = null;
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
        accounts.put(from, new Account(source.name(), source.balance() - amount));
        accounts.put(to, new Account(target.name(), target.balance() + amount));
        leaderboardCache = null;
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
        accounts.put(uuid, new Account(name, balance));
        if (!name.isEmpty()) {
            indexName(name, uuid);
        }
        leaderboardCache = null;
        requestSave();
        return true;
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
}

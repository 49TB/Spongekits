package net.spongekits.duel;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One running duel between two players. A session exists from the moment a
 * request is accepted until the arena is restored and both players are back at
 * their original locations.
 *
 * <p>Player 1 is the challenger and spawns at spawn 1; player 2 is the target
 * and spawns at spawn 2.</p>
 */
public final class DuelSession {

    private final UUID player1;
    private final UUID player2;
    private final String name1;
    private final String name2;
    private final DuelSettings settings;
    private final String token;
    private final DuelArena arena;
    private final Location original1;
    private final Location original2;

    private DuelState state = DuelState.PREPARING;
    private int round;
    private int wins1;
    private int wins2;
    private ItemStack[] initial1;
    private ItemStack[] initial2;
    private ItemStack[] roundStart1;
    private ItemStack[] roundStart2;
    private ItemStack[] endOfRound1;
    private ItemStack[] endOfRound2;
    private ItemStack endCursor1;
    private ItemStack endCursor2;
    private boolean inventoryCleared;
    private ArenaSnapshot snapshot;
    private UUID matchWinner;
    private UUID matchLoser;
    private Location matchLoserLocation;
    private Location anchor1;
    private Location anchor2;
    private BukkitTask task;
    private boolean active = true;
    private boolean finishing;
    /** Display entities spawned for the 3D results screen of this session. */
    private final List<UUID> resultEntityIds = new ArrayList<>();
    private DuelResultsScreen resultsScreen;
    private boolean restoreDone;
    private boolean resultsDone;
    private DuelStatsService.EloChange eloChange;

    public DuelSession(UUID player1, String name1, UUID player2, String name2,
                       DuelSettings settings, String token, DuelArena arena,
                       Location original1, Location original2) {
        this.player1 = player1;
        this.name1 = name1;
        this.player2 = player2;
        this.name2 = name2;
        this.settings = settings;
        this.token = token;
        this.arena = arena;
        this.original1 = original1 == null ? null : original1.clone();
        this.original2 = original2 == null ? null : original2.clone();
    }

    public UUID player1() {
        return player1;
    }

    public UUID player2() {
        return player2;
    }

    public String name1() {
        return name1;
    }

    public String name2() {
        return name2;
    }

    public DuelSettings settings() {
        return settings;
    }

    public String token() {
        return token;
    }

    public DuelArena arena() {
        return arena;
    }

    public String arenaName() {
        return arena.name();
    }

    public boolean isPlayer1(UUID playerId) {
        return player1.equals(playerId);
    }

    public boolean contains(UUID playerId) {
        return player1.equals(playerId) || player2.equals(playerId);
    }

    public UUID other(UUID playerId) {
        return player1.equals(playerId) ? player2 : player1;
    }

    public String nameOf(UUID playerId) {
        return player1.equals(playerId) ? name1 : name2;
    }

    public DuelState state() {
        return state;
    }

    public void setState(DuelState state) {
        this.state = state;
    }

    public int round() {
        return round;
    }

    public void setRound(int round) {
        this.round = round;
    }

    public int wins1() {
        return wins1;
    }

    public int wins2() {
        return wins2;
    }

    public int winsOf(UUID playerId) {
        return player1.equals(playerId) ? wins1 : wins2;
    }

    public void addWin(UUID playerId) {
        if (player1.equals(playerId)) {
            wins1++;
        } else if (player2.equals(playerId)) {
            wins2++;
        }
    }

    public ItemStack[] initialSnapshot(UUID playerId) {
        return player1.equals(playerId) ? initial1 : initial2;
    }

    public void setInitialSnapshot(UUID playerId, ItemStack[] snapshot) {
        if (player1.equals(playerId)) {
            initial1 = snapshot;
        } else if (player2.equals(playerId)) {
            initial2 = snapshot;
        }
    }

    public ItemStack[] roundStartSnapshot(UUID playerId) {
        return player1.equals(playerId) ? roundStart1 : roundStart2;
    }

    public void setRoundStartSnapshot(UUID playerId, ItemStack[] snapshot) {
        if (player1.equals(playerId)) {
            roundStart1 = snapshot;
        } else if (player2.equals(playerId)) {
            roundStart2 = snapshot;
        }
    }

    /** Inventory captured right before a round ends (before the intermission clear). */
    public ItemStack[] endOfRoundSnapshot(UUID playerId) {
        return player1.equals(playerId) ? endOfRound1 : endOfRound2;
    }

    public void setEndOfRoundSnapshot(UUID playerId, ItemStack[] snapshot) {
        if (player1.equals(playerId)) {
            endOfRound1 = snapshot;
        } else if (player2.equals(playerId)) {
            endOfRound2 = snapshot;
        }
    }

    /** Cursor stack captured together with the end-of-round inventory, or {@code null}. */
    public ItemStack endCursor(UUID playerId) {
        return player1.equals(playerId) ? endCursor1 : endCursor2;
    }

    public void setEndCursor(UUID playerId, ItemStack item) {
        if (player1.equals(playerId)) {
            endCursor1 = item;
        } else if (player2.equals(playerId)) {
            endCursor2 = item;
        }
    }

    /** True while both inventories are cleared during the intermission between rounds. */
    public boolean isInventoryCleared() {
        return inventoryCleared;
    }

    public void setInventoryCleared(boolean inventoryCleared) {
        this.inventoryCleared = inventoryCleared;
    }

    public ArenaSnapshot snapshot() {
        return snapshot;
    }

    public void setSnapshot(ArenaSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    public UUID matchWinner() {
        return matchWinner;
    }

    public UUID matchLoser() {
        return matchLoser;
    }

    public void setMatchResult(UUID winner, UUID loser, Location loserLocation) {
        this.matchWinner = winner;
        this.matchLoser = loser;
        this.matchLoserLocation = loserLocation == null ? null : loserLocation.clone();
    }

    public Location matchLoserLocation() {
        return matchLoserLocation;
    }

    public Location anchor(UUID playerId) {
        return player1.equals(playerId) ? anchor1 : anchor2;
    }

    public void setAnchor(UUID playerId, Location anchor) {
        Location copy = anchor == null ? null : anchor.clone();
        if (player1.equals(playerId)) {
            anchor1 = copy;
        } else if (player2.equals(playerId)) {
            anchor2 = copy;
        }
    }

    public Location originalLocation(UUID playerId) {
        Location location = player1.equals(playerId) ? original1 : original2;
        return location == null ? null : location.clone();
    }

    /** Spawn point for one of the two players, or {@code null} when its world is missing. */
    public Location spawnFor(UUID playerId) {
        return arena.spawnLocation(player1.equals(playerId));
    }

    public BukkitTask task() {
        return task;
    }

    public void setTask(BukkitTask task) {
        this.task = task;
    }

    public void cancelTask() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    public boolean isActive() {
        return active;
    }

    public void deactivate() {
        active = false;
    }

    /** True once the final cleanup has started. */
    public boolean isFinishing() {
        return finishing;
    }

    /** Returns {@code true} only for the first call, so the final cleanup runs once. */
    public boolean beginFinishing() {
        if (finishing) {
            return false;
        }
        finishing = true;
        return true;
    }

    /** Drops the block and item snapshots after the match ends so they can be collected. */
    public void clearSnapshots() {
        snapshot = null;
        initial1 = null;
        initial2 = null;
        roundStart1 = null;
        roundStart2 = null;
        endOfRound1 = null;
        endOfRound2 = null;
        endCursor1 = null;
        endCursor2 = null;
        inventoryCleared = false;
    }

    // ------------------------------------------------------------------ results screen and ELO

    /** Registers one results-screen display entity in this session's entity tracker. */
    public void trackResultEntity(Entity entity) {
        if (entity != null) {
            resultEntityIds.add(entity.getUniqueId());
        }
    }

    /** UUIDs of every results-screen display entity spawned for this session. */
    public List<UUID> resultEntityIds() {
        return new ArrayList<>(resultEntityIds);
    }

    /** Removes every tracked results-screen display entity that still exists. */
    public void removeResultEntities() {
        if (resultEntityIds.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(resultEntityIds)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null && entity.isValid()) {
                entity.remove();
            }
        }
        resultEntityIds.clear();
    }

    public DuelResultsScreen resultsScreen() {
        return resultsScreen;
    }

    public void setResultsScreen(DuelResultsScreen resultsScreen) {
        this.resultsScreen = resultsScreen;
    }

    /** True once the arena blocks were restored and the leftover entities were removed. */
    public boolean isRestoreDone() {
        return restoreDone;
    }

    public void setRestoreDone(boolean restoreDone) {
        this.restoreDone = restoreDone;
    }

    /** True once the results screen duration ended (or the screen is turned off). */
    public boolean isResultsDone() {
        return resultsDone;
    }

    public void setResultsDone(boolean resultsDone) {
        this.resultsDone = resultsDone;
    }

    public DuelStatsService.EloChange eloChange() {
        return eloChange;
    }

    public void setEloChange(DuelStatsService.EloChange eloChange) {
        this.eloChange = eloChange;
    }
}

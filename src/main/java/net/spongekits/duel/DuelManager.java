package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

/**
 * Owns every duel request and every running duel session: validation, the
 * preparation countdown, combat rules (including Totem of Undying handling),
 * round flow, ELO and results screen lifecycle, inventory matrix, arena
 * protection and disconnect or shutdown cleanup.
 */
public final class DuelManager implements Listener {

    /** Simulated ELO changes shown by the admin results HUD test command. */
    private static final int TEST_WIN_DELTA = 32;
    private static final int TEST_LOSE_DELTA = -15;
    /** Ticks the results screen waits for a just-defeated player to respawn before starting anyway. */
    private static final int RESULTS_RESPAWN_RETRIES = 5;

    private final Plugin plugin;
    private final PluginConfig config;
    private final ArenaManager arenaManager;
    private final DuelStatsService statsService;
    private final DuelRatingProvider ratingProvider;
    private final DuelRankProvider rankProvider;
    private final SecureRandom random = new SecureRandom();

    /** Running sessions keyed by both participant UUIDs. */
    private final Map<UUID, DuelSession> sessions = new HashMap<>();
    /** Running sessions keyed by their locked arena name. */
    private final Map<String, DuelSession> sessionsByArena = new HashMap<>();
    /** Pending requests keyed by target UUID; each target can receive several requests. */
    private final Map<UUID, List<DuelRequest>> incomingRequests = new HashMap<>();
    /** Last request time from a challenger to a target, for anti-spam cooldowns. */
    private final Map<UUID, Map<UUID, Long>> requestCooldowns = new HashMap<>();
    /** Original locations of players who disconnected during a duel and return on their next join. */
    private final Map<UUID, Location> pendingReturns = new HashMap<>();
    /** Active admin test HUDs keyed by the admin's UUID. */
    private final Map<UUID, DuelResultsScreen> testScreens = new HashMap<>();
    private BukkitTask requestCleanupTask;

    public DuelManager(Plugin plugin, PluginConfig config, ArenaManager arenaManager) {
        this(plugin, config, arenaManager, null, new DuelRatingProvider() {
        }, new DuelRankProvider() {
        });
    }

    public DuelManager(Plugin plugin, PluginConfig config, ArenaManager arenaManager, DuelStatsService statsService) {
        this(plugin, config, arenaManager, statsService,
                statsService == null ? new DuelRatingProvider() {
                } : statsService,
                statsService == null ? new DuelRankProvider() {
                } : statsService);
    }

    public DuelManager(Plugin plugin, PluginConfig config, ArenaManager arenaManager,
                       DuelRatingProvider ratingProvider, DuelRankProvider rankProvider) {
        this(plugin, config, arenaManager, null, ratingProvider, rankProvider);
    }

    private DuelManager(Plugin plugin, PluginConfig config, ArenaManager arenaManager, DuelStatsService statsService,
                        DuelRatingProvider ratingProvider, DuelRankProvider rankProvider) {
        this.plugin = plugin;
        this.config = config;
        this.arenaManager = arenaManager;
        this.statsService = statsService;
        this.ratingProvider = ratingProvider == null ? new DuelRatingProvider() {
        } : ratingProvider;
        this.rankProvider = rankProvider == null ? new DuelRankProvider() {
        } : rankProvider;
    }

    public PluginConfig config() {
        return config;
    }

    public ArenaManager arenaManager() {
        return arenaManager;
    }

    public DuelRatingProvider ratingProvider() {
        return ratingProvider;
    }

    public DuelRankProvider rankProvider() {
        return rankProvider;
    }

    /** Persistent ELO and rank service, or {@code null} when the default providers are used. */
    public DuelStatsService statsService() {
        return statsService;
    }

    /** Starts the request expiry task and removes orphan results-screen displays. Called on enable. */
    public void start() {
        if (requestCleanupTask != null) {
            return;
        }
        cleanupOrphanDisplays();
        requestCleanupTask = Bukkit.getScheduler().runTaskTimer(plugin, this::cleanupRequests, 20L, 20L);
    }

    public boolean reloadArenas() {
        return arenaManager.reload();
    }

    /** Rules used when the duel menu opens. */
    public DuelSettings defaultSettings() {
        return new DuelSettings(config.duelDefaultKeepInventory(), config.duelDefaultBuilding(),
                config.duelDefaultRekit(), config.duelDefaultFirstTo());
    }

    // ------------------------------------------------------------------ requests

    /**
     * Validates and sends a duel request. Anti-spam rules: one pending outgoing
     * request per challenger, a configurable cooldown per challenger/target pair,
     * no requests while either player is in a duel and at least one free arena.
     */
    public boolean requestDuel(Player challenger, Player target, DuelSettings settings) {
        if (challenger == null || target == null) {
            return false;
        }
        if (!challenger.isOnline()) {
            return false;
        }
        if (challenger.getUniqueId().equals(target.getUniqueId())) {
            config.send(challenger, "duels.messages.cannot-duel-self");
            return false;
        }
        if (!target.isOnline()) {
            config.send(challenger, "duels.messages.player-not-found", playerPlaceholder(target.getName()));
            return false;
        }
        if (sessions.containsKey(challenger.getUniqueId())) {
            config.send(challenger, "duels.messages.challenger-busy");
            return false;
        }
        if (sessions.containsKey(target.getUniqueId())) {
            config.send(challenger, "duels.messages.target-busy", playerPlaceholder(target.getName()));
            return false;
        }
        DuelRequest outgoing = findOutgoing(challenger.getUniqueId());
        if (outgoing != null) {
            config.send(challenger, "duels.messages.request-pending", playerPlaceholder(outgoing.targetName()));
            return false;
        }
        long now = System.currentTimeMillis();
        int cooldownSeconds = config.duelRequestCooldownSeconds();
        Long last = requestCooldowns.getOrDefault(challenger.getUniqueId(), Map.of()).get(target.getUniqueId());
        if (cooldownSeconds > 0 && last != null) {
            long remainingMillis = last + cooldownSeconds * 1000L - now;
            if (remainingMillis > 0) {
                long remainingSeconds = (remainingMillis + 999L) / 1000L;
                config.send(challenger, "duels.messages.request-cooldown",
                        playerPlaceholder(target.getName()),
                        Placeholder.unparsed("seconds", Long.toString(remainingSeconds)));
                return false;
            }
        }
        if (!arenaManager.hasFreeArena()) {
            config.send(challenger, "duels.messages.arena-unavailable");
            return false;
        }
        DuelSettings clamped = clampSettings(settings);
        DuelRequest request = new DuelRequest(challenger.getUniqueId(), challenger.getName(),
                target.getUniqueId(), target.getName(), clamped, newToken(),
                now + config.duelRequestExpireSeconds() * 1000L);
        incomingRequests.computeIfAbsent(target.getUniqueId(), key -> new ArrayList<>()).add(request);
        requestCooldowns.computeIfAbsent(challenger.getUniqueId(), key -> new HashMap<>())
                .put(target.getUniqueId(), now);
        config.send(challenger, "duels.messages.request-sent", requestResolvers(target.getUniqueId(), target.getName(), clamped));
        sendRequestReceived(target, request);
        return true;
    }

    private void sendRequestReceived(Player target, DuelRequest request) {
        TagResolver[] base = requestResolvers(request.challenger(), request.challengerName(), request.settings());
        Component viewButton = chatButton("view",
                "/duel preview " + request.challengerName() + " " + request.token(), base);
        Component acceptButton = chatButton("accept",
                "/duel accept " + request.challengerName() + " " + request.token(), base);
        List<TagResolver> resolvers = new ArrayList<>(List.of(base));
        resolvers.add(Placeholder.component("view_button", viewButton));
        resolvers.add(Placeholder.component("accept_button", acceptButton));
        config.send(target, "duels.messages.request-received", resolvers.toArray(TagResolver[]::new));
    }

    /**
     * Accepts the pending request from the named challenger. The sender must be
     * the request target and an optional token must match the request token.
     */
    public void acceptRequest(Player target, String challengerName, String token) {
        if (target == null || challengerName == null) {
            return;
        }
        DuelRequest request = findRequest(target.getUniqueId(), challengerName);
        if (request == null) {
            config.send(target, "duels.messages.no-request", playerPlaceholder(challengerName));
            return;
        }
        if (request.isExpired(System.currentTimeMillis())) {
            removeRequest(request);
            notifyExpired(request, "request-expired", request.challenger(), request.targetName());
            config.send(target, "duels.messages.invalid-token");
            return;
        }
        if (token != null && !token.isEmpty() && !request.token().equals(token)) {
            config.send(target, "duels.messages.invalid-token");
            return;
        }
        Player challenger = Bukkit.getPlayer(request.challenger());
        if (challenger == null || !challenger.isOnline()) {
            removeRequest(request);
            config.send(target, "duels.messages.player-not-found", playerPlaceholder(request.challengerName()));
            return;
        }
        if (sessions.containsKey(target.getUniqueId())) {
            config.send(target, "duels.messages.you-busy");
            return;
        }
        if (sessions.containsKey(challenger.getUniqueId())) {
            config.send(target, "duels.messages.target-busy", playerPlaceholder(challenger.getName()));
            return;
        }
        DuelArena arena = arenaManager.acquireFreeArena();
        if (arena == null) {
            config.send(target, "duels.messages.arena-unavailable");
            return;
        }
        removeRequest(request);
        startPreparation(challenger, target, request.settings(), arena);
    }

    /** Cancels the sender's active preparation when the optional token matches. */
    public void cancelPreparation(Player player, String token) {
        if (player == null) {
            return;
        }
        DuelSession session = sessions.get(player.getUniqueId());
        if (session == null || session.state() != DuelState.PREPARING) {
            config.send(player, "duels.messages.preparation-cancel-none");
            return;
        }
        if (token != null && !token.isEmpty() && !session.token().equals(token)) {
            config.send(player, "duels.messages.invalid-token");
            return;
        }
        cancelSession(session, player.getUniqueId());
    }

    /**
     * True when the viewer may preview the target's inventory: the two players
     * are in the same session, or a pending request exists in either direction.
     * When a token is given it must match the session or request token.
     */
    public boolean canPreview(UUID viewerId, UUID targetId, String token) {
        if (viewerId == null || targetId == null || viewerId.equals(targetId)) {
            return false;
        }
        DuelSession session = sessions.get(viewerId);
        if (session != null && session.contains(targetId)
                && (token == null || token.isEmpty() || session.token().equals(token))) {
            return true;
        }
        for (List<DuelRequest> requests : incomingRequests.values()) {
            for (DuelRequest request : requests) {
                boolean pair = (request.challenger().equals(viewerId) && request.target().equals(targetId))
                        || (request.challenger().equals(targetId) && request.target().equals(viewerId));
                if (pair && !request.isExpired(System.currentTimeMillis())
                        && (token == null || token.isEmpty() || request.token().equals(token))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Challenge names for tab completing /duel accept. */
    public List<String> pendingChallengerNames(Player target) {
        List<String> names = new ArrayList<>();
        List<DuelRequest> requests = incomingRequests.get(target.getUniqueId());
        if (requests == null) {
            return names;
        }
        long now = System.currentTimeMillis();
        Set<String> unique = new LinkedHashSet<>();
        for (DuelRequest request : requests) {
            if (!request.isExpired(now)) {
                unique.add(request.challengerName());
            }
        }
        names.addAll(unique);
        return names;
    }

    /** Opponent names the viewer may preview, for tab completing /duel preview. */
    public List<String> previewTargetNames(Player viewer) {
        Set<String> names = new LinkedHashSet<>();
        UUID viewerId = viewer.getUniqueId();
        DuelSession session = sessions.get(viewerId);
        if (session != null) {
            Player other = Bukkit.getPlayer(session.other(viewerId));
            if (other != null) {
                names.add(other.getName());
            }
        }
        long now = System.currentTimeMillis();
        for (List<DuelRequest> requests : incomingRequests.values()) {
            for (DuelRequest request : requests) {
                if (request.isExpired(now)) {
                    continue;
                }
                if (request.challenger().equals(viewerId)) {
                    addOnlineName(names, request.target());
                } else if (request.target().equals(viewerId)) {
                    addOnlineName(names, request.challenger());
                }
            }
        }
        return new ArrayList<>(names);
    }

    private void addOnlineName(Set<String> names, UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            names.add(player.getName());
        }
    }

    private void startPreparation(Player challenger, Player target, DuelSettings settings, DuelArena arena) {
        stopTestScreen(challenger.getUniqueId());
        stopTestScreen(target.getUniqueId());
        DuelSession session = new DuelSession(challenger.getUniqueId(), challenger.getName(),
                target.getUniqueId(), target.getName(), clampSettings(settings), newToken(), arena.copy(),
                challenger.getLocation(), target.getLocation());
        sessions.put(challenger.getUniqueId(), session);
        sessions.put(target.getUniqueId(), session);
        sessionsByArena.put(arena.name(), session);
        challenger.closeInventory();
        target.closeInventory();
        sendPreparationMessage(challenger, session, target.getName());
        sendPreparationMessage(target, session, challenger.getName());
        int preparationSeconds = config.duelPreparationSeconds();
        int[] remaining = {preparationSeconds};
        sendPreparationActionbar(session, preparationSeconds);
        session.setTask(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!session.isActive() || session.state() != DuelState.PREPARING) {
                session.cancelTask();
                return;
            }
            remaining[0]--;
            if (remaining[0] <= 0) {
                session.cancelTask();
                beginArenaPhase(session);
                return;
            }
            sendPreparationActionbar(session, remaining[0]);
        }, 20L, 20L));
    }

    /** Shows the remaining preparation seconds on the action bar of both players every second. */
    private void sendPreparationActionbar(DuelSession session, int seconds) {
        String template = config.string("duels.messages.preparation-actionbar");
        if (template == null || template.isBlank()) {
            return;
        }
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 != null) {
            sendPreparationActionbar(p1, session, session.player1(), seconds);
        }
        if (p2 != null) {
            sendPreparationActionbar(p2, session, session.player2(), seconds);
        }
    }

    private void sendPreparationActionbar(Player player, DuelSession session, UUID viewerId, int seconds) {
        List<TagResolver> resolvers = new ArrayList<>();
        withSessionResolvers(resolvers, session, viewerId);
        resolvers.add(Placeholder.unparsed("seconds", Integer.toString(seconds)));
        player.sendActionBar(config.component("duels.messages.preparation-actionbar", resolvers.toArray(TagResolver[]::new)));
    }

    /**
     * Transitions from preparation to the arena: captures the arena snapshot
     * and both inventories, saves the state, teleports player 1 to spawn 1 and
     * player 2 to spawn 2, then starts the countdown.
     */
    private void beginArenaPhase(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.PREPARING) {
            return;
        }
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 == null || p2 == null || !p1.isOnline() || !p2.isOnline()) {
            abortSession(session, "duels.messages.preparation-cancelled");
            return;
        }
        DuelArena arena = session.arena();
        Location spawn1 = arena.spawnLocation(true);
        Location spawn2 = arena.spawnLocation(false);
        if (!arena.isValid() || spawn1 == null || spawn2 == null) {
            abortSession(session, "duels.messages.arena-unavailable");
            return;
        }
        ArenaSnapshot snapshot = arenaManager.captureSnapshot(arena);
        if (snapshot == null) {
            abortSession(session, "duels.messages.arena-unavailable");
            return;
        }
        session.setSnapshot(snapshot);
        // Close the inventory first so an item on the cursor returns to the inventory and is
        // part of the saved inventory snapshots below.
        p1.closeInventory();
        p2.closeInventory();
        session.setInitialSnapshot(p1.getUniqueId(), cloneItemArray(p1.getInventory().getContents()));
        session.setInitialSnapshot(p2.getUniqueId(), cloneItemArray(p2.getInventory().getContents()));
        session.setRoundStartSnapshot(p1.getUniqueId(), cloneItemArray(p1.getInventory().getContents()));
        session.setRoundStartSnapshot(p2.getUniqueId(), cloneItemArray(p2.getInventory().getContents()));
        session.setRound(1);
        session.setState(DuelState.COUNTDOWN);
        resetVitals(p1);
        resetVitals(p2);
        p1.teleport(spawn1);
        p2.teleport(spawn2);
        session.setAnchor(p1.getUniqueId(), p1.getLocation().clone());
        session.setAnchor(p2.getUniqueId(), p2.getLocation().clone());
        startCountdown(session);
    }

    /** Notifies both players, releases the arena and removes the session. */
    private void abortSession(DuelSession session, String messageKey) {
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 != null) {
            config.send(p1, messageKey);
        }
        if (p2 != null) {
            config.send(p2, messageKey);
        }
        cleanupSession(session);
    }

    private void cleanupSession(DuelSession session) {
        stopResultsScreen(session);
        session.cancelTask();
        session.deactivate();
        session.setState(DuelState.FINISHED);
        sessions.remove(session.player1(), session);
        sessions.remove(session.player2(), session);
        sessionsByArena.remove(session.arenaName(), session);
        arenaManager.release(session.arenaName());
        session.clearSnapshots();
    }

    /** Removes the results screen displays and animation task of a session. Safe to call twice. */
    private void stopResultsScreen(DuelSession session) {
        DuelResultsScreen screen = session.resultsScreen();
        if (screen != null) {
            screen.remove();
            session.setResultsScreen(null);
        }
        session.removeResultEntities();
    }

    /** Removes results-screen displays left behind by an earlier crash or an unclean shutdown. */
    private void cleanupOrphanDisplays() {
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getScoreboardTags().contains(DuelResultsScreen.ENTITY_TAG)) {
                    entity.remove();
                }
            }
        }
    }

    /**
     * Places both players on their spawns, resets their vitals, locks their
     * position and shows the title countdown (5, 4, 3, 2, 1), then starts the fight.
     */
    private void startCountdown(DuelSession session) {
        if (!session.isActive() || session.state() == DuelState.FINISHED) {
            return;
        }
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 == null || p2 == null || !p1.isOnline() || !p2.isOnline()) {
            abortSession(session, "duels.messages.preparation-cancelled");
            return;
        }
        Location spawn1 = session.arena().spawnLocation(true);
        Location spawn2 = session.arena().spawnLocation(false);
        if (spawn1 == null || spawn2 == null) {
            abortSession(session, "duels.messages.arena-unavailable");
            return;
        }
        session.cancelTask();
        session.setState(DuelState.COUNTDOWN);
        p1.closeInventory();
        p2.closeInventory();
        if (p1.isDead()) {
            p1.spigot().respawn();
        }
        if (p2.isDead()) {
            p2.spigot().respawn();
        }
        resetVitals(p1);
        resetVitals(p2);
        p1.teleport(spawn1);
        p2.teleport(spawn2);
        session.setAnchor(p1.getUniqueId(), p1.getLocation().clone());
        session.setAnchor(p2.getUniqueId(), p2.getLocation().clone());

        int countdownSeconds = config.duelCountdownSeconds();
        int[] remaining = {countdownSeconds};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                if (!session.isActive() || session.state() != DuelState.COUNTDOWN) {
                    session.cancelTask();
                    return;
                }
                if (remaining[0] > 0) {
                    showCountdownTitle(session, remaining[0]);
                    remaining[0]--;
                    return;
                }
                session.cancelTask();
                startFight(session);
            }
        }, 0L, 20L);
        session.setTask(task);
    }

    private void showCountdownTitle(DuelSession session, int seconds) {
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 != null) {
            TagResolver[] resolvers = withSessionResolvers(new ArrayList<>(), session, session.player1());
            showDuelTitle(p1, secondsTitle(resolvers, seconds), "duels.messages.countdown-subtitle", resolvers);
        }
        if (p2 != null) {
            TagResolver[] resolvers = withSessionResolvers(new ArrayList<>(), session, session.player2());
            showDuelTitle(p2, secondsTitle(resolvers, seconds), "duels.messages.countdown-subtitle", resolvers);
        }
    }

    private Component secondsTitle(TagResolver[] resolvers, int seconds) {
        List<TagResolver> list = new ArrayList<>(List.of(resolvers));
        list.add(Placeholder.unparsed("seconds", Integer.toString(seconds)));
        return config.component("duels.messages.countdown-title", list.toArray(TagResolver[]::new));
    }

    private void startFight(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.COUNTDOWN) {
            return;
        }
        session.setState(DuelState.FIGHTING);
        Player p1 = Bukkit.getPlayer(session.player1());
        Player p2 = Bukkit.getPlayer(session.player2());
        if (p1 != null) {
            TagResolver[] resolvers = withSessionResolvers(new ArrayList<>(), session, session.player1());
            showDuelTitle(p1, config.component("duels.messages.fight-title", resolvers),
                    config.component("duels.messages.fight-subtitle", resolvers));
        }
        if (p2 != null) {
            TagResolver[] resolvers = withSessionResolvers(new ArrayList<>(), session, session.player2());
            showDuelTitle(p2, config.component("duels.messages.fight-title", resolvers),
                    config.component("duels.messages.fight-subtitle", resolvers));
        }
    }

    private void showDuelTitle(Player player, Component title, Component subtitle) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Title.Times times = Title.Times.times(
                Duration.ofMillis(config.duelTitleFadeIn() * 50L),
                Duration.ofMillis(config.duelTitleStay() * 50L),
                Duration.ofMillis(config.duelTitleFadeOut() * 50L));
        player.showTitle(Title.title(title, subtitle, times));
    }

    private void showDuelTitle(Player player, Component title, String subtitlePath, TagResolver[] resolvers) {
        showDuelTitle(player, title, config.component(subtitlePath, resolvers));
    }

    private static ItemStack[] cloneItemArray(ItemStack[] source) {
        if (source == null) {
            return null;
        }
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            if (source[i] != null) {
                copy[i] = source[i].clone();
            }
        }
        return copy;
    }

    /** Full health, food, air and no fire or potion effects. */
    private void resetVitals(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) {
            return;
        }
        player.clearActivePotionEffects();
        player.setAbsorptionAmount(0.0);
        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        double max = maxHealth != null ? maxHealth.getValue() : 20.0;
        if (max <= 0.0) {
            max = 20.0;
        }
        player.setHealth(max);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExhaustion(0.0f);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setRemainingAir(player.getMaximumAir());
        player.setVelocity(new Vector(0.0, 0.0, 0.0));
    }

    private void sendPreparationMessage(Player recipient, DuelSession session, String opponentName) {
        TagResolver[] base = withSessionResolvers(new ArrayList<>(), session, recipient.getUniqueId());
        Component viewButton = chatButton("view",
                "/duel preview " + opponentName + " " + session.token(), base);
        Component cancelButton = chatButton("cancel", "/duel cancel " + session.token(), base);
        List<TagResolver> resolvers = new ArrayList<>(List.of(base));
        resolvers.add(Placeholder.unparsed("seconds", Integer.toString(config.duelPreparationSeconds())));
        resolvers.add(Placeholder.component("view_button", viewButton));
        resolvers.add(Placeholder.component("cancel_button", cancelButton));
        config.send(recipient, "duels.messages.preparing", resolvers.toArray(TagResolver[]::new));
    }

    private void cancelSession(DuelSession session, UUID cancellerId) {
        stopResultsScreen(session);
        session.cancelTask();
        session.deactivate();
        session.setState(DuelState.FINISHED);
        sessions.remove(session.player1(), session);
        sessions.remove(session.player2(), session);
        sessionsByArena.remove(session.arenaName(), session);
        arenaManager.release(session.arenaName());
        session.clearSnapshots();
        Player canceller = Bukkit.getPlayer(cancellerId);
        if (canceller != null) {
            config.send(canceller, "duels.messages.preparation-cancelled");
        }
        Player other = Bukkit.getPlayer(session.other(cancellerId));
        if (other != null) {
            config.send(other, "duels.messages.preparation-cancelled-other",
                    playerPlaceholder(session.nameOf(cancellerId)));
        }
    }

    private DuelRequest findRequest(UUID targetId, String challengerName) {
        List<DuelRequest> requests = incomingRequests.get(targetId);
        if (requests == null) {
            return null;
        }
        for (DuelRequest request : requests) {
            if (request.challengerName().equalsIgnoreCase(challengerName)) {
                return request;
            }
        }
        return null;
    }

    private DuelRequest findOutgoing(UUID challengerId) {
        for (List<DuelRequest> requests : incomingRequests.values()) {
            for (DuelRequest request : requests) {
                if (request.challenger().equals(challengerId)) {
                    return request;
                }
            }
        }
        return null;
    }

    private void removeRequest(DuelRequest request) {
        List<DuelRequest> requests = incomingRequests.get(request.target());
        if (requests != null) {
            requests.remove(request);
            if (requests.isEmpty()) {
                incomingRequests.remove(request.target());
            }
        }
    }

    private DuelSettings clampSettings(DuelSettings settings) {
        DuelSettings base = settings == null ? defaultSettings() : settings;
        int min = config.duelMinFirstTo();
        int max = config.duelMaxFirstTo();
        int firstTo = Math.max(min, Math.min(max, base.firstTo()));
        return base.withFirstTo(firstTo);
    }

    private Component chatButton(String key, String command, TagResolver... resolvers) {
        Component label = config.component("duels.buttons." + key + ".label", resolvers);
        Component hover = config.component("duels.buttons." + key + ".hover", resolvers);
        return label.clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(hover));
    }

    private TagResolver[] requestResolvers(UUID playerId, String otherName, DuelSettings settings) {
        List<TagResolver> resolvers = new ArrayList<>();
        addNameResolvers(resolvers, playerId, otherName);
        addSettingsResolvers(resolvers, settings);
        return resolvers.toArray(TagResolver[]::new);
    }

    /** Adds the shared name placeholders plus the live rank, rank icon and ELO of that player. */
    private void addNameResolvers(List<TagResolver> resolvers, UUID playerId, String name) {
        String safeName = name == null ? "" : name;
        resolvers.add(Placeholder.unparsed("player", safeName));
        resolvers.add(Placeholder.unparsed("target", safeName));
        resolvers.add(Placeholder.unparsed("opponent", safeName));
        resolvers.add(Placeholder.unparsed("challenger", safeName));
        int elo = playerId == null ? DuelRatingProvider.DEFAULT_ELO : ratingProvider.elo(playerId);
        String rank = playerId == null ? DuelRankProvider.DEFAULT_RANK : rankProvider.rank(playerId);
        resolvers.add(Placeholder.component("rank", Text.parse(rank == null ? "" : rank)));
        resolvers.add(Placeholder.unparsed("rank_icon", rankIcon(playerId, elo)));
        resolvers.add(Placeholder.unparsed("elo", config.raw(elo)));
        resolvers.add(Placeholder.unparsed("elo_raw", Integer.toString(elo)));
    }

    private String rankIcon(UUID playerId, int elo) {
        if (statsService == null || playerId == null) {
            return "";
        }
        return statsService.tier(elo).icon();
    }

    private TagResolver[] withSessionResolvers(List<TagResolver> resolvers, DuelSession session, UUID viewerId) {
        UUID otherId = session.other(viewerId);
        addNameResolvers(resolvers, otherId, session.nameOf(otherId));
        resolvers.add(Placeholder.unparsed("arena", session.arenaName()));
        resolvers.add(Placeholder.unparsed("round", Integer.toString(session.round())));
        resolvers.add(Placeholder.unparsed("score1", Integer.toString(session.wins1())));
        resolvers.add(Placeholder.unparsed("score2", Integer.toString(session.wins2())));
        resolvers.add(Placeholder.unparsed("score", session.wins1() + " - " + session.wins2()));
        addSettingsResolvers(resolvers, session.settings());
        return resolvers.toArray(TagResolver[]::new);
    }

    private void addSettingsResolvers(List<TagResolver> resolvers, DuelSettings settings) {
        resolvers.add(Placeholder.unparsed("first_to", Integer.toString(settings.firstTo())));
        resolvers.add(Placeholder.unparsed("best_of", Integer.toString(settings.bestOf())));
        resolvers.add(Placeholder.unparsed("keep_inventory", config.duelBoolText(settings.keepInventory())));
        resolvers.add(Placeholder.unparsed("building", config.duelBoolText(settings.building())));
        resolvers.add(Placeholder.unparsed("rekit", config.duelBoolText(settings.rekit())));
    }

    private static TagResolver playerPlaceholder(String name) {
        return Placeholder.unparsed("player", name == null ? "" : name);
    }

    /**
     * Emergency cleanup when the plugin disables: cancels every task, restores
     * every arena snapshot, unlocks and returns both players of every running
     * duel and clears all requests. No player stays locked or invulnerable.
     */
    public void shutdown() {
        if (requestCleanupTask != null) {
            requestCleanupTask.cancel();
            requestCleanupTask = null;
        }
        incomingRequests.clear();
        requestCooldowns.clear();
        stopAllTestScreens();
        for (DuelSession session : new LinkedHashSet<>(sessions.values())) {
            emergencyCleanup(session);
        }
        sessions.clear();
        sessionsByArena.clear();
        arenaManager.releaseAll();
        pendingReturns.clear();
        cleanupOrphanDisplays();
    }

    private void emergencyCleanup(DuelSession session) {
        if (session == null) {
            return;
        }
        stopResultsScreen(session);
        session.cancelTask();
        session.deactivate();
        session.setState(DuelState.FINISHED);
        ArenaSnapshot snapshot = session.snapshot();
        if (snapshot != null) {
            try {
                snapshot.restoreSync();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not restore a duel arena while disabling SpongeKits.", e);
            }
        }
        for (UUID id : List.of(session.player1(), session.player2())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            try {
                player.closeInventory();
                if (session.isInventoryCleared()) {
                    restoreSavedRoundInventory(session, id, player);
                }
                if (player.isDead()) {
                    player.spigot().respawn();
                }
                resetVitals(player);
                Location original = session.originalLocation(id);
                if (original != null) {
                    player.teleport(original);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not return a duel player while disabling SpongeKits.", e);
            }
        }
        session.clearSnapshots();
        sessions.remove(session.player1(), session);
        sessions.remove(session.player2(), session);
        sessionsByArena.remove(session.arenaName(), session);
        arenaManager.release(session.arenaName());
    }

    /** Removes expired duel requests and notifies both players when one expires. */
    private void cleanupRequests() {
        long now = System.currentTimeMillis();
        List<UUID> emptyTargets = new ArrayList<>();
        for (Map.Entry<UUID, List<DuelRequest>> entry : incomingRequests.entrySet()) {
            List<DuelRequest> requests = entry.getValue();
            requests.removeIf(request -> {
                if (!request.isExpired(now)) {
                    return false;
                }
                notifyExpired(request, "request-expired", request.challenger(), request.targetName());
                notifyExpired(request, "request-expired-target", request.target(), request.challengerName());
                return true;
            });
            if (requests.isEmpty()) {
                emptyTargets.add(entry.getKey());
            }
        }
        for (UUID target : emptyTargets) {
            incomingRequests.remove(target);
        }
        long pruneAfter = Math.max(300_000L, config.duelRequestCooldownSeconds() * 1000L + 60_000L);
        requestCooldowns.values().forEach(map -> map.values().removeIf(time -> now - time > pruneAfter));
        requestCooldowns.values().removeIf(Map::isEmpty);
    }

    private void notifyExpired(DuelRequest request, String messageKey, UUID recipientId, String otherName) {
        Player recipient = Bukkit.getPlayer(recipientId);
        if (recipient != null) {
            config.send(recipient, "duels.messages." + messageKey, playerPlaceholder(otherName));
        }
    }

    // ------------------------------------------------------------------ combat and round flow

    /**
     * Intercepts lethal damage during a fight (so the loser never dies and items
     * never scatter), keeps both players invulnerable outside the fight, and
     * stops participants and non-participants from hurting each other.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDuelDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        DuelSession session = sessions.get(victim.getUniqueId());
        if (session != null) {
            if (session.state() != DuelState.FIGHTING) {
                event.setCancelled(true);
                return;
            }
            if (event instanceof EntityDamageByEntityEvent byEntity) {
                Player attacker = resolveAttacker(byEntity.getDamager());
                if (attacker != null && !session.contains(attacker.getUniqueId())) {
                    event.setCancelled(true);
                    return;
                }
            }
            double remaining = victim.getHealth() + victim.getAbsorptionAmount() - event.getFinalDamage();
            if (remaining <= 1.0E-6) {
                // Let vanilla pop a held Totem of Undying and keep the round going. Void, /kill
                // and similar out-of-world damage cannot be saved by a totem.
                if (holdsTotem(victim) && totemCanSave(event.getCause())) {
                    return;
                }
                event.setCancelled(true);
                Player winner = Bukkit.getPlayer(session.other(victim.getUniqueId()));
                if (winner != null && winner.isOnline()) {
                    endRound(session, winner, victim, victim.getLocation().clone());
                }
            }
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            Player attacker = resolveAttacker(byEntity.getDamager());
            if (attacker != null) {
                DuelSession attackerSession = sessions.get(attacker.getUniqueId());
                if (attackerSession != null && attackerSession.state() != DuelState.FINISHED) {
                    event.setCancelled(true);
                }
            }
        }
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    /** True when the player holds a Totem of Undying in the main hand or the off hand. */
    private static boolean holdsTotem(Player player) {
        return player.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || player.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING;
    }

    /** Totems never activate against out-of-world damage such as the void or /kill. */
    private static boolean totemCanSave(DamageCause cause) {
        return cause != DamageCause.VOID && cause != DamageCause.KILL && cause != DamageCause.SUICIDE;
    }

    /**
     * Fallback when a participant still dies (for example /kill or a plugin
     * killing the player): no items or experience drop, the death message is
     * hidden, the round is resolved if needed and the player respawns safely.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        DuelSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.setShowDeathMessages(false);
        event.deathMessage(null);
        if (session.state() == DuelState.FIGHTING) {
            Player winner = Bukkit.getPlayer(session.other(player.getUniqueId()));
            if (winner != null && winner.isOnline()) {
                endRound(session, winner, player, player.getLocation().clone());
            }
        }
        scheduleRespawn(player.getUniqueId());
    }

    /** Respawns a dead participant on the next tick and returns them to their arena spawn. */
    private void scheduleRespawn(UUID playerId) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(playerId);
            if (online == null) {
                return;
            }
            if (online.isDead()) {
                online.spigot().respawn();
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player respawned = Bukkit.getPlayer(playerId);
                if (respawned == null || !respawned.isOnline()) {
                    return;
                }
                DuelSession session = sessions.get(playerId);
                if (session == null) {
                    return;
                }
                DuelState state = session.state();
                if (state == DuelState.COUNTDOWN || state == DuelState.FIGHTING || state == DuelState.ROUND_PAUSE) {
                    resetVitals(respawned);
                    Location spawn = session.spawnFor(playerId);
                    if (spawn != null) {
                        respawned.teleport(spawn);
                    }
                    if (state == DuelState.COUNTDOWN) {
                        session.setAnchor(playerId, respawned.getLocation().clone());
                    }
                } else if (state == DuelState.PREPARING) {
                    resetVitals(respawned);
                    Location original = session.originalLocation(playerId);
                    if (original != null) {
                        respawned.teleport(original);
                    }
                } else if (state == DuelState.MATCH_END && !session.isFinishing()) {
                    resetVitals(respawned);
                    Location spawn = session.spawnFor(playerId);
                    if (spawn != null) {
                        respawned.teleport(spawn);
                    }
                }
            });
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        DuelSession session = sessions.get(event.getPlayer().getUniqueId());
        if (session == null) {
            return;
        }
        DuelState state = session.state();
        if (state == DuelState.COUNTDOWN || state == DuelState.FIGHTING || state == DuelState.ROUND_PAUSE) {
            Location spawn = session.spawnFor(event.getPlayer().getUniqueId());
            if (spawn != null) {
                event.setRespawnLocation(spawn);
            }
        } else if (state == DuelState.MATCH_END && !session.isFinishing()) {
            Location spawn = session.spawnFor(event.getPlayer().getUniqueId());
            if (spawn != null) {
                event.setRespawnLocation(spawn);
            }
        }
    }

    /**
     * Ends the current round: adds the win, shows the round result, resets
     * health, food, fire and potions and either starts the match end flow or the
     * short invulnerable pause before the next round.
     */
    private void endRound(DuelSession session, Player winner, Player loser, Location loserLocation) {
        if (!session.isActive() || session.state() != DuelState.FIGHTING) {
            return;
        }
        session.cancelTask();
        UUID winnerId = winner.getUniqueId();
        UUID loserId = loser.getUniqueId();
        session.addWin(winnerId);
        session.setMatchResult(winnerId, loserId, loserLocation);
        // Save both inventories and cursor stacks right before a possible intermission clear.
        captureEndOfRoundInventory(session, winner, loser);
        boolean matchWon = session.winsOf(winnerId) >= session.settings().firstTo();
        if (!matchWon) {
            // The 3-second intermission starts now: neither player holds items until the next round.
            session.setInventoryCleared(true);
            clearRoundInventory(winner);
            clearRoundInventory(loser);
        }
        for (UUID id : List.of(session.player1(), session.player2())) {
            Player participant = Bukkit.getPlayer(id);
            if (participant != null) {
                config.send(participant, "duels.messages.round-over", roundResolvers(session, id));
            }
        }
        if (matchWon) {
            beginMatchEnd(session);
            return;
        }
        session.setState(DuelState.ROUND_PAUSE);
        resetVitals(Bukkit.getPlayer(session.player1()));
        resetVitals(Bukkit.getPlayer(session.player2()));
        showRoundTitles(session, winnerId);
        long pauseTicks = Math.max(0L, config.duelRoundPauseSeconds() * 20L);
        session.setTask(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            session.setTask(null);
            if (session.isActive() && session.state() == DuelState.ROUND_PAUSE) {
                betweenRounds(session);
            }
        }, pauseTicks));
    }

    private void showRoundTitles(DuelSession session, UUID winnerId) {
        UUID loserId = session.other(winnerId);
        Player winner = Bukkit.getPlayer(winnerId);
        Player loser = Bukkit.getPlayer(loserId);
        if (winner != null) {
            TagResolver[] resolvers = roundResolvers(session, winnerId);
            showDuelTitle(winner, config.component("duels.messages.round-title-winner", resolvers),
                    config.component("duels.messages.round-subtitle-winner", resolvers));
        }
        if (loser != null) {
            TagResolver[] resolvers = roundResolvers(session, loserId);
            showDuelTitle(loser, config.component("duels.messages.round-title-loser", resolvers),
                    config.component("duels.messages.round-subtitle-loser", resolvers));
        }
    }

    private TagResolver[] roundResolvers(DuelSession session, UUID viewerId) {
        UUID winnerId = session.matchWinner();
        UUID loserId = session.matchLoser();
        String winnerName = winnerId == null ? "" : session.nameOf(winnerId);
        String loserName = loserId == null ? "" : session.nameOf(loserId);
        List<TagResolver> list = new ArrayList<>();
        withSessionResolvers(list, session, viewerId);
        list.add(Placeholder.unparsed("winner", winnerName));
        list.add(Placeholder.unparsed("loser", loserName));
        return list.toArray(TagResolver[]::new);
    }

    /**
     * Restores the arena snapshot in batches after the round pause, applies the
     * inventory rules for the next round and starts the next countdown.
     */
    private void betweenRounds(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.ROUND_PAUSE) {
            return;
        }
        ArenaSnapshot snapshot = session.snapshot();
        if (snapshot == null) {
            afterRestoreNextRound(session);
            return;
        }
        BukkitTask task = snapshot.restoreAsync(plugin, config.duelRestoreBlocksPerTick(), () -> {
            session.setTask(null);
            if (!session.isActive() || session.state() != DuelState.ROUND_PAUSE) {
                return;
            }
            afterRestoreNextRound(session);
        });
        session.setTask(task);
    }

    private void afterRestoreNextRound(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.ROUND_PAUSE) {
            return;
        }
        applyBetweenRoundInventory(session);
        session.setInventoryCleared(false);
        session.setRound(session.round() + 1);
        startCountdown(session);
    }

    /** Saves both players' full inventories and cursor stacks right before the round ends. */
    private void captureEndOfRoundInventory(DuelSession session, Player first, Player second) {
        capturePlayerInventory(session, session.player1(), first);
        capturePlayerInventory(session, session.player2(), second);
    }

    private void capturePlayerInventory(DuelSession session, UUID playerId, Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        session.setEndOfRoundSnapshot(playerId, cloneItemArray(player.getInventory().getContents()));
        ItemStack cursor = player.getItemOnCursor();
        session.setEndCursor(playerId, cursor == null || cursor.getType().isAir() ? null : cursor.clone());
    }

    /** Clears main storage, hotbar, armor, offhand and cursor so nobody holds items in the intermission. */
    private void clearRoundInventory(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        // Clear the cursor first so closing an open inventory cannot return or drop the saved stack.
        player.setItemOnCursor(null);
        player.closeInventory();
        player.getInventory().clear();
    }

    /** Gives a saved cursor stack back after an inventory restore; overflow drops at the player. */
    private void restoreCursorItem(Player player, ItemStack cursor) {
        if (player == null || cursor == null || cursor.getType().isAir()) {
            return;
        }
        for (ItemStack leftover : player.getInventory().addItem(cursor.clone()).values()) {
            if (leftover == null || leftover.getType().isAir()) {
                continue;
            }
            Item dropped = player.getWorld().dropItem(player.getLocation(), leftover);
            if (dropped != null) {
                dropped.setPickupDelay(10);
            }
        }
    }

    /**
     * Inventory matrix at the start of the next round: ReKit ON refills both players with their
     * cloned initialSnapshot; ReKit OFF restores the endOfRoundSnapshot saved right before the
     * intermission clear, so remaining items and durability carry over cleanly.
     */
    private void applyBetweenRoundInventory(DuelSession session) {
        for (UUID id : List.of(session.player1(), session.player2())) {
            refillBetweenRounds(session, id, Bukkit.getPlayer(id));
        }
    }

    /** Restores one participant's next-round inventory: initialSnapshot (ReKit) or endOfRoundSnapshot. */
    private void refillBetweenRounds(DuelSession session, UUID playerId, Player player) {
        boolean rekit = session.settings().rekit();
        ItemStack[] next = rekit ? session.initialSnapshot(playerId) : session.endOfRoundSnapshot(playerId);
        if (next == null) {
            next = session.roundStartSnapshot(playerId);
        }
        if (next == null) {
            next = session.initialSnapshot(playerId);
        }
        if (player != null && next != null) {
            restoreInventory(player, next);
            if (!rekit) {
                restoreCursorItem(player, session.endCursor(playerId));
            }
        }
        session.setRoundStartSnapshot(playerId, cloneItemArray(next));
        session.setEndOfRoundSnapshot(playerId, null);
        session.setEndCursor(playerId, null);
    }

    private void restoreInventory(Player player, ItemStack[] snapshot) {
        if (player == null || snapshot == null) {
            return;
        }
        ItemStack[] copy = cloneItemArray(snapshot);
        // Drop any carried stack before replacing the whole inventory so it cannot duplicate or leak.
        player.setItemOnCursor(null);
        player.closeInventory();
        player.getInventory().clear();
        int size = player.getInventory().getSize();
        if (copy.length == size) {
            player.getInventory().setContents(copy);
            return;
        }
        ItemStack[] sized = new ItemStack[size];
        System.arraycopy(copy, 0, sized, 0, Math.min(copy.length, size));
        player.getInventory().setContents(sized);
    }

    /**
     * Match end: shows YOU WON (green) / YOU LOST (red), waits the victory delay,
     * restores the arena, applies the end-of-match inventory matrix (including
     * controlled loser drops when Keep Inventory is OFF) and returns both
     * players to their saved original locations.
     */
    private void beginMatchEnd(DuelSession session) {
        if (!session.isActive()) {
            return;
        }
        session.cancelTask();
        session.setState(DuelState.MATCH_END);
        UUID winnerId = session.matchWinner();
        UUID loserId = session.matchLoser();
        if (winnerId == null || loserId == null) {
            session.setRestoreDone(false);
            session.setResultsDone(true);
            beginMatchCleanup(session);
            return;
        }
        Player winner = Bukkit.getPlayer(winnerId);
        Player loser = Bukkit.getPlayer(loserId);
        resetVitals(winner);
        resetVitals(loser);
        DuelStatsService.EloChange eloChange = applyElo(session, winnerId, loserId);
        if (winner != null) {
            TagResolver[] resolvers = roundResolvers(session, winnerId);
            showDuelTitle(winner, config.component("duels.messages.match-win-title", resolvers),
                    config.component("duels.messages.match-win-subtitle", resolvers));
            config.send(winner, "duels.messages.match-win-message", resolvers);
        }
        if (loser != null) {
            TagResolver[] resolvers = roundResolvers(session, loserId);
            showDuelTitle(loser, config.component("duels.messages.match-lose-title", resolvers),
                    config.component("duels.messages.match-lose-subtitle", resolvers));
            config.send(loser, "duels.messages.match-lose-message", resolvers);
        }
        try {
            startResultsScreen(session, eloChange);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not start the duel results screen.", e);
            stopResultsScreen(session);
            session.setResultsDone(true);
        }
        long delayTicks = Math.max(0L, config.duelVictoryDelaySeconds() * 20L);
        session.setTask(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            session.setTask(null);
            if (session.isActive() && session.state() == DuelState.MATCH_END) {
                beginMatchCleanup(session);
            }
        }, delayTicks));
    }

    /** Applies and stores the ELO change of a completed match exactly once. */
    private DuelStatsService.EloChange applyElo(DuelSession session, UUID winnerId, UUID loserId) {
        if (statsService == null) {
            session.setEloChange(null);
            return null;
        }
        try {
            DuelStatsService.EloChange change = statsService.applyResult(winnerId, session.nameOf(winnerId),
                    loserId, session.nameOf(loserId), session.settings());
            session.setEloChange(change);
            return change;
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not update the duel ELO ratings.", e);
            session.setEloChange(null);
            return null;
        }
    }

    /**
     * Spawns the personal camera-locked 2D results screen of both online players and starts
     * its timers. A just-defeated player is respawned first (up to a few ticks), so the
     * spectator camera lock is never applied on the death screen.
     */
    private void startResultsScreen(DuelSession session, DuelStatsService.EloChange change) {
        startResultsScreen(session, change, RESULTS_RESPAWN_RETRIES);
    }

    private void startResultsScreen(DuelSession session, DuelStatsService.EloChange change, int retriesLeft) {
        if (statsService == null || change == null || config.duelResultsSeconds() <= 0) {
            session.setResultsDone(true);
            return;
        }
        if (!session.isActive() || session.state() != DuelState.MATCH_END || session.isFinishing()) {
            session.setResultsDone(true);
            return;
        }
        if (retriesLeft > 0 && anyParticipantDead(session)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!session.isActive() || session.state() != DuelState.MATCH_END || session.isFinishing()) {
                    return;
                }
                try {
                    startResultsScreen(session, change, retriesLeft - 1);
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not start the duel results screen.", e);
                    stopResultsScreen(session);
                    session.setResultsDone(true);
                    maybeFinishMatch(session);
                }
            });
            return;
        }
        DuelResultsScreen screen = new DuelResultsScreen(plugin, config, statsService, session, () -> {
            session.setResultsDone(true);
            maybeFinishMatch(session);
        });
        // Register the screen first, so every failure path can release the cameras it locked.
        session.setResultsScreen(screen);
        try {
            UUID winnerId = session.matchWinner();
            UUID loserId = session.matchLoser();
            if (winnerId != null && loserId != null) {
                stopTestScreen(winnerId);
                stopTestScreen(loserId);
                Player winner = Bukkit.getPlayer(winnerId);
                if (winner != null && winner.isOnline()) {
                    screen.addViewer(winner, true, change.winner(), change.applied(), session.nameOf(loserId),
                            session.winsOf(winnerId), session.winsOf(loserId),
                            statsService.snapshot(winnerId, session.nameOf(winnerId)));
                }
                Player loser = Bukkit.getPlayer(loserId);
                if (loser != null && loser.isOnline()) {
                    screen.addViewer(loser, false, change.loser(), change.applied(), session.nameOf(winnerId),
                            session.winsOf(loserId), session.winsOf(winnerId),
                            statsService.snapshot(loserId, session.nameOf(loserId)));
                }
            }
            if (!screen.hasCards()) {
                stopResultsScreen(session);
                session.setResultsDone(true);
                maybeFinishMatch(session);
                return;
            }
            screen.start();
        } catch (RuntimeException e) {
            stopResultsScreen(session);
            session.setResultsDone(true);
            maybeFinishMatch(session);
            throw e;
        }
    }

    /** True while an online participant of the session is still on the death screen. */
    private boolean anyParticipantDead(DuelSession session) {
        for (UUID id : List.of(session.player1(), session.player2())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline() && player.isDead()) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ admin test HUD

    /**
     * Shows the camera-locked 2D results HUD preview to an admin using their real current ELO
     * and rank with a simulated +32 ELO (win) or -15 ELO (lose) change. Saved stats are never
     * changed. A previous preview of the same admin is removed first.
     *
     * @return {@code true} when the preview HUD was spawned
     */
    public boolean showTestHud(Player player, boolean win) {
        if (player == null || !player.isOnline() || statsService == null) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        DuelSession active = sessions.get(playerId);
        if (active != null && active.isActive()) {
            return false;
        }
        stopTestScreen(playerId);
        int currentElo = statsService.elo(playerId);
        int minElo = config.duelMinElo();
        int newElo = win
                ? currentElo + TEST_WIN_DELTA
                : Math.max(Math.min(currentElo, minElo), currentElo + TEST_LOSE_DELTA);
        int oldIndex = statsService.tierIndex(currentElo);
        int newIndex = statsService.tierIndex(newElo);
        RankTier oldTier = statsService.tier(currentElo);
        RankTier newTier = statsService.tier(newElo);
        DuelStatsService.EloSide side = new DuelStatsService.EloSide(currentElo, newElo, oldTier, newTier,
                oldIndex, newIndex);
        DuelStatsService.DuelSnapshot snapshot = statsService.snapshot(playerId, player.getName());
        String opponent = config.string("duels.admin.test-opponent", "Test Opponent");
        if (opponent == null || opponent.isBlank()) {
            opponent = "Test Opponent";
        }
        AtomicReference<DuelResultsScreen> reference = new AtomicReference<>();
        DuelResultsScreen screen = new DuelResultsScreen(plugin, config, statsService, null, () -> {
            DuelResultsScreen current = reference.get();
            if (current != null) {
                testScreens.remove(playerId, current);
            }
        });
        reference.set(screen);
        boolean added = screen.addViewer(player, win, side, true, opponent,
                win ? 1 : 0, win ? 0 : 1, snapshot);
        if (!added || !screen.hasCards()) {
            screen.remove();
            return false;
        }
        testScreens.put(playerId, screen);
        try {
            screen.start(Math.max(1, config.duelResultsSeconds()));
        } catch (RuntimeException e) {
            stopTestScreen(playerId);
            return false;
        }
        return true;
    }

    private void stopTestScreen(UUID playerId) {
        DuelResultsScreen screen = testScreens.remove(playerId);
        if (screen != null) {
            screen.remove();
        }
    }

    private void stopAllTestScreens() {
        if (testScreens.isEmpty()) {
            return;
        }
        for (DuelResultsScreen screen : new ArrayList<>(testScreens.values())) {
            screen.remove();
        }
        testScreens.clear();
    }

    /** Finishes the match once both the arena restore and the results screen have ended. */
    private void maybeFinishMatch(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.MATCH_END || session.isFinishing()) {
            return;
        }
        if (session.isRestoreDone() && session.isResultsDone()) {
            completeMatchFinish(session, null);
        }
    }

    /** Restores the arena after the victory delay; the match ends when both restore and screen are done. */
    private void beginMatchCleanup(DuelSession session) {
        if (!session.isActive() || session.state() != DuelState.MATCH_END || session.isFinishing()) {
            return;
        }
        ArenaSnapshot snapshot = session.snapshot();
        if (snapshot == null) {
            session.setRestoreDone(true);
            maybeFinishMatch(session);
            return;
        }
        BukkitTask task = snapshot.restoreAsync(plugin, config.duelRestoreBlocksPerTick(), () -> {
            session.setTask(null);
            if (session.isActive() && session.state() == DuelState.MATCH_END && !session.isFinishing()) {
                session.setRestoreDone(true);
                maybeFinishMatch(session);
            }
        });
        session.setTask(task);
    }

    /**
     * Final match cleanup. Runs once per session.
     *
     * @param quitter the quitting player when the cleanup is forced by a disconnect
     */
    private void completeMatchFinish(DuelSession session, Player quitter) {
        if (!session.isActive() || !session.beginFinishing()) {
            return;
        }
        try {
            session.cancelTask();
            stopResultsScreen(session);
            DuelSettings settings = session.settings();
            UUID winnerId = session.matchWinner();
            UUID loserId = session.matchLoser();
            Player winner = resolveParticipant(winnerId, quitter);
            Player loser = resolveParticipant(loserId, quitter);

            try {
                applyMatchEndInventory(session, settings, winnerId, loserId, winner, loser, quitter);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not apply the duel match-end inventory rules.", e);
            }

            returnPlayerSafely(session, winnerId, winner, quitter);
            returnPlayerSafely(session, loserId, loser, quitter);
        } finally {
            cleanupSession(session);
        }
    }

    /** Applies the Keep Inventory x ReKit matrix to the winner and the loser. */
    private void applyMatchEndInventory(DuelSession session, DuelSettings settings, UUID winnerId, UUID loserId,
                                        Player winner, Player loser, Player quitter) {
        boolean cleared = session.isInventoryCleared();
        if (winner != null) {
            if (settings.rekit()) {
                restoreInventory(winner, session.initialSnapshot(winnerId));
            } else if (cleared) {
                // A forfeit during the intermission: give the saved end-of-round items back.
                restoreSavedRoundInventory(session, winnerId, winner);
            }
        }
        if (loser == null) {
            return;
        }
        if (settings.keepInventory()) {
            if (settings.rekit()) {
                restoreInventory(loser, session.initialSnapshot(loserId));
            } else if (cleared) {
                restoreSavedRoundInventory(session, loserId, loser);
            }
            return;
        }
        ItemStack[] savedRound = session.endOfRoundSnapshot(loserId);
        ItemStack[] dropSource;
        if (settings.rekit()) {
            dropSource = session.initialSnapshot(loserId);
        } else if (cleared && savedRound != null) {
            dropSource = savedRound;
        } else {
            dropSource = cloneItemArray(loser.getInventory().getContents());
        }
        List<ItemStack> drops = new ArrayList<>();
        if (dropSource != null) {
            for (ItemStack stack : dropSource) {
                if (stack != null && !stack.getType().isAir() && stack.getAmount() > 0) {
                    drops.add(stack.clone());
                }
            }
        }
        // Carried cursor stack: saved with the round snapshot when cleared, otherwise live.
        ItemStack cursorStack = cleared && !settings.rekit() ? session.endCursor(loserId) : loser.getItemOnCursor();
        if (cursorStack != null && !cursorStack.getType().isAir()) {
            drops.add(cursorStack.clone());
        }
        loser.setItemOnCursor(null);
        loser.getInventory().clear();
        boolean disconnected = quitter != null && quitter.getUniqueId().equals(loserId);
        Location dropLocation = disconnected ? session.spawnFor(loserId) : session.matchLoserLocation();
        if (dropLocation == null) {
            dropLocation = session.spawnFor(loserId);
        }
        dropItems(dropLocation, drops);
    }

    /** Restores an inventory saved right before the intermission clear, including the cursor stack. */
    private void restoreSavedRoundInventory(DuelSession session, UUID playerId, Player player) {
        ItemStack[] saved = session.endOfRoundSnapshot(playerId);
        if (saved == null) {
            return;
        }
        restoreInventory(player, saved);
        restoreCursorItem(player, session.endCursor(playerId));
    }

    /** Returns one participant home; a failure for one player never blocks the other player. */
    private void returnPlayerSafely(DuelSession session, UUID playerId, Player player, Player quitter) {
        try {
            returnPlayer(session, playerId, player, quitter);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not return a duel player to their saved location.", e);
            Location original = session.originalLocation(playerId);
            if (original != null && playerId != null) {
                pendingReturns.putIfAbsent(playerId, original);
            }
        }
    }

    private Player resolveParticipant(UUID playerId, Player quitter) {
        if (playerId == null) {
            return null;
        }
        if (quitter != null && quitter.getUniqueId().equals(playerId)) {
            return quitter;
        }
        return Bukkit.getPlayer(playerId);
    }

    private void returnPlayer(DuelSession session, UUID playerId, Player player, Player quitter) {
        Location original = session.originalLocation(playerId);
        if (original == null) {
            return;
        }
        boolean leaving = player == null || !player.isOnline() || player == quitter;
        if (!leaving) {
            player.closeInventory();
            if (player.isDead()) {
                player.spigot().respawn();
            }
            resetVitals(player);
            player.teleport(original);
            config.send(player, "duels.messages.returned");
        } else {
            pendingReturns.put(playerId, original);
        }
    }

    /** Controlled item drop: every stack lands at the location without death scatter. */
    private void dropItems(Location location, List<ItemStack> items) {
        if (location == null || location.getWorld() == null || items.isEmpty()) {
            return;
        }
        for (ItemStack stack : items) {
            Item dropped = location.getWorld().dropItem(location, stack);
            if (dropped != null) {
                dropped.setVelocity(new Vector(0.0, 0.0, 0.0));
                dropped.setPickupDelay(10);
            }
        }
    }

    // ------------------------------------------------------------------ disconnect and join safety

    /**
     * Keeps the camera locked while a results screen uses the spectator camera anchor: pressing
     * Shift (or any other un-spectate request) is cancelled until the screen ends or is removed.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStopSpectating(PlayerStopSpectatingEntityEvent event) {
        if (isCameraLocked(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** True while a results screen (duel or admin test) holds this player's camera lock. */
    private boolean isCameraLocked(UUID playerId) {
        DuelSession session = sessions.get(playerId);
        if (session != null && session.resultsScreen() != null
                && session.resultsScreen().isCameraLocked(playerId)) {
            return true;
        }
        DuelResultsScreen test = testScreens.get(playerId);
        return test != null && test.isCameraLocked(playerId);
    }

    /**
     * Disconnect handling: pending requests are removed, preparation is cancelled
     * safely, an active duel is forfeited to the remaining player (with the arena
     * restored, Keep Inventory drops applied and the winner returned home) and a
     * match in its victory delay is finished immediately.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        stopTestScreen(playerId);
        removePendingRequestsFor(playerId);
        DuelSession session = sessions.get(playerId);
        if (session == null || !session.isActive()) {
            return;
        }
        switch (session.state()) {
            case PREPARING -> cancelSession(session, playerId);
            case COUNTDOWN, FIGHTING, ROUND_PAUSE -> forfeitSession(session, player);
            case MATCH_END -> forceFinishOnQuit(session, player);
            default -> {
                // Already finished: nothing to clean up.
            }
        }
    }

    private void forfeitSession(DuelSession session, Player quitter) {
        if (!session.isActive() || session.isFinishing()) {
            return;
        }
        session.cancelTask();
        restoreSnapshotForced(session);
        UUID loserId = quitter.getUniqueId();
        UUID winnerId = session.other(loserId);
        session.setMatchResult(winnerId, loserId, session.spawnFor(loserId));
        session.setState(DuelState.MATCH_END);
        applyElo(session, winnerId, loserId);
        Player winner = Bukkit.getPlayer(winnerId);
        if (winner != null && winner.isOnline()) {
            TagResolver[] resolvers = roundResolvers(session, winnerId);
            showDuelTitle(winner, config.component("duels.messages.match-win-title", resolvers),
                    config.component("duels.messages.match-win-subtitle", resolvers));
            config.send(winner, "duels.messages.match-forfeit-win",
                    Placeholder.unparsed("player", quitter.getName()));
        }
        completeMatchFinish(session, quitter);
    }

    private void forceFinishOnQuit(DuelSession session, Player quitter) {
        if (!session.isActive() || session.isFinishing()) {
            return;
        }
        session.cancelTask();
        restoreSnapshotForced(session);
        completeMatchFinish(session, quitter);
    }

    private void restoreSnapshotForced(DuelSession session) {
        ArenaSnapshot snapshot = session.snapshot();
        if (snapshot == null) {
            return;
        }
        try {
            snapshot.restoreSync();
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not restore a duel arena after a disconnect.", e);
        }
    }

    private void removePendingRequestsFor(UUID playerId) {
        List<UUID> emptyTargets = new ArrayList<>();
        for (Map.Entry<UUID, List<DuelRequest>> entry : incomingRequests.entrySet()) {
            List<DuelRequest> requests = entry.getValue();
            requests.removeIf(request -> {
                if (request.challenger().equals(playerId)) {
                    notifyExpired(request, "request-expired-target", request.target(), request.challengerName());
                    return true;
                }
                if (request.target().equals(playerId)) {
                    notifyExpired(request, "request-expired", request.challenger(), request.targetName());
                    return true;
                }
                return false;
            });
            if (requests.isEmpty()) {
                emptyTargets.add(entry.getKey());
            }
        }
        for (UUID target : emptyTargets) {
            incomingRequests.remove(target);
        }
        requestCooldowns.remove(playerId);
        for (Map<UUID, Long> map : requestCooldowns.values()) {
            map.remove(playerId);
        }
        requestCooldowns.values().removeIf(Map::isEmpty);
    }

    /** Returns players who disconnected during a duel to their original location on their next join. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        Location original = pendingReturns.remove(playerId);
        if (original == null || original.getWorld() == null) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player online = Bukkit.getPlayer(playerId);
            if (online == null || !online.isOnline()) {
                return;
            }
            if (online.isDead()) {
                online.spigot().respawn();
            }
            resetVitals(online);
            online.teleport(original);
            config.send(online, "duels.messages.returned");
        });
    }

    // ------------------------------------------------------------------ preparation lock

    private boolean isPreparing(UUID playerId) {
        DuelSession session = sessions.get(playerId);
        return session != null && session.state() == DuelState.PREPARING;
    }

    /** Drops and pickups stay blocked during preparation and the 3-second intermission. */
    private boolean isInventoryLocked(UUID playerId) {
        DuelSession session = sessions.get(playerId);
        if (session == null) {
            return false;
        }
        DuelState state = session.state();
        return state == DuelState.PREPARING || state == DuelState.ROUND_PAUSE;
    }

    /**
     * Preparation inventory rules: players may click, drag and sort items inside their own
     * inventory view (hotbar and main storage), while every click in an external container and
     * every click outside the window (which would drop the carried stack) is cancelled.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !isPreparing(player.getUniqueId())) {
            return;
        }
        if (!isOwnInventoryView(event.getView())) {
            event.setCancelled(true);
            return;
        }
        if (event.getClickedInventory() == null) {
            event.setCancelled(true);
            return;
        }
        // Creative clicks (InventoryCreativeEvent) stay allowed inside the player's own inventory so
        // creative players can sort too; clicks outside the window are already cancelled above.
        ClickType click = event.getClick();
        if (click == ClickType.DROP || click == ClickType.CONTROL_DROP
                || click == ClickType.WINDOW_BORDER_LEFT || click == ClickType.WINDOW_BORDER_RIGHT) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !isPreparing(player.getUniqueId())) {
            return;
        }
        if (!isOwnInventoryView(event.getView())) {
            event.setCancelled(true);
        }
    }

    /**
     * The player's own inventory view (2x2 crafting grid and storage), never an external
     * container. Crafting tables, ender chests and anvils also have the viewing player as their
     * holder, so the view type must be the player's own inventory as well.
     */
    private static boolean isOwnInventoryView(InventoryView view) {
        if (view == null) {
            return false;
        }
        InventoryType type = view.getType();
        if (type != InventoryType.CRAFTING && type != InventoryType.PLAYER) {
            return false;
        }
        return view.getTopInventory().getHolder() instanceof Player;
    }

    /**
     * Blocks opening chests, crafting tables and other containers during preparation.
     * The duel menus themselves (menu, settings, read-only preview) stay openable.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player) || !isPreparing(player.getUniqueId())) {
            return;
        }
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof DuelGuiManager.ConfigHolder
                || holder instanceof DuelGuiManager.SettingsHolder
                || holder instanceof DuelGuiManager.PreviewHolder) {
            return;
        }
        InventoryType type = event.getInventory().getType();
        if ((type == InventoryType.CRAFTING || type == InventoryType.PLAYER) && holder instanceof Player) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedDrop(PlayerDropItemEvent event) {
        if (isInventoryLocked(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isInventoryLocked(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLockedConsume(PlayerItemConsumeEvent event) {
        if (isPreparing(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /**
     * Preparation cancels all interactions. Outside preparation, right-clicking
     * or stepping on blocks is denied when the building rule or arena protection
     * forbids it, while eating, drinking and charging items stay allowed during
     * the countdown.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (isPreparing(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            if (isArenaProtectedFrom(player, block.getLocation())) {
                event.setUseInteractedBlock(Event.Result.DENY);
            }
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (isArenaProtectedFrom(player, block.getLocation())) {
                event.setUseInteractedBlock(Event.Result.DENY);
            }
        }
    }

    // ------------------------------------------------------------------ arena protection

    /** Finds a running session whose arena region contains the location. */
    private DuelSession sessionForArenaAt(Location location) {
        if (location == null) {
            return null;
        }
        for (DuelSession session : sessionsByArena.values()) {
            if (session.isActive() && session.arena().contains(location)) {
                return session;
            }
        }
        return null;
    }

    /**
     * True when arena protection or the building rule blocks this player from
     * modifying or using the block at the location.
     */
    private boolean isArenaProtectedFrom(Player player, Location location) {
        DuelSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            return session.state() != DuelState.FIGHTING
                    || !session.settings().building()
                    || !session.arena().contains(location);
        }
        return sessionForArenaAt(location) != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaBlockBreak(BlockBreakEvent event) {
        if (isArenaProtectedFrom(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaBlockPlace(BlockPlaceEvent event) {
        if (isArenaProtectedFrom(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaBucketEmpty(PlayerBucketEmptyEvent event) {
        Block affected = event.getBlock();
        Block clicked = event.getBlockClicked();
        if (isArenaProtectedFrom(event.getPlayer(), affected.getLocation())
                || (clicked != null && isArenaProtectedFrom(event.getPlayer(), clicked.getLocation()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaBucketFill(PlayerBucketFillEvent event) {
        if (isArenaProtectedFrom(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    /**
     * Movement rules: during the countdown participants stay on their spawn
     * position (head rotation, eating, drinking and charging items still work);
     * non-participants cannot walk into a locked duel arena.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        DuelSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            if (session.state() == DuelState.COUNTDOWN) {
                Location anchor = session.anchor(player.getUniqueId());
                if (anchor != null && anchor.getWorld() != null && (to.getWorld() != anchor.getWorld()
                        || Math.abs(to.getX() - anchor.getX()) > 1.0E-4
                        || Math.abs(to.getY() - anchor.getY()) > 1.0E-4
                        || Math.abs(to.getZ() - anchor.getZ()) > 1.0E-4)) {
                    event.setTo(new Location(anchor.getWorld(), anchor.getX(), anchor.getY(), anchor.getZ(),
                            to.getYaw(), to.getPitch()));
                }
                return;
            }
            // Fighters stay inside their own arena for the whole active match.
            if (!session.isFinishing() && session.state() != DuelState.PREPARING && session.arena() != null
                    && !session.arena().contains(to)) {
                event.setTo(new Location(from.getWorld(), from.getX(), from.getY(), from.getZ(),
                        to.getYaw(), to.getPitch()));
            }
            return;
        }
        DuelSession arenaSession = sessionForArenaAt(to);
        if (arenaSession != null && !arenaSession.arena().contains(from)) {
            event.setTo(new Location(from.getWorld(), from.getX(), from.getY(), from.getZ(), to.getYaw(), to.getPitch()));
        }
    }

    /**
     * Building rule for explosions: blocks inside a locked arena only explode
     * during a fight when Building is ON for that duel.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(block -> explosionBlocked(block.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArenaBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(block -> explosionBlocked(block.getLocation()));
    }

    private boolean explosionBlocked(Location location) {
        DuelSession session = sessionForArenaAt(location);
        return session != null && (session.state() != DuelState.FIGHTING || !session.settings().building());
    }

    /**
     * Blocks non-participants from teleporting into a locked duel arena and keeps
     * participants inside their arena until the final cleanup teleports them home.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        DuelSession own = sessions.get(player.getUniqueId());
        if (own != null) {
            if (!own.isFinishing() && own.state() != DuelState.PREPARING && own.arena() != null
                    && !own.arena().contains(to)) {
                event.setCancelled(true);
            }
            return;
        }
        if (sessionForArenaAt(to) != null) {
            event.setCancelled(true);
        }
    }

    /** Blocks shop, bank, ender chest, vault and player vault commands during a duel. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDuelCommand(PlayerCommandPreprocessEvent event) {
        DuelSession session = sessions.get(event.getPlayer().getUniqueId());
        if (session == null) {
            return;
        }
        DuelState state = session.state();
        if (state != DuelState.PREPARING && state != DuelState.COUNTDOWN
                && state != DuelState.FIGHTING && state != DuelState.ROUND_PAUSE) {
            return;
        }
        String matched = blockedCommand(event.getMessage());
        if (matched != null) {
            event.setCancelled(true);
            config.send(event.getPlayer(), "duels.messages.command-blocked",
                    Placeholder.unparsed("command", matched));
        }
    }

    /**
     * Returns the blocked command text when the message matches a configured
     * command or one of its aliases, otherwise {@code null}.
     */
    private String blockedCommand(String rawMessage) {
        if (rawMessage == null) {
            return null;
        }
        String trimmed = rawMessage.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        String[] tokens = lower.split("\\s+");
        String root = stripNamespace(tokens[0]);
        Set<String> singleRoots = new HashSet<>();
        List<String[]> multiWord = new ArrayList<>();
        for (String entry : config.duelBlockedCommands()) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String normalized = entry.trim().toLowerCase(Locale.ROOT);
            while (normalized.startsWith("/")) {
                normalized = normalized.substring(1).trim();
            }
            if (normalized.isEmpty()) {
                continue;
            }
            String[] parts = normalized.split("\\s+");
            if (parts.length == 1) {
                String label = stripNamespace(parts[0]);
                singleRoots.add(label);
                addCommandAliases(singleRoots, label);
            } else {
                multiWord.add(parts);
            }
        }
        String display = "/" + trimmed;
        if (singleRoots.contains(root)) {
            return display;
        }
        for (String[] parts : multiWord) {
            if (tokens.length < parts.length) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < parts.length; i++) {
                String token = i == 0 ? root : tokens[i];
                if (!token.equals(stripNamespace(parts[i]))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return display;
            }
        }
        return null;
    }

    private static String stripNamespace(String token) {
        int colon = token.indexOf(':');
        return colon >= 0 ? token.substring(colon + 1) : token;
    }

    /** Adds a command's main name and registered aliases so alias commands are blocked too. */
    private void addCommandAliases(Set<String> roots, String label) {
        Command command = null;
        try {
            command = Bukkit.getServer().getCommandMap().getCommand(label);
        } catch (RuntimeException ignored) {
            // Command map not available; the configured label still blocks the main command.
        }
        if (command == null) {
            return;
        }
        roots.add(stripNamespace(command.getName().toLowerCase(Locale.ROOT)));
        for (String alias : command.getAliases()) {
            roots.add(stripNamespace(alias.toLowerCase(Locale.ROOT)));
        }
    }

    /** Random private token that is part of clickable duel commands. */
    String newToken() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xF, 16));
            builder.append(Character.forDigit(value & 0xF, 16));
        }
        return builder.toString();
    }
}

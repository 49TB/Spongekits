package net.spongekits.mine;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.mine.Mine.ResetMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Owns every mine: the selection wand, {@code mines.yml}, the reset timers and the batched
 * regeneration jobs.
 *
 * <p>Regeneration never places all blocks in one tick. The weighted random block palette is
 * generated asynchronously, then the blocks are written on the main thread in batches of
 * {@code mines.settings.blocks-per-tick} per tick with physics turned off
 * ({@code setBlockData(data, false)}), from the top layer down. Before a reset starts, every
 * player inside the mine is moved to the top of the mine.</p>
 */
public final class MineManager {

    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final long TICK_PERIOD_TICKS = 20L;
    private static final int FORMAT_VERSION = 1;
    private static final int COORDINATE_LIMIT = 30_000_000;

    private final Plugin plugin;
    private final PluginConfig config;
    private final Logger logger;
    private final Path file;
    private final Path tempFile;
    private final NamespacedKey wandKey;
    private final Map<String, Mine> mines = new ConcurrentHashMap<>();
    /** Per-mine permission nodes registered with Bukkit, mapped to the registered instance. */
    private final Map<String, Permission> registeredMinePermissions = new HashMap<>();
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, Long> permissionMessageAt = new HashMap<>();
    private boolean permissionFieldMissing;
    private BukkitTask tickerTask;

    public MineManager(Plugin plugin, PluginConfig config) {
        this.plugin = plugin;
        this.config = config;
        this.logger = plugin.getLogger();
        this.file = new File(plugin.getDataFolder(), "mines.yml").toPath();
        this.tempFile = file.resolveSibling(file.getFileName() + ".tmp");
        this.wandKey = new NamespacedKey(plugin, "sponge_mine_wand");
    }

    // ------------------------------------------------------------------ lifecycle

    /** Loads {@code mines.yml} and starts the one-second timer check. Call once on enable. */
    public void start() {
        Map<String, Mine> loaded = readMinesFile(true);
        mines.clear();
        if (loaded == null) {
            logger.warning("Starting with no mines.");
        } else {
            mines.putAll(loaded);
        }
        syncMinePermissions();
        restoreRuntimeState();
        if (permissionFieldMissing) {
            save();
        }
        scheduleTicker();
    }

    /**
     * Stops the timer, cancels running regeneration jobs and writes {@code mines.yml}.
     * Interrupted jobs keep their pending flag, so the next start finishes them.
     */
    public void shutdown() {
        if (tickerTask != null) {
            tickerTask.cancel();
            tickerTask = null;
        }
        for (Mine mine : mines.values()) {
            cancelJob(mine);
        }
        selections.clear();
        permissionMessageAt.clear();
        unregisterAllMinePermissions();
        if (!mines.isEmpty() || Files.exists(file)) {
            save();
        }
    }

    /**
     * Reads {@code mines.yml} again and restarts the timers and pending resets.
     *
     * @return {@code false} when {@code mines.yml} could not be read; the previous mines stay
     *         active in that case
     */
    public boolean reloadAll() {
        Map<String, Mine> loaded = readMinesFile(false);
        if (loaded == null) {
            return false;
        }
        for (Mine mine : mines.values()) {
            cancelJob(mine);
        }
        mines.clear();
        mines.putAll(loaded);
        syncMinePermissions();
        restoreRuntimeState();
        if (permissionFieldMissing) {
            save();
        }
        scheduleTicker();
        return true;
    }

    private void scheduleTicker() {
        if (tickerTask != null) {
            tickerTask.cancel();
            tickerTask = null;
        }
        try {
            tickerTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, TICK_PERIOD_TICKS);
        } catch (IllegalPluginAccessException e) {
            tickerTask = null;
        }
    }

    private void restoreRuntimeState() {
        long now = System.currentTimeMillis();
        for (Mine mine : mines.values()) {
            mine.setJob(null);
            mine.setFilled(!mine.composition().isEmpty());
            mine.setWorldMissingWarned(false);
            if (mine.timerSeconds() > 0L) {
                if (mine.nextResetAt() <= 0L) {
                    mine.setNextResetAt(now + mine.timerSeconds() * 1000L);
                }
            } else {
                mine.setNextResetAt(0L);
            }
        }
    }

    private void tick() {
        if (mines.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Mine mine : mines.values()) {
            if (mine.job() != null) {
                continue;
            }
            boolean due = mine.pendingReset()
                    || (mine.timerSeconds() > 0L && mine.nextResetAt() > 0L && now >= mine.nextResetAt());
            if (!due) {
                continue;
            }
            if (mine.composition().isEmpty()) {
                mine.setPendingReset(false);
                if (mine.timerSeconds() > 0L) {
                    mine.setNextResetAt(now + mine.timerSeconds() * 1000L);
                }
                save();
                if (!mine.isNoBlocksWarned()) {
                    mine.setNoBlocksWarned(true);
                    logger.warning("Mine '" + mine.name() + "' has no blocks set, so its reset was skipped. Use /sponge mine set "
                            + mine.name() + " <block> <percent> ...");
                }
                continue;
            }
            World world = Bukkit.getWorld(mine.worldName());
            if (world == null) {
                if (!mine.isWorldMissingWarned()) {
                    logger.warning("Mine '" + mine.name() + "' is in world '" + mine.worldName()
                            + "', which is not loaded. The reset waits until the world loads.");
                    mine.setWorldMissingWarned(true);
                }
                continue;
            }
            mine.setWorldMissingWarned(false);
            startReset(mine);
        }
    }

    // ------------------------------------------------------------------ mine management

    public Mine get(String rawName) {
        if (rawName == null) {
            return null;
        }
        return mines.get(rawName.trim().toLowerCase(Locale.ROOT));
    }

    public boolean exists(String name) {
        return get(name) != null;
    }

    /** All mines sorted by name. */
    public List<Mine> all() {
        List<Mine> list = new ArrayList<>(mines.values());
        list.sort(Comparator.comparing(Mine::name));
        return list;
    }

    /** Names of all mines, sorted. */
    public List<String> names() {
        List<String> names = new ArrayList<>();
        for (Mine mine : mines.values()) {
            names.add(mine.name());
        }
        names.sort(String::compareTo);
        return names;
    }

    public static boolean isValidName(String name) {
        return name != null && NAME_PATTERN.matcher(name).matches();
    }

    public static boolean isPlaceableBlock(Material material) {
        return material != null && material.isBlock() && material.isItem() && !material.isAir()
                && !material.name().startsWith("LEGACY_");
    }

    /** Saves a new mine region and writes {@code mines.yml}. */
    public boolean createMine(String name, String worldName, int x1, int y1, int z1, int x2, int y2, int z2) {
        String key = name.toLowerCase(Locale.ROOT);
        Mine mine = new Mine(key, worldName, x1, y1, z1, x2, y2, z2);
        if (mines.putIfAbsent(key, mine) != null) {
            return false;
        }
        syncMinePermissions();
        save();
        return true;
    }

    /**
     * Replaces the block composition and immediately starts the initial fill.
     *
     * @return {@code false} when the mine's world is not loaded; the composition is saved and
     *         the fill runs as soon as the world is available
     */
    public boolean setComposition(Mine mine, List<Mine.BlockWeight> blocks) {
        mine.setComposition(blocks);
        return startReset(mine);
    }

    /** Saves a new reset interval and restarts the countdown immediately. */
    public void setTimer(Mine mine, long seconds) {
        mine.setTimerSeconds(seconds);
        mine.setNextResetAt(System.currentTimeMillis() + seconds * 1000L);
        save();
    }

    /** Saves a new permission node for a mine. An empty node means every player may mine there. */
    public void setPermission(Mine mine, String permission) {
        mine.setPermission(permission);
        syncMinePermissions();
        save();
    }

    /** Saves or clears a per-mine {@code broadcast-reset} override ({@code null} uses config.yml). */
    public void setBroadcastReset(Mine mine, Boolean value) {
        mine.setBroadcastResetOverride(value);
        save();
    }

    /** Saves or clears a per-mine {@code reset-radius} override ({@code null} uses config.yml). */
    public void setResetRadius(Mine mine, Double radius) {
        mine.setResetRadiusOverride(radius);
        save();
    }

    /** Saves or clears a per-mine reset message override ({@code null} uses config.yml). */
    public void setResetMessage(Mine mine, ResetMessage message, String text) {
        mine.setResetMessageOverride(message, text);
        save();
    }

    /** Removes every broadcast override of a mine, so it uses the config.yml values again. */
    public void clearBroadcastOverrides(Mine mine) {
        mine.clearBroadcastOverrides();
        save();
    }

    /**
     * Returns the mine (sorted by name, first match) that contains the block and whose required
     * permission the player does not have, or {@code null} when the block is not inside a mine or
     * the player may mine there.
     */
    public Mine deniedMine(Player player, Block block) {
        if (player == null || block == null || mines.isEmpty()) {
            return null;
        }
        World world = block.getWorld();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        Mine denied = null;
        for (Mine mine : mines.values()) {
            if (mine.contains(world, x, y, z) && !mine.canMine(player)
                    && (denied == null || mine.name().compareTo(denied.name()) < 0)) {
                denied = mine;
            }
        }
        return denied;
    }

    /** Sends the configured no-permission message, rate-limited per player by the configured cooldown. */
    public void notifyPermissionDenied(Player player, Mine mine) {
        long now = System.currentTimeMillis();
        long cooldownMillis = config.minePermissionMessageCooldown() * 1000L;
        if (cooldownMillis > 0L) {
            Long last = permissionMessageAt.get(player.getUniqueId());
            if (last != null && now - last < cooldownMillis) {
                return;
            }
        }
        permissionMessageAt.put(player.getUniqueId(), now);
        config.send(player, "mines.no-permission",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("permission", mine.permissionText(config.minePermissionNone())),
                Placeholder.unparsed("player", player.getName()));
    }

    /** Clears the no-permission message cooldown of a player who left the server. */
    public void clearPermissionMessageCooldown(UUID playerId) {
        permissionMessageAt.remove(playerId);
    }

    /** Stops the timer and removes the mine from {@code mines.yml}. */
    public void deleteMine(Mine mine) {
        cancelJob(mine);
        mines.remove(mine.name(), mine);
        syncMinePermissions();
        save();
    }

    // ------------------------------------------------------------------ permissions

    /** Description of a per-mine permission node shown by permission plugins such as LuckPerms. */
    private static String minePermissionDescription(String mineName) {
        return "Allows mining in mine " + mineName;
    }

    /**
     * True for a node that can be registered as one permission. Wildcard nodes such as
     * {@code sponge.mine.*} grant other nodes and are declared in {@code plugin.yml} instead.
     */
    private static boolean isConcretePermissionNode(String permissionNode) {
        return permissionNode != null && !permissionNode.isEmpty() && permissionNode.indexOf('*') < 0;
    }

    /**
     * Registers a per-mine permission node with Bukkit's {@link PluginManager} when no plugin
     * has defined it yet, so permission plugins such as LuckPerms list it in tab completion.
     * Wildcard nodes are skipped. The new node is a child of {@link Mine#PERMISSION_ALL}.
     */
    private void registerMinePermission(String permissionNode, String mineName) {
        if (!isConcretePermissionNode(permissionNode) || registeredMinePermissions.containsKey(permissionNode)) {
            return;
        }
        PluginManager pluginManager = Bukkit.getPluginManager();
        if (pluginManager.getPermission(permissionNode) != null) {
            return;
        }
        Permission permission = new Permission(permissionNode, minePermissionDescription(mineName), PermissionDefault.FALSE);
        try {
            pluginManager.addPermission(permission);
        } catch (IllegalArgumentException e) {
            // Another plugin registered the same node in the meantime.
            return;
        }
        registeredMinePermissions.put(permissionNode, permission);
        Permission all = pluginManager.getPermission(Mine.PERMISSION_ALL);
        if (all != null) {
            permission.addParent(all, true);
        }
    }

    /** Removes a node that SpongeKits registered, so deleted mines leave no stale permissions. */
    private void unregisterMinePermission(String permissionNode) {
        Permission registered = registeredMinePermissions.remove(permissionNode);
        if (registered == null) {
            return;
        }
        PluginManager pluginManager = Bukkit.getPluginManager();
        if (pluginManager.getPermission(permissionNode) == registered) {
            pluginManager.removePermission(registered);
        }
        Permission all = pluginManager.getPermission(Mine.PERMISSION_ALL);
        if (all != null && all.getChildren().remove(permissionNode) != null) {
            all.recalculatePermissibles();
        }
    }

    private void unregisterAllMinePermissions() {
        for (String permissionNode : new ArrayList<>(registeredMinePermissions.keySet())) {
            unregisterMinePermission(permissionNode);
        }
    }

    /**
     * Makes the registered per-mine permissions match the permission nodes of the loaded mines:
     * nodes of new mines or changed nodes are registered, nodes that no mine uses any more are
     * removed, and the description of a shared node follows the first mine that uses it. Nodes
     * declared in {@code plugin.yml} or registered by other plugins are never removed.
     */
    private void syncMinePermissions() {
        Map<String, String> wanted = new LinkedHashMap<>();
        for (Mine mine : all()) {
            String node = mine.permission();
            if (isConcretePermissionNode(node)) {
                wanted.putIfAbsent(node, mine.name());
            }
        }
        for (String node : new ArrayList<>(registeredMinePermissions.keySet())) {
            String mineName = wanted.get(node);
            if (mineName == null
                    || !minePermissionDescription(mineName).equals(registeredMinePermissions.get(node).getDescription())) {
                unregisterMinePermission(node);
            }
        }
        for (Map.Entry<String, String> entry : wanted.entrySet()) {
            registerMinePermission(entry.getKey(), entry.getValue());
        }
    }

    /** Remaining seconds until the next reset, rounded up; 0 when no timer is set or it is due. */
    public long remainingSeconds(Mine mine) {
        if (mine.timerSeconds() <= 0L || mine.nextResetAt() <= 0L) {
            return 0L;
        }
        long remainingMillis = mine.nextResetAt() - System.currentTimeMillis();
        if (remainingMillis <= 0L) {
            return 0L;
        }
        return (remainingMillis + 999L) / 1000L;
    }

    // ------------------------------------------------------------------ reset logic

    /** Result of {@link #startResetDetailed(Mine)}: whether the reset started and how many players were moved. */
    public record ResetOutcome(boolean started, int movedPlayers) {
    }

    /** True when a reset of this mine sends a broadcast, using the mine override or config.yml. */
    public boolean effectiveBroadcastReset(Mine mine) {
        Boolean override = mine.broadcastResetOverride();
        return override != null ? override : config.mineBroadcastReset();
    }

    /** Broadcast radius of this mine, using the mine override or config.yml. {@code 0} is global. */
    public double effectiveResetRadius(Mine mine) {
        Double override = mine.resetRadiusOverride();
        double radius = override != null ? override : config.mineResetRadius();
        if (!Double.isFinite(radius) || radius <= 0.0) {
            return 0.0;
        }
        return Math.max(1.0, radius);
    }

    /** Text of a reset announcement, using the mine override when present and config.yml otherwise. */
    public String effectiveResetMessage(Mine mine, ResetMessage message) {
        String override = mine.resetMessageOverride(message);
        return override != null ? override : config.string(message.configPath());
    }

    /**
     * Starts a smooth, batched reset of a mine. Players inside the mine are moved to the top,
     * the reset is announced, the countdown restarts and blocks are placed over the next
     * ticks.
     *
     * @return {@code false} when the mine has no blocks or its world is not loaded
     */
    public boolean startReset(Mine mine) {
        return startResetDetailed(mine).started();
    }

    /**
     * Same as {@link #startReset(Mine)} and also reports how many players were moved out of
     * the mine, so callers can fill the {@code {players}} placeholder of their messages.
     */
    public ResetOutcome startResetDetailed(Mine mine) {
        List<Mine.BlockWeight> composition = mine.composition();
        if (composition.isEmpty()) {
            return new ResetOutcome(false, 0);
        }
        cancelJob(mine);
        long now = System.currentTimeMillis();
        if (mine.timerSeconds() > 0L) {
            mine.setNextResetAt(now + mine.timerSeconds() * 1000L);
        } else {
            mine.setNextResetAt(0L);
        }
        mine.setPendingReset(true);
        mine.markResetStarted();
        World world = Bukkit.getWorld(mine.worldName());
        if (world == null) {
            if (!mine.isWorldMissingWarned()) {
                logger.warning("Mine '" + mine.name() + "' is in world '" + mine.worldName()
                        + "', which is not loaded. The reset waits until the world loads.");
                mine.setWorldMissingWarned(true);
            }
            save();
            return new ResetOutcome(false, 0);
        }
        mine.setWorldMissingWarned(false);
        save();
        int moved = teleportPlayersOut(mine, world, true);
        broadcastReset(mine, moved);
        startJob(mine, world, composition);
        return new ResetOutcome(true, moved);
    }

    /** Resolvers for the message sent to the admin who started a reset manually. */
    public TagResolver[] resetMessageResolvers(Mine mine, int movedPlayers) {
        return resetResolvers(mine, movedPlayers, null, null);
    }

    private int teleportPlayersOut(Mine mine, World world, boolean notify) {
        if (!config.mineTeleportPlayers()) {
            return 0;
        }
        List<Player> inside = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            if (mine.contains(player.getLocation())) {
                inside.add(player);
            }
        }
        int total = inside.size();
        for (Player player : inside) {
            Location from = player.getLocation();
            double safeY = findSafeY(world, from.getBlockX(), mine.maxY() + 1, from.getBlockZ());
            Location target = new Location(world, from.getX(), safeY, from.getZ(), from.getYaw(), from.getPitch());
            player.teleport(target);
            if (notify) {
                sendResetActionbar(player, mine, total, target);
            }
        }
        return total;
    }

    /**
     * Returns the first safe standing height at or above {@code startY} (normally
     * {@code maxY + 1}) where the feet and head blocks are passable.
     */
    private static double findSafeY(World world, int x, int startY, int z) {
        int top = world.getMaxHeight() - 1;
        if (startY < world.getMinHeight()) {
            return world.getMinHeight();
        }
        if (startY > top) {
            return startY;
        }
        for (int y = startY; y <= top; y++) {
            if (isPassable(world, x, y, z) && isPassable(world, x, y + 1, z)) {
                return y;
            }
        }
        return startY;
    }

    private static boolean isPassable(World world, int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
            return true;
        }
        return world.getBlockAt(x, y, z).isPassable();
    }

    private void broadcastReset(Mine mine, int movedPlayers) {
        String text = effectiveResetMessage(mine, ResetMessage.BROADCAST);
        if (!effectiveBroadcastReset(mine) || text.isBlank()) {
            return;
        }
        TagResolver[] resolvers = resetResolvers(mine, movedPlayers, null, null);
        double radius = effectiveResetRadius(mine);
        World world = Bukkit.getWorld(mine.worldName());
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (radius > 0.0 && !isNearMine(mine, world, online, radius)) {
                continue;
            }
            online.sendMessage(config.prefixedText(text, resolvers));
        }
    }

    /** True when the player is inside the mine region or within {@code radius} blocks of it. */
    private static boolean isNearMine(Mine mine, World world, Player player, double radius) {
        if (world == null || !player.getWorld().equals(world)) {
            return false;
        }
        Location location = player.getLocation();
        double dx = Math.max(0.0, Math.max(mine.minX() - location.getX(), location.getX() - (mine.maxX() + 1.0)));
        double dy = Math.max(0.0, Math.max(mine.minY() - location.getY(), location.getY() - (mine.maxY() + 1.0)));
        double dz = Math.max(0.0, Math.max(mine.minZ() - location.getZ(), location.getZ() - (mine.maxZ() + 1.0)));
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    private void sendResetActionbar(Player player, Mine mine, int movedPlayers, Location target) {
        String text = effectiveResetMessage(mine, ResetMessage.ACTIONBAR);
        if (text.isBlank()) {
            return;
        }
        player.sendActionBar(config.componentText(text,
                resetResolvers(mine, movedPlayers, player, target)));
    }

    /** Placeholder names understood by mine messages. */
    public static final List<String> MESSAGE_PLACEHOLDERS = List.of(
            "mine", "world", "volume", "raw_volume", "blocks", "raw_blocks",
            "interval", "time", "seconds", "players", "top_y", "player", "x", "y", "z");

    /**
     * Resolvers that keep every mine placeholder as literal {@code {name}} text, used to show a
     * raw message template in chat without losing its placeholders.
     */
    public static TagResolver[] templateResolvers() {
        TagResolver[] resolvers = new TagResolver[MESSAGE_PLACEHOLDERS.size()];
        for (int i = 0; i < resolvers.length; i++) {
            String name = MESSAGE_PLACEHOLDERS.get(i);
            resolvers[i] = Placeholder.unparsed(name, "{" + name + "}");
        }
        return resolvers;
    }

    /**
     * Resolvers shared by mine messages: {mine}, {world}, {volume}, {raw_volume}, {blocks},
     * {raw_blocks}, {interval}, {time} and {seconds} (remaining time until the next reset).
     */
    public TagResolver[] statusResolvers(Mine mine) {
        int volume = mine.volume();
        boolean hasTimer = mine.timerSeconds() > 0L;
        long remaining = remainingSeconds(mine);
        return new TagResolver[]{
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("world", mine.worldName()),
                Placeholder.unparsed("volume", config.raw(volume)),
                Placeholder.unparsed("raw_volume", Integer.toString(volume)),
                Placeholder.unparsed("blocks", config.raw(volume)),
                Placeholder.unparsed("raw_blocks", Integer.toString(volume)),
                Placeholder.unparsed("interval", hasTimer ? config.formatMineInterval(mine.timerSeconds()) : config.mineNoTimer()),
                Placeholder.unparsed("time", hasTimer ? config.formatMineCountdown(remaining) : config.mineNoTimer()),
                Placeholder.unparsed("seconds", Long.toString(remaining))
        };
    }

    private TagResolver[] resetResolvers(Mine mine, int movedPlayers, Player player, Location target) {
        List<TagResolver> resolvers = new ArrayList<>(List.of(statusResolvers(mine)));
        resolvers.add(Placeholder.unparsed("players", Integer.toString(movedPlayers)));
        resolvers.add(Placeholder.unparsed("top_y", Integer.toString(mine.maxY() + 1)));
        if (player != null) {
            resolvers.add(Placeholder.unparsed("player", player.getName()));
            Location at = target == null ? player.getLocation() : target;
            resolvers.add(Placeholder.unparsed("x", Integer.toString(at.getBlockX())));
            resolvers.add(Placeholder.unparsed("y", Integer.toString(at.getBlockY())));
            resolvers.add(Placeholder.unparsed("z", Integer.toString(at.getBlockZ())));
        }
        return resolvers.toArray(TagResolver[]::new);
    }

    // ------------------------------------------------------------------ wand and selection

    /** Builds the tagged Mine Wand item from the current config. */
    public ItemStack createWand(Player player) {
        Material material = Material.matchMaterial(config.string("mines.wand.material", "WOODEN_HOE").trim());
        if (material == null || !material.isItem() || material.isAir()) {
            material = Material.WOODEN_HOE;
        }
        ItemStack wand = new ItemStack(material);
        TagResolver[] resolvers = {Placeholder.unparsed("player", player.getName())};
        wand.editMeta(meta -> {
            if (!config.string("mines.wand.name").isBlank()) {
                meta.displayName(config.itemComponent("mines.wand.name", resolvers));
            }
            if (!config.stringList("mines.wand.lore").isEmpty()) {
                meta.lore(config.itemLore("mines.wand.lore", resolvers));
            }
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.INTEGER, 1);
        });
        return wand;
    }

    /** Checks the persistent data tag {@code sponge_mine_wand}; normal hoes never match. */
    public boolean isWand(ItemStack item) {
        if (item == null || item.getType().isAir() || item.getAmount() <= 0 || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        Integer tag = meta.getPersistentDataContainer().get(wandKey, PersistentDataType.INTEGER);
        return tag != null && tag == 1;
    }

    /** Sets position 1 or 2 for a player and sends the configured selection message. */
    public void select(Player player, Block block, boolean first) {
        Location location = block.getLocation();
        UUID playerId = player.getUniqueId();
        Selection current = selections.getOrDefault(playerId, Selection.EMPTY);
        Selection updated = first ? new Selection(location, current.pos2()) : new Selection(current.pos1(), location);
        selections.put(playerId, updated);
        TagResolver[] base = {
                Placeholder.unparsed("x", Integer.toString(location.getBlockX())),
                Placeholder.unparsed("y", Integer.toString(location.getBlockY())),
                Placeholder.unparsed("z", Integer.toString(location.getBlockZ())),
                Placeholder.unparsed("world", location.getWorld() == null ? "" : location.getWorld().getName())
        };
        long volume = updated.volume();
        if (volume >= 0L) {
            TagResolver[] resolvers = Arrays.copyOf(base, base.length + 2);
            resolvers[base.length] = Placeholder.unparsed("volume", config.raw(volume));
            resolvers[base.length + 1] = Placeholder.unparsed("raw_volume", Long.toString(volume));
            config.send(player, first ? "mines.pos1-set" : "mines.pos2-set", resolvers);
        } else {
            config.send(player, first ? "mines.pos1-set-first" : "mines.pos2-set-first", base);
        }
    }

    public Selection selection(UUID playerId) {
        return selections.get(playerId);
    }

    public void clearSelection(UUID playerId) {
        selections.remove(playerId);
    }

    /** Counts a block removed from a mine by a player or an explosion. */
    public void recordBrokenBlock(Block block) {
        if (block == null || mines.isEmpty()) {
            return;
        }
        World world = block.getWorld();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        for (Mine mine : mines.values()) {
            if (mine.contains(world, x, y, z)) {
                mine.recordMinedBlock();
            }
        }
    }

    /** A player's two selected corner blocks, one or both may be {@code null}. */
    public static final class Selection {
        public static final Selection EMPTY = new Selection(null, null);

        private final Location pos1;
        private final Location pos2;

        public Selection(Location pos1, Location pos2) {
            this.pos1 = pos1;
            this.pos2 = pos2;
        }

        public Location pos1() {
            return pos1;
        }

        public Location pos2() {
            return pos2;
        }

        public boolean isComplete() {
            return pos1 != null && pos2 != null;
        }

        public boolean isSameWorld() {
            return isComplete() && pos1.getWorld() != null && pos1.getWorld().equals(pos2.getWorld());
        }

        /** Block volume of the selection, or -1 when both corners are not set in the same world. */
        public long volume() {
            if (!isSameWorld()) {
                return -1L;
            }
            long dx = Math.abs((long) pos2.getBlockX() - pos1.getBlockX()) + 1L;
            long dy = Math.abs((long) pos2.getBlockY() - pos1.getBlockY()) + 1L;
            long dz = Math.abs((long) pos2.getBlockZ() - pos1.getBlockZ()) + 1L;
            try {
                return Math.multiplyExact(Math.multiplyExact(dx, dy), dz);
            } catch (ArithmeticException e) {
                return Long.MAX_VALUE;
            }
        }
    }

    // ------------------------------------------------------------------ regeneration jobs

    private void startJob(Mine mine, World world, List<Mine.BlockWeight> composition) {
        int volume = mine.volume();
        BlockData[] palette = new BlockData[composition.size()];
        double[] cumulative = new double[composition.size()];
        double total = 0.0;
        for (int i = 0; i < composition.size(); i++) {
            Mine.BlockWeight weight = composition.get(i);
            palette[i] = weight.material().createBlockData();
            total += weight.percent();
            cumulative[i] = total;
        }
        if (palette.length == 0 || total <= 0.0) {
            return;
        }
        RegenJob job = new RegenJob(mine, world, volume, palette, cumulative, total);
        mine.setJob(job);
        try {
            job.prepareTask = plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> prepareJob(job));
        } catch (IllegalPluginAccessException e) {
            job.cancelled = true;
            mine.setJob(null);
        }
    }

    /** Runs on an async worker: fills the weighted random block array without touching the world. */
    private void prepareJob(RegenJob job) {
        if (job.cancelled) {
            return;
        }
        BlockData[] palette = job.palette;
        double[] cumulative = job.cumulative;
        double total = job.totalWeight;
        BlockData[] data = new BlockData[job.volume];
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int last = palette.length - 1;
        for (int i = 0; i < data.length; i++) {
            if ((i & 0xFFF) == 0 && job.cancelled) {
                return;
            }
            double pick = random.nextDouble(total);
            int index = Arrays.binarySearch(cumulative, pick);
            if (index < 0) {
                index = -index - 1;
            }
            if (index > last) {
                index = last;
            }
            data[i] = palette[index];
        }
        job.data = data;
        if (job.cancelled) {
            return;
        }
        try {
            plugin.getServer().getScheduler().runTask(plugin, () -> beginPlacing(job));
        } catch (IllegalPluginAccessException ignored) {
            // The plugin is disabling; shutdown() cancels the job.
        }
    }

    private void beginPlacing(RegenJob job) {
        if (job.cancelled || job.mine.job() != job || !plugin.isEnabled()) {
            return;
        }
        if (Bukkit.getWorld(job.mine.worldName()) != job.world) {
            job.cancelled = true;
            job.mine.setJob(null);
            return;
        }
        job.cursorX = job.mine.minX();
        job.cursorY = job.mine.maxY();
        job.cursorZ = job.mine.minZ();
        try {
            job.placeTask = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> placeTick(job), 1L, 1L);
        } catch (IllegalPluginAccessException e) {
            job.cancelled = true;
            job.mine.setJob(null);
        }
    }

    /** Places at most {@code mines.settings.blocks-per-tick} blocks with physics disabled. */
    private void placeTick(RegenJob job) {
        if (job.cancelled || job.mine.job() != job) {
            cancelTask(job.placeTask);
            job.placeTask = null;
            return;
        }
        Mine mine = job.mine;
        if (config.mineTeleportPlayers()) {
            // Players who walk back in while blocks are placed are moved out again.
            teleportPlayersOut(mine, job.world, false);
        }
        BlockData[] data = job.data;
        int batch = config.mineBlocksPerTick();
        int index = job.index;
        int x = job.cursorX;
        int y = job.cursorY;
        int z = job.cursorZ;
        int minX = mine.minX();
        int maxX = mine.maxX();
        int minZ = mine.minZ();
        int maxZ = mine.maxZ();
        int placedThisTick = 0;
        // Top layer first, so players moved to maxY + 1 get a floor as early as possible.
        while (placedThisTick < batch && index < job.volume) {
            job.world.getBlockAt(x, y, z).setBlockData(data[index], false);
            index++;
            placedThisTick++;
            if (++x > maxX) {
                x = minX;
                if (++z > maxZ) {
                    z = minZ;
                    y--;
                }
            }
        }
        job.index = index;
        job.cursorX = x;
        job.cursorY = y;
        job.cursorZ = z;
        job.placed.addAndGet(placedThisTick);
        if (index >= job.volume) {
            cancelTask(job.placeTask);
            job.placeTask = null;
            mine.setJob(null);
            mine.markFilled();
            mine.setPendingReset(false);
            long now = System.currentTimeMillis();
            if (mine.timerSeconds() > 0L && mine.nextResetAt() <= now) {
                mine.setNextResetAt(now + mine.timerSeconds() * 1000L);
            }
            save();
            logger.info("Mine '" + mine.name() + "' regenerated " + job.volume + " blocks.");
        }
    }

    private void cancelJob(Mine mine) {
        RegenJob job = mine.job();
        if (job == null) {
            return;
        }
        job.cancelled = true;
        cancelTask(job.prepareTask);
        cancelTask(job.placeTask);
        job.prepareTask = null;
        job.placeTask = null;
        mine.setJob(null);
    }

    private static void cancelTask(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    /** State of one regeneration job. Only the cursor and index are touched on the main thread. */
    static final class RegenJob {
        final Mine mine;
        final World world;
        final int volume;
        final BlockData[] palette;
        final double[] cumulative;
        final double totalWeight;
        final AtomicInteger placed = new AtomicInteger();
        volatile BlockData[] data;
        volatile boolean cancelled;
        BukkitTask prepareTask;
        BukkitTask placeTask;
        int index;
        int cursorX;
        int cursorY;
        int cursorZ;

        RegenJob(Mine mine, World world, int volume, BlockData[] palette, double[] cumulative, double totalWeight) {
            this.mine = mine;
            this.world = world;
            this.volume = volume;
            this.palette = palette;
            this.cumulative = cumulative;
            this.totalWeight = totalWeight;
        }

        int placedBlocks() {
            return placed.get();
        }
    }

    // ------------------------------------------------------------------ persistence

    private Map<String, Mine> readMinesFile(boolean quarantineOnError) {
        Map<String, Mine> loaded = new LinkedHashMap<>();
        permissionFieldMissing = false;
        if (!Files.exists(file)) {
            return loaded;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            quarantineFile(e, quarantineOnError);
            return null;
        }
        int version = yaml.getInt("version", FORMAT_VERSION);
        if (version > FORMAT_VERSION) {
            logger.warning("mines.yml has format version " + version + ", which is newer than this SpongeKits version understands ("
                    + FORMAT_VERSION + "). Loading it anyway.");
        }
        ConfigurationSection root = yaml.getConfigurationSection("mines");
        if (root == null) {
            if (yaml.contains("mines")) {
                logger.warning("The 'mines' key in mines.yml is not a section, so no mines were loaded.");
            }
            return loaded;
        }
        for (String rawKey : root.getKeys(false)) {
            String name = rawKey.toLowerCase(Locale.ROOT);
            if (!isValidName(name) || loaded.containsKey(name)) {
                logger.warning("Skipping invalid or duplicate mine name '" + rawKey + "' in mines.yml.");
                continue;
            }
            ConfigurationSection section = root.getConfigurationSection(rawKey);
            if (section == null) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because it is not a section.");
                continue;
            }
            String world = section.getString("world", "");
            if (world == null || world.isBlank()) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because its world is missing.");
                continue;
            }
            if (!section.isInt("min-x") || !section.isInt("min-y") || !section.isInt("min-z")
                    || !section.isInt("max-x") || !section.isInt("max-y") || !section.isInt("max-z")) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because its coordinates are missing or not whole numbers.");
                continue;
            }
            Mine mine = new Mine(name, world,
                    section.getInt("min-x"), section.getInt("min-y"), section.getInt("min-z"),
                    section.getInt("max-x"), section.getInt("max-y"), section.getInt("max-z"));
            if (Math.abs((long) mine.minX()) > COORDINATE_LIMIT || Math.abs((long) mine.maxX()) > COORDINATE_LIMIT
                    || Math.abs((long) mine.minZ()) > COORDINATE_LIMIT || Math.abs((long) mine.maxZ()) > COORDINATE_LIMIT) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because its X or Z coordinates are outside the world limit.");
                continue;
            }
            World loadedWorld = Bukkit.getWorld(world);
            if (loadedWorld != null && (mine.minY() < loadedWorld.getMinHeight() || mine.maxY() >= loadedWorld.getMaxHeight())) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because its Y range is outside the height of world '"
                        + world + "'.");
                continue;
            }
            long volume = mine.volume();
            if (volume <= 0L || volume > Mine.MAX_VOLUME_LIMIT) {
                logger.warning("Skipping mine '" + rawKey + "' in mines.yml because its volume is outside the allowed range.");
                continue;
            }
            long timer = section.getLong("timer-seconds", 0L);
            if (timer < 0L) {
                timer = 0L;
            } else if (timer > MineTime.MAX_INTERVAL_SECONDS) {
                timer = MineTime.MAX_INTERVAL_SECONDS;
            }
            mine.setTimerSeconds(timer);
            mine.setNextResetAt(section.getLong("next-reset-at", 0L));
            mine.setPendingReset(section.getBoolean("pending-reset", false));
            List<Mine.BlockWeight> blocks = new ArrayList<>();
            for (Map<?, ?> entry : section.getMapList("blocks")) {
                Object materialValue = entry.get("material");
                Object percentValue = entry.get("percent");
                if (materialValue == null || !(percentValue instanceof Number number)) {
                    logger.warning("Skipping a block entry of mine '" + name + "' in mines.yml because it is incomplete.");
                    continue;
                }
                Material material = Material.matchMaterial(String.valueOf(materialValue).trim());
                if (!isPlaceableBlock(material)) {
                    logger.warning("Skipping unknown or non-placeable block '" + materialValue + "' in mine '" + name + "'.");
                    continue;
                }
                double percent = number.doubleValue();
                if (!Double.isFinite(percent) || percent <= 0.0) {
                    logger.warning("Skipping block '" + materialValue + "' in mine '" + name + "' because its percent is not positive.");
                    continue;
                }
                blocks.add(new Mine.BlockWeight(material, percent));
            }
            mine.setComposition(blocks);
            mine.setFilled(!blocks.isEmpty());
            if (section.contains("permission")) {
                Object rawPermission = section.get("permission");
                if (!(rawPermission instanceof String text) || !mine.setPermission(text)) {
                    logger.warning("Mine '" + rawKey + "' in mines.yml has an invalid permission, so its default node '"
                            + mine.permission() + "' is used.");
                    permissionFieldMissing = true;
                }
            } else {
                permissionFieldMissing = true;
            }
            readBroadcastOverrides(mine, section, rawKey);
            loaded.put(name, mine);
        }
        return loaded;
    }

    private void readBroadcastOverrides(Mine mine, ConfigurationSection section, String rawKey) {
        if (section.contains("broadcast-reset")) {
            Object raw = section.get("broadcast-reset");
            if (raw instanceof Boolean value) {
                mine.setBroadcastResetOverride(value);
            } else {
                logger.warning("Mine '" + rawKey + "' in mines.yml has an invalid broadcast-reset override (use true or false), so the config.yml value is used.");
            }
        }
        if (section.contains("reset-radius")) {
            Object raw = section.get("reset-radius");
            if (raw instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 0.0) {
                mine.setResetRadiusOverride(number.doubleValue());
            } else {
                logger.warning("Mine '" + rawKey + "' in mines.yml has an invalid reset-radius override (use 0 or a positive number of blocks), so the config.yml value is used.");
            }
        }
        for (ResetMessage message : ResetMessage.values()) {
            if (!section.contains(message.key())) {
                continue;
            }
            Object raw = section.get(message.key());
            if (raw instanceof String text) {
                mine.setResetMessageOverride(message, text);
            } else {
                logger.warning("Mine '" + rawKey + "' in mines.yml has an invalid " + message.key()
                        + " override (expected text), so the config.yml value is used.");
            }
        }
    }

    private void save() {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("version", FORMAT_VERSION);
            List<Mine> sorted = all();
            for (Mine mine : sorted) {
                String path = "mines." + mine.name() + ".";
                yaml.set(path + "world", mine.worldName());
                yaml.set(path + "permission", mine.permission());
                if (mine.broadcastResetOverride() != null) {
                    yaml.set(path + "broadcast-reset", mine.broadcastResetOverride());
                }
                if (mine.resetRadiusOverride() != null) {
                    yaml.set(path + "reset-radius", mine.resetRadiusOverride());
                }
                for (ResetMessage message : ResetMessage.values()) {
                    String override = mine.resetMessageOverride(message);
                    if (override != null) {
                        yaml.set(path + message.key(), override);
                    }
                }
                yaml.set(path + "min-x", mine.minX());
                yaml.set(path + "min-y", mine.minY());
                yaml.set(path + "min-z", mine.minZ());
                yaml.set(path + "max-x", mine.maxX());
                yaml.set(path + "max-y", mine.maxY());
                yaml.set(path + "max-z", mine.maxZ());
                yaml.set(path + "timer-seconds", mine.timerSeconds());
                yaml.set(path + "next-reset-at", mine.nextResetAt());
                yaml.set(path + "pending-reset", mine.pendingReset());
                List<Map<String, Object>> blocks = new ArrayList<>();
                for (Mine.BlockWeight weight : mine.composition()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("material", weight.material().name());
                    entry.put("percent", weight.percent());
                    blocks.add(entry);
                }
                yaml.set(path + "blocks", blocks);
            }
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            yaml.save(tempFile.toFile());
            try {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not save mines.yml", e);
        }
    }

    private void quarantineFile(Exception cause, boolean startup) {
        Path backup = file.resolveSibling(file.getFileName() + ".corrupt-" + Instant.now().toEpochMilli());
        String nextStep = startup ? "Starting with no mines." : "The previous mines stay active.";
        try {
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            logger.log(Level.SEVERE, "Could not read mines.yml. The file was moved to " + backup.getFileName()
                    + ". " + nextStep, cause);
        } catch (IOException moveError) {
            logger.log(Level.SEVERE, "Could not read mines.yml and could not move it aside. " + nextStep, cause);
        }
    }
}

package net.spongekits.hologram;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.stats.StatEntry;
import net.spongekits.stats.StatType;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Manages persistent leaderboard holograms.
 *
 * <p>{@code holograms.yml} is the single source of truth for placed holograms. Every online
 * player gets a private, non-persistent {@link TextDisplay} for each hologram in their world.
 * The display is hidden from everyone by default and shown only to its owner with
 * {@link Player#showEntity(Plugin, Entity)}, so every viewer reads the same top list with
 * their own personal stat line at the bottom. Displays are spawned again whenever their chunk
 * loads, so chunk unloads and server restarts never duplicate or lose a hologram.</p>
 */
public final class HologramManager implements Listener {

    private static final int FORMAT_VERSION = 1;
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final double WORLD_COORDINATE_LIMIT = 30_000_000.0;
    private static final Color TRANSPARENT = Color.fromARGB(0, 0, 0, 0);
    private static final String[] DEFAULT_RANK_SYMBOLS = {
            "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩"
    };

    private final Plugin plugin;
    private final EconomyManager economy;
    private final PluginConfig config;
    private final Logger logger;
    private final Path file;
    private final Path tempFile;
    private final NamespacedKey keyHologramId;
    private final NamespacedKey keyViewer;
    /** All placed holograms in file order, keyed by lowercase ID. */
    private final Map<String, LeaderboardHologram> holograms = new LinkedHashMap<>();
    /** Live viewer displays per hologram ID and viewer UUID. */
    private final Map<String, Map<UUID, TextDisplay>> views = new HashMap<>();
    private BukkitTask refreshTask;

    public HologramManager(Plugin plugin, EconomyManager economy, PluginConfig config) {
        this.plugin = plugin;
        this.economy = economy;
        this.config = config;
        this.logger = plugin.getLogger();
        this.file = new File(plugin.getDataFolder(), "holograms.yml").toPath();
        this.tempFile = file.resolveSibling(file.getFileName() + ".tmp");
        this.keyHologramId = new NamespacedKey(plugin, "leaderboard_hologram_id");
        this.keyViewer = new NamespacedKey(plugin, "leaderboard_hologram_viewer");
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Loads {@code holograms.yml}, removes leftover displays, shows every hologram to online
     * players and starts the periodic refresh task. Call once on plugin enable.
     */
    public void start() {
        if (!loadFromDisk(true)) {
            logger.warning("Starting with no leaderboard holograms.");
        }
        removeStaleDisplays();
        for (LeaderboardHologram hologram : holograms.values()) {
            syncViews(hologram);
        }
        rescheduleRefreshTask();
    }

    /**
     * Stops the refresh task and removes every managed text display. Called on plugin disable.
     */
    public void shutdown() {
        cancelRefreshTask();
        for (String id : new ArrayList<>(views.keySet())) {
            discardViews(id);
        }
    }

    /**
     * Reloads {@code holograms.yml} and the hologram settings, then rebuilds every display.
     *
     * @return {@code false} when {@code holograms.yml} could not be read; the previous
     *         holograms stay active in that case
     */
    public boolean reloadAll() {
        boolean loaded = loadFromDisk(false);
        for (String id : new ArrayList<>(views.keySet())) {
            discardViews(id);
        }
        rescheduleRefreshTask();
        for (LeaderboardHologram hologram : holograms.values()) {
            syncViews(hologram);
        }
        return loaded;
    }

    // ------------------------------------------------------------------ hologram management

    /** Immutable snapshot of all placed holograms, in file order. */
    public List<LeaderboardHologram> all() {
        return List.copyOf(holograms.values());
    }

    /** Finds a hologram by ID, ignoring case and surrounding spaces. */
    public Optional<LeaderboardHologram> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(holograms.get(normalizeId(id)));
    }

    /** Returns whether an ID can be used: 1 to 32 letters, numbers, underscores or dashes. */
    public boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(normalizeId(id)).matches();
    }

    /** Lowercases and trims a hologram ID. */
    public static String normalizeId(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    /** Returns the first free automatic ID for a stat, for example {@code kills_1}. */
    public String nextId(StatType stat) {
        for (int number = 1; number <= 10_000; number++) {
            String candidate = stat.key() + "_" + number;
            if (!holograms.containsKey(candidate)) {
                return candidate;
            }
        }
        return stat.key() + "_" + (holograms.size() + 1);
    }

    /**
     * Creates a hologram at a location, saves it and shows it to online players.
     *
     * @param id a valid ID that is not in use yet
     * @param location the exact position; its yaw and pitch are saved
     * @param scale the display scale
     */
    public LeaderboardHologram add(StatType stat, String id, Location location, double scale) {
        LeaderboardHologram hologram = new LeaderboardHologram(id, stat, location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch(), scale);
        holograms.put(id, hologram);
        save();
        syncViews(hologram);
        return hologram;
    }

    /** Moves a hologram to a full location (position and rotation). */
    public void move(LeaderboardHologram hologram, Location location) {
        hologram.moveTo(location.getWorld().getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
        relocate(hologram);
    }

    /** Moves a hologram to new coordinates in its current world, keeping its rotation. */
    public void move(LeaderboardHologram hologram, double x, double y, double z) {
        hologram.moveTo(hologram.worldName(), x, y, z, hologram.yaw(), hologram.pitch());
        relocate(hologram);
    }

    private void relocate(LeaderboardHologram hologram) {
        discardViews(hologram.id());
        save();
        syncViews(hologram);
    }

    /** Changes the scale of a hologram and updates its live displays. */
    public void setScale(LeaderboardHologram hologram, double scale) {
        hologram.setScale(scale);
        Map<UUID, TextDisplay> byViewer = views.get(hologram.id());
        if (byViewer != null) {
            for (TextDisplay display : byViewer.values()) {
                if (display.isValid()) {
                    applyScale(display, scale);
                }
            }
        }
        save();
        syncViews(hologram);
    }

    /**
     * Removes a hologram, its displays and its entry in {@code holograms.yml}.
     *
     * @return {@code true} when a hologram with that ID existed
     */
    public boolean remove(String id) {
        LeaderboardHologram removed = holograms.remove(normalizeId(id));
        if (removed == null) {
            return false;
        }
        discardViews(removed.id());
        save();
        return true;
    }

    // ------------------------------------------------------------------ persistence

    private boolean loadFromDisk(boolean quarantineOnError) {
        if (!Files.exists(file)) {
            holograms.clear();
            return true;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            logger.log(Level.SEVERE, "Could not read holograms.yml."
                    + (quarantineOnError ? " The file was moved aside." : " Keeping the current holograms."), e);
            if (quarantineOnError) {
                quarantineFile(e);
            }
            return false;
        }
        int version = yaml.getInt("version", FORMAT_VERSION);
        if (version > FORMAT_VERSION) {
            logger.warning("holograms.yml uses format version " + version + ", which is newer than this plugin supports (" + FORMAT_VERSION + "). Loading it anyway.");
        }

        Map<String, LeaderboardHologram> loaded = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("holograms");
        if (section != null) {
            double minScale = config.hologramMinScale();
            double maxScale = config.hologramMaxScale();
            for (String rawId : section.getKeys(false)) {
                String id = normalizeId(rawId);
                if (!ID_PATTERN.matcher(id).matches()) {
                    logger.warning("Skipping hologram with an invalid ID: " + rawId);
                    continue;
                }
                if (loaded.containsKey(id)) {
                    logger.warning("Skipping duplicate hologram ID: " + rawId);
                    continue;
                }
                String path = rawId + ".";
                String rawStat = section.getString(path + "stat");
                Optional<StatType> stat = StatType.fromKey(rawStat);
                if (stat.isEmpty()) {
                    logger.warning("Skipping hologram " + rawId + ": unknown stat '" + rawStat + "'.");
                    continue;
                }
                String worldName = section.getString(path + "world", "");
                if (worldName == null || worldName.isBlank()) {
                    logger.warning("Skipping hologram " + rawId + ": world is missing.");
                    continue;
                }
                if (!section.contains(path + "x") || !section.contains(path + "y") || !section.contains(path + "z")) {
                    logger.warning("Skipping hologram " + rawId + ": x, y and z are required.");
                    continue;
                }
                Double x = readNumber(section, path + "x");
                Double y = readNumber(section, path + "y");
                Double z = readNumber(section, path + "z");
                Double yaw = section.contains(path + "yaw") ? readNumber(section, path + "yaw") : Double.valueOf(0.0);
                Double pitch = section.contains(path + "pitch") ? readNumber(section, path + "pitch") : Double.valueOf(0.0);
                Double scale = section.contains(path + "scale") ? readNumber(section, path + "scale") : Double.valueOf(1.0);
                if (x == null || y == null || z == null || yaw == null || pitch == null || scale == null
                        || !isWithinWorld(x) || !isWithinWorld(y) || !isWithinWorld(z)
                        || !Float.isFinite(yaw.floatValue()) || !Float.isFinite(pitch.floatValue())
                        || !Float.isFinite(scale.floatValue())) {
                    logger.warning("Skipping hologram " + rawId + ": position or scale is not a valid number.");
                    continue;
                }
                double clampedScale = Math.max(minScale, Math.min(maxScale, scale));
                loaded.put(id, new LeaderboardHologram(id, stat.get(), worldName, x, y, z,
                        yaw.floatValue(), pitch.floatValue(), clampedScale));
            }
        }
        holograms.clear();
        holograms.putAll(loaded);
        return true;
    }

    private static boolean isWithinWorld(double value) {
        return Double.isFinite(value) && Math.abs(value) <= WORLD_COORDINATE_LIMIT;
    }

    /**
     * Reads a YAML value that must be a real number. Returns {@code null} when the value is
     * missing, not a number (for example a hand-edited string) or not finite.
     */
    private static Double readNumber(ConfigurationSection section, String path) {
        Object raw = section.get(path);
        if (!(raw instanceof Number number)) {
            return null;
        }
        double value = number.doubleValue();
        return Double.isFinite(value) ? value : null;
    }

    private void quarantineFile(Exception cause) {
        Path backup = file.resolveSibling(file.getFileName() + ".corrupt-" + Instant.now().toEpochMilli());
        try {
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            logger.log(Level.SEVERE, "Could not read holograms.yml. The file was moved to " + backup.getFileName() + ".", cause);
        } catch (IOException moveError) {
            logger.log(Level.SEVERE, "Could not read holograms.yml and could not move it aside.", cause);
            logger.log(Level.SEVERE, "Failed to move holograms.yml aside.", moveError);
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of(
                "SpongeKits leaderboard holograms. Manage them in game with /sponge leaderboard hologram ..."));
        yaml.set("version", FORMAT_VERSION);
        for (LeaderboardHologram hologram : holograms.values()) {
            String path = "holograms." + hologram.id() + ".";
            yaml.set(path + "stat", hologram.stat().key());
            yaml.set(path + "world", hologram.worldName());
            yaml.set(path + "x", hologram.x());
            yaml.set(path + "y", hologram.y());
            yaml.set(path + "z", hologram.z());
            yaml.set(path + "yaw", (double) hologram.yaw());
            yaml.set(path + "pitch", (double) hologram.pitch());
            yaml.set(path + "scale", hologram.scale());
        }
        try {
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
            logger.log(Level.SEVERE, "Could not save holograms.yml", e);
        }
    }

    // ------------------------------------------------------------------ refresh task

    private void rescheduleRefreshTask() {
        cancelRefreshTask();
        long ticks = config.hologramUpdateIntervalSeconds() * 20L;
        refreshTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshAllViews, ticks, ticks);
    }

    private void cancelRefreshTask() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
    }

    /**
     * Creates missing viewer displays and rewrites every display with the latest top list and
     * the viewer's own stat value. Runs on the configured update interval.
     */
    private void refreshAllViews() {
        if (holograms.isEmpty()) {
            return;
        }
        EnumMap<StatType, List<StatEntry>> boards = new EnumMap<>(StatType.class);
        for (LeaderboardHologram hologram : holograms.values()) {
            syncViews(hologram);
            Map<UUID, TextDisplay> byViewer = views.get(hologram.id());
            if (byViewer == null || byViewer.isEmpty()) {
                continue;
            }
            List<StatEntry> entries = boards.computeIfAbsent(hologram.stat(), economy::getLeaderboard);
            for (Map.Entry<UUID, TextDisplay> entry : byViewer.entrySet()) {
                Player viewer = Bukkit.getPlayer(entry.getKey());
                TextDisplay display = entry.getValue();
                if (viewer == null || !display.isValid()) {
                    continue;
                }
                display.text(renderText(hologram, viewer, entries));
            }
        }
    }

    // ------------------------------------------------------------------ viewer displays

    /** Resolves a stored world name, ignoring case when the world is loaded. */
    private static World findWorld(String worldName) {
        World world = Bukkit.getWorld(worldName);
        if (world != null) {
            return world;
        }
        for (World loaded : Bukkit.getWorlds()) {
            if (loaded.getName().equalsIgnoreCase(worldName)) {
                return loaded;
            }
        }
        return null;
    }

    private void syncViews(LeaderboardHologram hologram) {
        World world = findWorld(hologram.worldName());
        if (world == null || !world.isChunkLoaded(hologram.chunkX(), hologram.chunkZ())) {
            discardViews(hologram.id());
            return;
        }
        Map<UUID, TextDisplay> byViewer = views.computeIfAbsent(hologram.id(), key -> new HashMap<>());
        byViewer.entrySet().removeIf(entry -> {
            Player viewer = Bukkit.getPlayer(entry.getKey());
            TextDisplay display = entry.getValue();
            if (viewer == null || !viewer.isOnline() || !viewer.getWorld().equals(world) || !display.isValid()) {
                removeEntity(display);
                return true;
            }
            return false;
        });
        for (Player viewer : world.getPlayers()) {
            if (!byViewer.containsKey(viewer.getUniqueId())) {
                TextDisplay display = spawnView(hologram, viewer, world);
                if (display != null) {
                    byViewer.put(viewer.getUniqueId(), display);
                }
            }
        }
    }

    private TextDisplay spawnView(LeaderboardHologram hologram, Player viewer, World world) {
        Location location = hologram.location(world);
        List<StatEntry> entries = economy.getLeaderboard(hologram.stat());
        Component text = renderText(hologram, viewer, entries);
        Display.Billboard billboard = config.hologramBillboard();
        boolean shadow = config.hologramShadow();
        boolean seeThrough = config.hologramSeeThrough();
        int lineWidth = config.hologramLineWidth();
        double scale = hologram.scale();
        try {
            TextDisplay display = world.spawn(location, TextDisplay.class, false, entity -> {
                entity.setPersistent(false);
                entity.setVisibleByDefault(false);
                entity.text(text);
                entity.setBillboard(billboard);
                entity.setAlignment(TextDisplay.TextAlignment.CENTER);
                entity.setShadowed(shadow);
                entity.setSeeThrough(seeThrough);
                entity.setDefaultBackground(false);
                entity.setBackgroundColor(TRANSPARENT);
                entity.setLineWidth(lineWidth);
                applyScale(entity, scale);
                PersistentDataContainer data = entity.getPersistentDataContainer();
                data.set(keyHologramId, PersistentDataType.STRING, hologram.id());
                data.set(keyViewer, PersistentDataType.STRING, viewer.getUniqueId().toString());
            });
            if (display == null) {
                return null;
            }
            viewer.showEntity(plugin, display);
            return display;
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "Could not spawn the display for hologram " + hologram.id()
                    + " in world " + world.getName(), e);
            return null;
        }
    }

    private static void applyScale(TextDisplay display, double scale) {
        float value = (float) scale;
        display.setTransformation(new Transformation(
                new Vector3f(0.0f, 0.0f, 0.0f),
                new Quaternionf(),
                new Vector3f(value, value, value),
                new Quaternionf()));
    }

    private Component renderText(LeaderboardHologram hologram, Player viewer, List<StatEntry> entries) {
        StatType stat = hologram.stat();
        TagResolver[] base = config.statResolvers(stat);
        long viewerValue = economy.getStat(viewer.getUniqueId(), stat);
        TagResolver[] viewerResolvers = merge(base,
                Placeholder.unparsed("viewer", viewer.getName()),
                Placeholder.unparsed("player", viewer.getName()),
                Placeholder.unparsed("value", config.formatStat(stat, viewerValue)),
                Placeholder.unparsed("raw_value", config.rawStat(stat, viewerValue)));

        List<Component> lines = new ArrayList<>();
        lines.add(config.component("leaderboard-stats." + stat.key() + ".hologram-title", base));
        lines.add(config.component("leaderboard-hologram.subtitle", base));
        lines.add(Component.empty());

        int topEntries = config.hologramTopEntries();
        List<String> symbols = config.stringList("leaderboard-hologram.rank-symbols");
        String unknown = config.string("leaderboard-gui.unknown-player", "Unknown");
        for (int index = 0; index < topEntries; index++) {
            String symbol = rankSymbol(symbols, index);
            TagResolver[] entryResolvers = merge(base,
                    Placeholder.component("rank_symbol", Text.parse(symbol)),
                    Placeholder.unparsed("rank", Integer.toString(index + 1)));
            if (index < entries.size()) {
                StatEntry entry = entries.get(index);
                String name = entry.name().isEmpty() ? unknown : entry.name();
                TagResolver[] resolvers = merge(entryResolvers,
                        Placeholder.unparsed("player", name),
                        Placeholder.unparsed("value", config.formatStat(stat, entry.value())),
                        Placeholder.unparsed("raw_value", config.rawStat(stat, entry.value())));
                lines.add(config.component("leaderboard-hologram.entry-format", resolvers));
            } else {
                lines.add(config.component("leaderboard-hologram.empty-entry-format", entryResolvers));
            }
        }

        lines.add(Component.empty());
        String perStatLine = config.string("leaderboard-stats." + stat.key() + ".hologram-your-line");
        if (perStatLine.isBlank()) {
            lines.add(config.component("leaderboard-hologram.your-line-format", viewerResolvers));
        } else {
            lines.add(Text.parse(perStatLine, viewerResolvers));
        }

        Component result = Component.empty();
        for (int index = 0; index < lines.size(); index++) {
            if (index > 0) {
                result = result.append(Component.newline());
            }
            result = result.append(lines.get(index));
        }
        return result;
    }

    private static String rankSymbol(List<String> configured, int index) {
        if (index < configured.size() && !configured.get(index).isEmpty()) {
            return configured.get(index);
        }
        if (index < DEFAULT_RANK_SYMBOLS.length) {
            return DEFAULT_RANK_SYMBOLS[index];
        }
        return Integer.toString(index + 1);
    }

    private static TagResolver[] merge(TagResolver[] base, TagResolver... extra) {
        TagResolver[] all = new TagResolver[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return all;
    }

    private void discardViews(String hologramId) {
        Map<UUID, TextDisplay> byViewer = views.remove(hologramId);
        if (byViewer == null) {
            return;
        }
        for (TextDisplay display : byViewer.values()) {
            removeEntity(display);
        }
    }

    private static void removeEntity(TextDisplay display) {
        if (display != null && display.isValid()) {
            display.remove();
        }
    }

    private void removePlayerViews(UUID viewerId) {
        for (Map<UUID, TextDisplay> byViewer : views.values()) {
            TextDisplay display = byViewer.remove(viewerId);
            if (display != null) {
                removeEntity(display);
            }
        }
    }

    private void removeViewReference(UUID entityId) {
        for (Map<UUID, TextDisplay> byViewer : views.values()) {
            byViewer.values().removeIf(display -> display.getUniqueId().equals(entityId));
        }
    }

    private void removeStaleDisplays() {
        for (World world : Bukkit.getWorlds()) {
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                removeStaleDisplay(display);
            }
        }
    }

    private void removeStaleDisplay(TextDisplay display) {
        if (!display.getPersistentDataContainer().has(keyHologramId, PersistentDataType.STRING)) {
            return;
        }
        UUID entityId = display.getUniqueId();
        for (Map<UUID, TextDisplay> byViewer : views.values()) {
            for (TextDisplay tracked : byViewer.values()) {
                if (tracked.getUniqueId().equals(entityId)) {
                    return;
                }
            }
        }
        if (display.isValid()) {
            display.remove();
        }
    }

    private void handleChunkLoaded(World world, int chunkX, int chunkZ) {
        for (LeaderboardHologram hologram : holograms.values()) {
            if (hologram.isInChunk(world, chunkX, chunkZ)) {
                syncViews(hologram);
            }
        }
    }

    private void dropChunkViews(World world, int chunkX, int chunkZ) {
        // The server discards non-persistent entities when their chunk unloads. Drop the
        // references here; fresh displays are created when the chunk loads again.
        for (LeaderboardHologram hologram : holograms.values()) {
            if (hologram.isInChunk(world, chunkX, chunkZ)) {
                views.remove(hologram.id());
            }
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        for (LeaderboardHologram hologram : holograms.values()) {
            if (hologram.worldName().equalsIgnoreCase(player.getWorld().getName())) {
                syncViews(hologram);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        removePlayerViews(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        removePlayerViews(player.getUniqueId());
        for (LeaderboardHologram hologram : holograms.values()) {
            if (hologram.worldName().equalsIgnoreCase(player.getWorld().getName())) {
                syncViews(hologram);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        handleChunkLoaded(event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        dropChunkViews(event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof TextDisplay display) {
                removeStaleDisplay(display);
            }
        }
        handleChunkLoaded(event.getChunk().getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) {
            removeViewReference(entity.getUniqueId());
        }
    }
}

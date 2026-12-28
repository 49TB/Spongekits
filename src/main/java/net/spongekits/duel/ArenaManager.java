package net.spongekits.duel;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Loads, saves and validates the named duel arenas from {@code arenas.yml} and
 * owns the multi-arena slot locks: every running duel holds one arena name until
 * its match ends, so two duels never share the same arena.
 */
public final class ArenaManager {

    private static final List<String> FILE_HEADER = List.of(
            "SpongeKits duel arenas.",
            "Set up arenas in game with /duel admin setpos1|setpos2|setspawn1|setspawn2 [arena]",
            "(or /sponge duel ...). Every arena needs a region and two spawns inside the region.");

    private final Plugin plugin;
    private final File file;
    private final Map<String, DuelArena> arenas = new LinkedHashMap<>();
    private final Set<String> lockedArenas = new HashSet<>();

    public ArenaManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arenas.yml");
    }

    /**
     * Reads {@code arenas.yml} again. The file is created from the bundled
     * default when it is missing. Arena locks of running duels are kept.
     *
     * @return {@code true} when the file was loaded
     */
    public boolean reload() {
        if (!file.exists()) {
            try {
                plugin.saveResource("arenas.yml", false);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().log(Level.WARNING, "Could not write the default arenas.yml", e);
            }
        }
        YamlConfiguration yaml = new YamlConfiguration();
        if (file.exists()) {
            try {
                yaml.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not load arenas.yml. Keeping the previous arenas.", e);
                return false;
            }
        }
        Map<String, DuelArena> loaded = new LinkedHashMap<>();
        ConfigurationSection root = yaml.getConfigurationSection("arenas");
        if (root != null) {
            for (String rawName : root.getKeys(false)) {
                String name = DuelArena.normalizeName(rawName);
                if (!DuelArena.isValidName(name)) {
                    plugin.getLogger().warning("Skipping arena '" + rawName + "' in arenas.yml: invalid name.");
                    continue;
                }
                ConfigurationSection section = root.getConfigurationSection(rawName);
                DuelArena arena = new DuelArena(name);
                if (section != null) {
                    arena.setPos1(readCorner(section.getConfigurationSection("pos1")));
                    arena.setPos2(readCorner(section.getConfigurationSection("pos2")));
                    arena.setSpawn1(readSpawn(section.getConfigurationSection("spawn1")));
                    arena.setSpawn2(readSpawn(section.getConfigurationSection("spawn2")));
                }
                loaded.put(name, arena);
            }
        }
        arenas.clear();
        arenas.putAll(loaded);
        return true;
    }

    private DuelArena.Corner readCorner(ConfigurationSection section) {
        if (section == null) {
            return null;
        }
        String world = section.getString("world");
        if (world == null || world.isEmpty() || !section.isInt("x") || !section.isInt("y") || !section.isInt("z")) {
            return null;
        }
        return new DuelArena.Corner(world, section.getInt("x"), section.getInt("y"), section.getInt("z"));
    }

    private DuelArena.Spawn readSpawn(ConfigurationSection section) {
        if (section == null) {
            return null;
        }
        String world = section.getString("world");
        if (world == null || world.isEmpty() || !section.isDouble("x") || !section.isDouble("y") || !section.isDouble("z")) {
            return null;
        }
        return new DuelArena.Spawn(world, section.getDouble("x"), section.getDouble("y"), section.getDouble("z"),
                (float) section.getDouble("yaw", 0.0), (float) section.getDouble("pitch", 0.0));
    }

    /** Writes every arena to {@code arenas.yml}. */
    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(FILE_HEADER);
        for (DuelArena arena : arenas.values()) {
            String base = "arenas." + arena.name();
            writeCorner(yaml, base + ".pos1", arena.pos1());
            writeCorner(yaml, base + ".pos2", arena.pos2());
            writeSpawn(yaml, base + ".spawn1", arena.spawn1());
            writeSpawn(yaml, base + ".spawn2", arena.spawn2());
        }
        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                plugin.getLogger().warning("Could not create the SpongeKits plugin folder for arenas.yml.");
            }
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save arenas.yml", e);
        }
    }

    private void writeCorner(YamlConfiguration yaml, String path, DuelArena.Corner corner) {
        if (corner == null) {
            return;
        }
        yaml.set(path + ".world", corner.world());
        yaml.set(path + ".x", corner.x());
        yaml.set(path + ".y", corner.y());
        yaml.set(path + ".z", corner.z());
    }

    private void writeSpawn(YamlConfiguration yaml, String path, DuelArena.Spawn spawn) {
        if (spawn == null) {
            return;
        }
        yaml.set(path + ".world", spawn.world());
        yaml.set(path + ".x", spawn.x());
        yaml.set(path + ".y", spawn.y());
        yaml.set(path + ".z", spawn.z());
        yaml.set(path + ".yaw", spawn.yaw());
        yaml.set(path + ".pitch", spawn.pitch());
    }

    /** Looks up an arena by its normalized name. */
    public DuelArena get(String name) {
        return arenas.get(DuelArena.normalizeName(name));
    }

    /** Returns an existing arena or creates an empty one in memory. Call {@link #save()} to store it. */
    public DuelArena getOrCreate(String name) {
        String normalized = DuelArena.normalizeName(name);
        return arenas.computeIfAbsent(normalized, DuelArena::new);
    }

    public List<DuelArena> all() {
        return new ArrayList<>(arenas.values());
    }

    public List<String> names() {
        return new ArrayList<>(arenas.keySet());
    }

    /** Sets region position 1 from a player location and saves the file. */
    public DuelArena setPos1(String name, Location location) {
        return setPos1(name, location.getWorld().getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public DuelArena setPos1(String name, String world, int x, int y, int z) {
        DuelArena arena = getOrCreate(name);
        arena.setPos1(new DuelArena.Corner(world, x, y, z));
        save();
        return arena;
    }

    /** Sets region position 2 from a player location and saves the file. */
    public DuelArena setPos2(String name, Location location) {
        return setPos2(name, location.getWorld().getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public DuelArena setPos2(String name, String world, int x, int y, int z) {
        DuelArena arena = getOrCreate(name);
        arena.setPos2(new DuelArena.Corner(world, x, y, z));
        save();
        return arena;
    }

    /** Sets spawn 1 including yaw and pitch and saves the file. */
    public DuelArena setSpawn1(String name, Location location) {
        DuelArena arena = getOrCreate(name);
        arena.setSpawn1(new DuelArena.Spawn(location.getWorld().getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch()));
        save();
        return arena;
    }

    /** Sets spawn 2 including yaw and pitch and saves the file. */
    public DuelArena setSpawn2(String name, Location location) {
        DuelArena arena = getOrCreate(name);
        arena.setSpawn2(new DuelArena.Spawn(location.getWorld().getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch()));
        save();
        return arena;
    }

    /** True while a running duel holds this arena. */
    public boolean isLocked(String name) {
        return lockedArenas.contains(DuelArena.normalizeName(name));
    }

    /** True when at least one valid, unlocked arena exists. */
    public boolean hasFreeArena() {
        for (DuelArena arena : arenas.values()) {
            if (!lockedArenas.contains(arena.name()) && arena.isValid()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Picks the first valid, unlocked arena (the {@code default} arena first,
     * then alphabetical), locks it and returns it. Returns {@code null} when no
     * arena is free.
     */
    public DuelArena acquireFreeArena() {
        List<DuelArena> candidates = new ArrayList<>();
        for (DuelArena arena : arenas.values()) {
            if (!lockedArenas.contains(arena.name()) && arena.isValid()) {
                candidates.add(arena);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator
                .comparing((DuelArena arena) -> !DuelArena.DEFAULT_NAME.equals(arena.name()))
                .thenComparing(DuelArena::name));
        DuelArena chosen = candidates.get(0);
        lockedArenas.add(chosen.name());
        return chosen;
    }

    /** Releases an arena lock after a duel ends or is cancelled. */
    public void release(String name) {
        lockedArenas.remove(DuelArena.normalizeName(name));
    }

    /** Releases every lock. Used when the plugin disables. */
    public void releaseAll() {
        lockedArenas.clear();
    }

    /** Captures the block snapshot of a valid arena, or returns {@code null} on failure. */
    public ArenaSnapshot captureSnapshot(DuelArena arena) {
        if (arena == null || !arena.isValid()) {
            return null;
        }
        World world = Bukkit.getWorld(arena.regionWorld());
        if (world == null) {
            return null;
        }
        return ArenaSnapshot.capture(arena);
    }
}

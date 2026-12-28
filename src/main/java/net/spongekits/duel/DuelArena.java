package net.spongekits.duel;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One named duel arena: a cuboid region ({@code pos1} to {@code pos2}) and two
 * spawn points with a yaw and a pitch. Every value is stored with its world name
 * so arenas load correctly before their worlds are available.
 */
public final class DuelArena {

    public static final String DEFAULT_NAME = "default";
    private static final String NAME_PATTERN = "[a-z0-9_-]{1,32}";

    /** A block position of the arena region. */
    public record Corner(String world, int x, int y, int z) {
    }

    /** A spawn point with rotation. */
    public record Spawn(String world, double x, double y, double z, float yaw, float pitch) {

        public Location toLocation() {
            World bukkitWorld = world == null ? null : Bukkit.getWorld(world);
            if (bukkitWorld == null) {
                return null;
            }
            return new Location(bukkitWorld, x, y, z, yaw, pitch);
        }
    }

    private final String name;
    private Corner pos1;
    private Corner pos2;
    private Spawn spawn1;
    private Spawn spawn2;

    public DuelArena(String name) {
        this.name = name;
    }

    /** Returns a detached copy so a running session keeps its original bounds and spawns. */
    public DuelArena copy() {
        DuelArena copy = new DuelArena(name);
        copy.pos1 = pos1;
        copy.pos2 = pos2;
        copy.spawn1 = spawn1;
        copy.spawn2 = spawn2;
        return copy;
    }

    /** Trims and lowercases an arena name so commands and files use one form. */
    public static String normalizeName(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** Checks a normalized arena name. */
    public static boolean isValidName(String name) {
        return name != null && name.matches(NAME_PATTERN);
    }

    public String name() {
        return name;
    }

    public Corner pos1() {
        return pos1;
    }

    public void setPos1(Corner pos1) {
        this.pos1 = pos1;
    }

    public Corner pos2() {
        return pos2;
    }

    public void setPos2(Corner pos2) {
        this.pos2 = pos2;
    }

    public Spawn spawn1() {
        return spawn1;
    }

    public void setSpawn1(Spawn spawn1) {
        this.spawn1 = spawn1;
    }

    public Spawn spawn2() {
        return spawn2;
    }

    public void setSpawn2(Spawn spawn2) {
        this.spawn2 = spawn2;
    }

    /** World of the region when both corners are set in the same world, otherwise {@code null}. */
    public String regionWorld() {
        if (pos1 == null || pos2 == null || !pos1.world().equals(pos2.world())) {
            return null;
        }
        return pos1.world();
    }

    public boolean hasRegion() {
        return regionWorld() != null;
    }

    public int minX() {
        return Math.min(pos1.x(), pos2.x());
    }

    public int minY() {
        return Math.min(pos1.y(), pos2.y());
    }

    public int minZ() {
        return Math.min(pos1.z(), pos2.z());
    }

    public int maxX() {
        return Math.max(pos1.x(), pos2.x());
    }

    public int maxY() {
        return Math.max(pos1.y(), pos2.y());
    }

    public int maxZ() {
        return Math.max(pos1.z(), pos2.z());
    }

    /** Number of blocks inside the region, or {@code 0} when the region is incomplete. */
    public long volume() {
        if (!hasRegion()) {
            return 0L;
        }
        long width = (long) maxX() - minX() + 1L;
        long height = (long) maxY() - minY() + 1L;
        long length = (long) maxZ() - minZ() + 1L;
        return width * height * length;
    }

    /** True when the block at the location is strictly inside the region in the region world. */
    public boolean contains(Location location) {
        if (location == null || location.getWorld() == null || !hasRegion()) {
            return false;
        }
        if (!location.getWorld().getName().equals(regionWorld())) {
            return false;
        }
        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();
        return x >= minX() && x <= maxX() && y >= minY() && y <= maxY() && z >= minZ() && z <= maxZ();
    }

    /** Location of spawn 1 or 2, or {@code null} when it is not set or its world is missing. */
    public Location spawnLocation(boolean first) {
        Spawn spawn = first ? spawn1 : spawn2;
        return spawn == null ? null : spawn.toLocation();
    }

    /**
     * Lists every problem that prevents this arena from hosting a duel. The returned
     * keys match the {@code duels.admin.reasons.<key>} messages in config.yml.
     */
    public List<String> validationProblems() {
        Set<String> problems = new LinkedHashSet<>();
        if (pos1 == null || pos2 == null) {
            problems.add("region-missing");
        } else {
            if (!pos1.world().equals(pos2.world())) {
                problems.add("worlds-differ");
            } else if (Bukkit.getWorld(pos1.world()) == null) {
                problems.add("world-missing");
            }
        }
        if (spawn1 == null || spawn2 == null) {
            problems.add("spawns-missing");
        } else {
            if (Bukkit.getWorld(spawn1.world()) == null || Bukkit.getWorld(spawn2.world()) == null) {
                problems.add("world-missing");
            }
            if (hasRegion()) {
                if (!spawn1.world().equals(regionWorld()) || !spawn2.world().equals(regionWorld())) {
                    problems.add("spawn-world");
                } else if (!insideRegion(spawn1) || !insideRegion(spawn2)) {
                    problems.add("spawn-outside");
                }
            }
        }
        return new ArrayList<>(problems);
    }

    private boolean insideRegion(Spawn spawn) {
        int x = (int) Math.floor(spawn.x());
        int y = (int) Math.floor(spawn.y());
        int z = (int) Math.floor(spawn.z());
        return x >= minX() && x <= maxX() && y >= minY() && y <= maxY() && z >= minZ() && z <= maxZ();
    }

    /** An arena is valid when it has a complete region and two spawns inside it. */
    public boolean isValid() {
        return validationProblems().isEmpty();
    }
}

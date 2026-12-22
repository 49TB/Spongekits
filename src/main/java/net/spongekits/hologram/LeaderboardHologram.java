package net.spongekits.hologram;

import net.spongekits.stats.StatType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * One placed leaderboard hologram, as stored in {@code holograms.yml}.
 *
 * <p>The text display entities that show a hologram are created and removed by
 * {@link HologramManager}. This class only holds the saved data: ID, stat, world, position,
 * rotation and scale.</p>
 */
public final class LeaderboardHologram {

    private final String id;
    private final StatType stat;
    private String worldName;
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;
    private double scale;

    public LeaderboardHologram(String id, StatType stat, String worldName, double x, double y, double z,
                               float yaw, float pitch, double scale) {
        this.id = id;
        this.stat = stat;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.scale = scale;
    }

    public String id() {
        return id;
    }

    public StatType stat() {
        return stat;
    }

    public String worldName() {
        return worldName;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public double z() {
        return z;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public double scale() {
        return scale;
    }

    /** Moves the hologram to a new position and rotation. */
    public void moveTo(String newWorldName, double newX, double newY, double newZ, float newYaw, float newPitch) {
        this.worldName = newWorldName;
        this.x = newX;
        this.y = newY;
        this.z = newZ;
        this.yaw = newYaw;
        this.pitch = newPitch;
    }

    public void setScale(double newScale) {
        this.scale = newScale;
    }

    /** Chunk X coordinate of the hologram, using floor for negative coordinates. */
    public int chunkX() {
        return Location.locToBlock(x) >> 4;
    }

    /** Chunk Z coordinate of the hologram, using floor for negative coordinates. */
    public int chunkZ() {
        return Location.locToBlock(z) >> 4;
    }

    /** Returns whether this hologram is in the given chunk. */
    public boolean isInChunk(World world, int chunkX, int chunkZ) {
        return worldName.equalsIgnoreCase(world.getName()) && chunkX() == chunkX && chunkZ() == chunkZ;
    }

    /** Returns the location in the loaded world, or {@code null} when the world is not loaded. */
    public Location location() {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            for (World loaded : Bukkit.getWorlds()) {
                if (loaded.getName().equalsIgnoreCase(worldName)) {
                    world = loaded;
                    break;
                }
            }
        }
        return world == null ? null : location(world);
    }

    /** Returns the location in the given world. */
    public Location location(World world) {
        return new Location(world, x, y, z, yaw, pitch);
    }
}

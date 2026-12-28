package net.spongekits.duel;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * A complete block-state snapshot of one arena cuboid, captured right before
 * round 1 starts. Every block is stored as its {@link BlockData}; tile entities
 * (containers, signs and other block entities) are also stored as detached
 * {@link BlockState} copies so their contents and text are restored too.
 *
 * <p>Restoring sets every changed block back with {@code applyPhysics = false}
 * and then removes duel leftovers inside the cuboid: dropped items, arrows,
 * spectral arrows, tridents, experience orbs, end crystals, primed TNT, thrown
 * potions and area effect clouds.</p>
 */
public final class ArenaSnapshot {

    private static final Set<EntityType> REMOVABLE_ENTITIES = EnumSet.of(
            EntityType.ITEM,
            EntityType.ARROW,
            EntityType.SPECTRAL_ARROW,
            EntityType.TRIDENT,
            EntityType.EXPERIENCE_ORB,
            EntityType.END_CRYSTAL,
            EntityType.TNT,
            EntityType.SPLASH_POTION,
            EntityType.LINGERING_POTION,
            EntityType.AREA_EFFECT_CLOUD);

    private final String worldName;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private final Map<BlockVector, BlockData> blocks;
    private final Map<BlockVector, BlockState> tileStates;

    private ArenaSnapshot(String worldName, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                          Map<BlockVector, BlockData> blocks, Map<BlockVector, BlockState> tileStates) {
        this.worldName = worldName;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.blocks = blocks;
        this.tileStates = tileStates;
    }

    /**
     * Captures every block and tile entity inside the arena region. Returns
     * {@code null} when the region world is not loaded.
     */
    public static ArenaSnapshot capture(DuelArena arena) {
        if (arena == null || !arena.hasRegion()) {
            return null;
        }
        World world = Bukkit.getWorld(arena.regionWorld());
        if (world == null) {
            return null;
        }
        int minX = arena.minX();
        int minY = arena.minY();
        int minZ = arena.minZ();
        int maxX = arena.maxX();
        int maxY = arena.maxY();
        int maxZ = arena.maxZ();

        Map<BlockVector, BlockData> blocks = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    blocks.put(new BlockVector(x, y, z), world.getBlockAt(x, y, z).getBlockData());
                }
            }
        }

        Map<BlockVector, BlockState> tileStates = new HashMap<>();
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                Chunk chunk = world.getChunkAt(chunkX, chunkZ);
                for (BlockState state : chunk.getTileEntities(true)) {
                    Location location = state.getLocation();
                    int x = location.getBlockX();
                    int y = location.getBlockY();
                    int z = location.getBlockZ();
                    if (x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ) {
                        // copy(Location) keeps the world attached so update() can write the
                        // captured block entity data back; copy() would be unplaced and inert.
                        tileStates.put(new BlockVector(x, y, z), state.copy(location));
                    }
                }
            }
        }
        return new ArenaSnapshot(world.getName(), minX, minY, minZ, maxX, maxY, maxZ, blocks, tileStates);
    }

    public String worldName() {
        return worldName;
    }

    public int volume() {
        return blocks.size();
    }

    public boolean contains(Location location) {
        if (location == null || location.getWorld() == null || !location.getWorld().getName().equals(worldName)) {
            return false;
        }
        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /**
     * Restores the whole cuboid at once. Used on plugin disable and by forced
     * disconnects where no tick batching is possible.
     */
    public void restoreSync() {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return;
        }
        for (BlockVector position : blocks.keySet()) {
            restoreBlock(world, position);
        }
        removeLeftoverEntities(world);
    }

    /**
     * Restores the snapshot in batches so very large arenas never freeze the
     * server. The callback runs on the main thread when every block is restored
     * and every leftover entity was removed.
     *
     * @return the scheduled task
     */
    public BukkitTask restoreAsync(Plugin plugin, int blocksPerTick, Runnable onComplete) {
        int batchSize = Math.max(1, blocksPerTick);
        BukkitTask[] taskRef = new BukkitTask[1];
        Runnable job = new Runnable() {
            private final Iterator<BlockVector> iterator = blocks.keySet().iterator();
            private boolean entitiesDone;

            @Override
            public void run() {
                World world = Bukkit.getWorld(worldName);
                if (world == null) {
                    if (taskRef[0] != null) {
                        taskRef[0].cancel();
                    }
                    if (onComplete != null) {
                        onComplete.run();
                    }
                    return;
                }
                int processed = 0;
                while (iterator.hasNext() && processed < batchSize) {
                    restoreBlock(world, iterator.next());
                    processed++;
                }
                if (!iterator.hasNext() && !entitiesDone) {
                    entitiesDone = true;
                    removeLeftoverEntities(world);
                }
                if (!iterator.hasNext() && entitiesDone) {
                    if (taskRef[0] != null) {
                        taskRef[0].cancel();
                    }
                    if (onComplete != null) {
                        onComplete.run();
                    }
                }
            }
        };
        taskRef[0] = Bukkit.getScheduler().runTaskTimer(plugin, job, 1L, 1L);
        return taskRef[0];
    }

    private void restoreBlock(World world, BlockVector position) {
        BlockState savedState = tileStates.get(position);
        Block block = world.getBlockAt(position.getBlockX(), position.getBlockY(), position.getBlockZ());
        if (savedState != null) {
            // Restores the block and its container, sign or other block entity data.
            if (!savedState.update(true, false) && !block.getBlockData().equals(savedState.getBlockData())) {
                block.setBlockData(savedState.getBlockData(), false);
            }
            return;
        }
        BlockData savedData = blocks.get(position);
        if (savedData != null && !block.getBlockData().equals(savedData)) {
            block.setBlockData(savedData, false);
        }
    }

    /** Removes the listed duel leftovers strictly inside the arena region. */
    public void removeLeftoverEntities() {
        World world = Bukkit.getWorld(worldName);
        if (world != null) {
            removeLeftoverEntities(world);
        }
    }

    private void removeLeftoverEntities(World world) {
        BoundingBox box = new BoundingBox(minX, minY, minZ, maxX + 1.0, maxY + 1.0, maxZ + 1.0);
        for (Entity entity : world.getNearbyEntities(box)) {
            if (REMOVABLE_ENTITIES.contains(entity.getType())) {
                entity.remove();
            }
        }
    }
}

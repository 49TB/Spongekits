package net.spongekits.duel;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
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
 * <p>Restoring sets every changed block back with {@code applyPhysics = false}.
 * Container blocks are emptied before they are replaced, so stored items can
 * never spill onto the arena floor. After the blocks are restored, every
 * non-player entity inside the cuboid plus a two-block margin is removed:
 * dropped items, arrows, tridents, minecarts, boats, projectiles, TNT, falling
 * blocks, experience orbs, mobs and any other entity. Only the tagged results
 * screen displays of this plugin stay until their own timer removes them.</p>
 */
public final class ArenaSnapshot {

    /** Extra blocks scanned around the arena region when leftover entities are removed. */
    private static final int ENTITY_MARGIN = 2;

    /** Block materials that hold an inventory which must be emptied before a block reset. */
    private static final Set<Material> CONTAINER_MATERIALS = EnumSet.of(
            Material.CHEST,
            Material.TRAPPED_CHEST,
            Material.BARREL,
            Material.HOPPER,
            Material.DROPPER,
            Material.DISPENSER,
            Material.FURNACE,
            Material.BLAST_FURNACE,
            Material.SMOKER,
            Material.BREWING_STAND,
            Material.CRAFTER,
            Material.CHISELED_BOOKSHELF,
            Material.DECORATED_POT,
            Material.LECTERN);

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
        Block block = world.getBlockAt(position.getBlockX(), position.getBlockY(), position.getBlockZ());
        // Empty containers before the block is replaced so stored items never drop onto the floor.
        if (isContainerMaterial(block.getType())) {
            clearInventory(block);
        }
        BlockState savedState = tileStates.get(position);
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

    private static boolean isContainerMaterial(Material type) {
        return CONTAINER_MATERIALS.contains(type) || type.name().endsWith("SHULKER_BOX");
    }

    /** Empties the inventory of a container block (chest, barrel, hopper, furnace, shulker box, ...). */
    private static void clearInventory(Block block) {
        BlockState state = block.getState();
        if (state instanceof Container container) {
            try {
                container.getInventory().clear();
            } catch (RuntimeException ignored) {
                // An unreadable container has no items that could drop during the reset.
            }
        }
    }

    /** Removes the leftovers inside the arena region and its two-block margin. */
    public void removeLeftoverEntities() {
        World world = Bukkit.getWorld(worldName);
        if (world != null) {
            removeLeftoverEntities(world);
        }
    }

    /**
     * Removes every non-player entity inside the arena cuboid plus a two-block margin.
     * The tagged results-screen displays of this plugin are kept until their own timer
     * removes them.
     */
    private void removeLeftoverEntities(World world) {
        BoundingBox box = new BoundingBox(minX - ENTITY_MARGIN, minY - ENTITY_MARGIN, minZ - ENTITY_MARGIN,
                maxX + 1.0 + ENTITY_MARGIN, maxY + 1.0 + ENTITY_MARGIN, maxZ + 1.0 + ENTITY_MARGIN);
        // Several passes: removing a minecart or chest boat can create item drops, and those
        // new item entities must be removed too so nothing can be duplicated or left behind.
        for (int pass = 0; pass < 3; pass++) {
            boolean removedAny = false;
            for (Entity entity : world.getNearbyEntities(box)) {
                if (entity instanceof Player) {
                    continue;
                }
                if (entity.getScoreboardTags().contains(DuelResultsScreen.ENTITY_TAG)) {
                    continue;
                }
                // Empty minecarts, chest boats and other container entities before removal.
                if (entity instanceof InventoryHolder holder) {
                    try {
                        holder.getInventory().clear();
                    } catch (RuntimeException ignored) {
                        // An unreadable inventory has no items that could drop.
                    }
                }
                entity.remove();
                removedAny = true;
            }
            if (!removedAny) {
                break;
            }
        }
    }
}

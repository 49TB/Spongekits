package net.spongekits.mine;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Handles Mine Wand clicks, protects the wand from breaking blocks, blocks players without
 * a mine's permission from mining there and tracks blocks that players or explosions remove
 * from a mine.
 */
public final class MineListener implements Listener {

    private final MineManager mines;

    public MineListener(MineManager mines) {
        this.mines = mines;
    }

    /**
     * Left-click sets position 1 and right-click sets position 2. Only the main-hand event is
     * handled, so one click never selects twice.
     */
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!mines.isWand(player.getInventory().getItemInMainHand())) {
            return;
        }
        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        mines.select(player, block, action == Action.LEFT_CLICK_BLOCK);
    }

    /** A wand never breaks blocks. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onWandBreak(BlockBreakEvent event) {
        if (mines.isWand(event.getPlayer().getInventory().getItemInMainHand())) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels breaking blocks inside a mine when the player lacks that mine's permission
     * ({@code sponge.mine.<name>} by default). Runs at the lowest priority so the block is
     * protected before the server or other plugins change the world.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMinePermission(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Mine denied = mines.deniedMine(player, event.getBlock());
        if (denied == null) {
            return;
        }
        event.setCancelled(true);
        mines.notifyPermissionDenied(player, denied);
    }

    /** Counts blocks mined by players so the percent placeholder follows mining progress. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!mines.isWand(event.getPlayer().getInventory().getItemInMainHand())) {
            mines.recordBrokenBlock(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block block : event.blockList()) {
            mines.recordBrokenBlock(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) {
            mines.recordBrokenBlock(block);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        mines.clearSelection(event.getPlayer().getUniqueId());
        mines.clearPermissionMessageCooldown(event.getPlayer().getUniqueId());
    }
}

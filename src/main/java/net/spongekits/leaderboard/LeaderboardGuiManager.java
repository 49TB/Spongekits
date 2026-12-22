package net.spongekits.leaderboard;

import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.stats.StatType;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Opens stat leaderboard menus, protects them from item theft, turns pages and stops animations.
 */
public final class LeaderboardGuiManager implements Listener {

    private static final float PAGE_TURN_VOLUME = 0.6f;
    private static final float PAGE_TURN_PITCH = 1.2f;

    private final Plugin plugin;
    private final EconomyManager economy;
    private final HeadProfileCache heads;
    private final PluginConfig config;
    /** Leaderboard menus that are currently open, keyed by the owner's UUID. */
    private final Map<UUID, LeaderboardGui> openGuis = new HashMap<>();

    public LeaderboardGuiManager(Plugin plugin, EconomyManager economy, HeadProfileCache heads, PluginConfig config) {
        this.plugin = plugin;
        this.economy = economy;
        this.heads = heads;
        this.config = config;
        heads.setOnResolved(this::refreshHeads);
    }

    /**
     * Creates and opens a fresh leaderboard menu for a player on page 1.
     */
    public void open(Player player, StatType stat) {
        LeaderboardGui gui = new LeaderboardGui(plugin, player, economy, heads, config, stat);
        openGuis.put(player.getUniqueId(), gui);
        // showPage() only schedules the animation; the first heads appear one tick after open().
        gui.showPage(1);
        gui.open();
    }

    /**
     * Cancels every click while a leaderboard menu is open, including shift-clicks, number-key
     * swaps, double-clicks, clicks in the player's own inventory and clicks outside the window.
     * Only a plain left or right click on an available page arrow turns the page.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder() instanceof LeaderboardGui gui)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player) || !gui.isOwner(player)) {
            return;
        }
        if (event.getClickedInventory() != view.getTopInventory()) {
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot == LeaderboardGui.PREVIOUS_SLOT && gui.getPage() > 1) {
            gui.showPage(gui.getPage() - 1, true);
            player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, PAGE_TURN_VOLUME, PAGE_TURN_PITCH);
        } else if (slot == LeaderboardGui.NEXT_SLOT && gui.getPage() < gui.getTotalPages()) {
            gui.showPage(gui.getPage() + 1, true);
            player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, PAGE_TURN_VOLUME, PAGE_TURN_PITCH);
        }
    }

    /**
     * Cancels every drag while a leaderboard menu is open, in the menu and in the player's
     * inventory.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof LeaderboardGui) {
            event.setCancelled(true);
        }
    }

    /**
     * Stops the fill animation as soon as the menu closes, so no sound keeps playing after it.
     * The close event of an old inventory (from turning a page) is ignored because the menu
     * already shows its new inventory.
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof LeaderboardGui gui
                && event.getView().getTopInventory() == gui.getInventory()) {
            openGuis.remove(gui.getOwnerId(), gui);
            gui.markClosed();
        }
    }

    /**
     * Rebuilds every open leaderboard menu with the current configuration and text.
     */
    public void reloadOpenGuis() {
        for (LeaderboardGui gui : new ArrayList<>(openGuis.values())) {
            gui.reloadDisplay();
        }
    }

    /**
     * Redraws the matching head in every open menu after its skin profile finished loading.
     */
    private void refreshHeads(UUID uuid) {
        for (LeaderboardGui gui : openGuis.values()) {
            gui.refreshHead(uuid);
        }
    }

    /**
     * Stops all animations and forgets all open menus. Called when the plugin disables.
     */
    public void shutdown() {
        for (LeaderboardGui gui : openGuis.values()) {
            gui.markClosed();
        }
        openGuis.clear();
    }
}

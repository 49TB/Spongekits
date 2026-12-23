package net.spongekits.ranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Opens the Rank Info menu, protects it from item theft and opens the store link on click.
 */
public final class RanksGuiManager implements Listener {

    private static final float CLICK_VOLUME = 1.0f;
    private static final float CLICK_PITCH = 1.0f;

    private final PluginConfig config;
    /** Rank menus that are currently open, keyed by the owner's UUID. */
    private final Map<UUID, RanksGui> openGuis = new HashMap<>();

    public RanksGuiManager(PluginConfig config) {
        this.config = config;
    }

    /**
     * Creates and opens a fresh Rank Info menu for a player.
     */
    public void open(Player player) {
        RanksGui gui = new RanksGui(player, config);
        openGuis.put(player.getUniqueId(), gui);
        gui.open();
    }

    /**
     * Cancels every click while a Rank Info menu is open, including shift-clicks, number-key
     * swaps, double-clicks, clicks in the player's own inventory and clicks outside the window.
     * A plain left or right click on any menu item closes the menu and opens the store link.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder() instanceof RanksGui gui)) {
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
        openStore(player, gui, event.getRawSlot());
    }

    /**
     * Cancels every drag while a Rank Info menu is open, in the menu and in the player's own
     * inventory.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof RanksGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof RanksGui gui
                && event.getView().getTopInventory() == gui.getInventory()) {
            openGuis.remove(gui.getOwnerId(), gui);
            gui.markClosed();
        }
    }

    /** Rebuilds every open Rank Info menu with the current configuration. */
    public void reloadOpenGuis() {
        for (RanksGui gui : new ArrayList<>(openGuis.values())) {
            gui.reloadDisplay();
        }
    }

    private void openStore(Player player, RanksGui gui, int slot) {
        String url = gui.urlForSlot(slot);
        String rank = gui.rankForSlot(slot);
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", player.getName()),
                Placeholder.unparsed("rank", rank),
                Placeholder.unparsed("url", url)
        };
        player.closeInventory();
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, CLICK_VOLUME, CLICK_PITCH);

        Component message = config.prefixed("ranks-gui.click-message", resolvers)
                .clickEvent(ClickEvent.openUrl(url));
        if (!config.string("ranks-gui.click-message-hover").isBlank()) {
            message = message.hoverEvent(HoverEvent.showText(
                    config.component("ranks-gui.click-message-hover", resolvers)));
        }
        player.sendMessage(message);
    }
}

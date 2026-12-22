package net.spongekits.shop;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Opens shop menus, protects the top shop inventory, handles purchases, keeps the player's
 * own inventory sortable and locks dropped shop items to the buyer for 10 seconds.
 *
 * <p>Inventory rules while a shop menu is open:</p>
 * <ul>
 *   <li>Clicks and drags in the top shop inventory are always cancelled.</li>
 *   <li>Shift-clicks and collect-to-cursor in the player's own inventory are cancelled, so
 *       player items can never move into the shop.</li>
 *   <li>Normal clicks, hotbar swaps and drags inside the player's own bottom inventory are
 *       allowed, so players can sort their inventory while shopping.</li>
 * </ul>
 */
public final class ShopGuiManager implements Listener {

    /** How long dropped leftovers stay locked to the buyer. */
    public static final long DROP_LOCK_MILLIS = 10_000L;

    private final EconomyManager economy;
    private final ShopConfig shopConfig;
    private final PluginConfig config;
    private final NamespacedKey dropOwnerKey;
    private final NamespacedKey dropExpireKey;
    /** Shop menus that are currently open, keyed by the owner's UUID. */
    private final Map<UUID, ShopGui> openGuis = new HashMap<>();

    public ShopGuiManager(Plugin plugin, EconomyManager economy, ShopConfig shopConfig, PluginConfig config) {
        this.economy = economy;
        this.shopConfig = shopConfig;
        this.config = config;
        this.dropOwnerKey = new NamespacedKey(plugin, "shop_drop_owner");
        this.dropExpireKey = new NamespacedKey(plugin, "shop_drop_expire");
    }

    /**
     * Creates and opens a fresh shop menu on the main category page for a player.
     */
    public void open(Player player) {
        ShopGui gui = new ShopGui(player, economy, shopConfig, config);
        openGuis.put(player.getUniqueId(), gui);
        gui.showMain(1, false);
        gui.open();
    }

    // ------------------------------------------------------------------ inventory protection

    /**
     * Protects the top shop inventory and handles its buttons. Clicks in the player's own
     * bottom inventory are allowed for sorting, except shift-clicks and collect-to-cursor.
     * Every other click is cancelled.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder() instanceof ShopGui gui)) {
            return;
        }
        Inventory top = view.getTopInventory();
        Inventory clicked = event.getClickedInventory();

        if (clicked != null && clicked.equals(top)) {
            // Top shop inventory: never take, place, swap, shift or drop shop icons.
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player player) || !gui.isOwner(player)) {
                return;
            }
            ClickType click = event.getClick();
            if (click != ClickType.LEFT && click != ClickType.RIGHT) {
                return;
            }
            handleTopClick(gui, player, event.getRawSlot());
            return;
        }

        if (clicked == null) {
            // Clicking outside the window only drops the player's own cursor item.
            return;
        }

        if (!clicked.equals(view.getBottomInventory())) {
            event.setCancelled(true);
            return;
        }

        // The player's own inventory: allow sorting, but block moves into the shop or a
        // collect-to-cursor sweep that could pull shop icons from the top inventory.
        if (event.getClick().isShiftClick()
                || event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels a drag only when it touches the top shop inventory. Drags that stay inside the
     * player's own bottom inventory are allowed.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder() instanceof ShopGui)) {
            return;
        }
        int topSize = view.getTopInventory().getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < topSize) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /**
     * Stops tracking the menu when its current inventory closes. The close event of an old
     * inventory (from turning a page or opening a category) is ignored because the menu
     * already holds its new inventory.
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ShopGui gui
                && event.getView().getTopInventory() == gui.getInventory()) {
            openGuis.remove(gui.getOwnerId(), gui);
            gui.markClosed();
        }
    }

    // ------------------------------------------------------------------ pickup lock

    /**
     * Keeps a dropped shop leftover locked to its buyer for 10 seconds. After the stored
     * expiration time anyone can pick it up.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        Item dropped = event.getItem();
        PersistentDataContainer data = dropped.getPersistentDataContainer();
        String ownerRaw = data.get(dropOwnerKey, PersistentDataType.STRING);
        if (ownerRaw == null) {
            return;
        }
        Long expiresAt = data.get(dropExpireKey, PersistentDataType.LONG);
        if (expiresAt == null || System.currentTimeMillis() >= expiresAt) {
            return;
        }
        UUID owner;
        try {
            owner = UUID.fromString(ownerRaw);
        } catch (IllegalArgumentException e) {
            return;
        }
        if (!(event.getEntity() instanceof Player player) || !owner.equals(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ menu refresh and reload

    /**
     * Updates the balance indicator of every open shop menu. Runs on a short timer.
     */
    public void refreshOpenGuis() {
        if (openGuis.isEmpty()) {
            return;
        }
        Iterator<ShopGui> iterator = openGuis.values().iterator();
        while (iterator.hasNext()) {
            ShopGui gui = iterator.next();
            Player owner = gui.getOwner();
            if (!owner.isOnline() || owner.getOpenInventory().getTopInventory().getHolder() != gui) {
                iterator.remove();
                continue;
            }
            gui.refreshBalance();
        }
    }

    /**
     * Rebuilds every open shop menu with the current configuration and shop data.
     */
    public void reloadOpenGuis() {
        for (ShopGui gui : new ArrayList<>(openGuis.values())) {
            gui.reloadDisplay();
        }
    }

    // ------------------------------------------------------------------ clicks and purchases

    private void handleTopClick(ShopGui gui, Player player, int slot) {
        if (gui.getView() == ShopGui.View.MAIN) {
            handleMainClick(gui, slot);
            return;
        }

        if (slot == ShopGui.PREVIOUS_SLOT && gui.getPage() > 1) {
            gui.showCategory(gui.getCategoryIndex(), gui.getPage() - 1, true);
            return;
        }
        if (slot == ShopGui.BACK_SLOT) {
            gui.showMain(gui.getLastMainPage(), true);
            return;
        }
        if (slot == ShopGui.NEXT_SLOT && gui.getPage() < gui.getTotalPages()) {
            gui.showCategory(gui.getCategoryIndex(), gui.getPage() + 1, true);
            return;
        }
        ShopItem item = gui.itemAtSlot(slot);
        if (item != null) {
            purchase(gui, player, item);
        }
    }

    private void handleMainClick(ShopGui gui, int slot) {
        if (slot == ShopGui.MAIN_PREVIOUS_SLOT && gui.getPage() > 1) {
            gui.showMain(gui.getPage() - 1, true);
            return;
        }
        if (slot == ShopGui.MAIN_NEXT_SLOT && gui.getPage() < gui.getTotalPages()) {
            gui.showMain(gui.getPage() + 1, true);
            return;
        }
        int position = ShopGui.categorySlotPosition(slot);
        if (position < 0) {
            return;
        }
        int index = (gui.getPage() - 1) * ShopGui.MAIN_CATEGORIES_PER_PAGE + position;
        if (index < shopConfig.getCategories().size()) {
            gui.showCategory(index, 1, true);
        }
    }

    private void purchase(ShopGui gui, Player player, ShopItem item) {
        UUID uuid = player.getUniqueId();
        long balance = economy.getBalance(uuid);
        if (balance < item.price()) {
            config.send(player, "shop-not-enough-coins", purchaseResolvers(player, item, balance));
            gui.refresh();
            return;
        }
        // withdraw() checks the balance again and takes the coins in one atomic step.
        if (!economy.withdraw(uuid, item.price())) {
            long remaining = economy.getBalance(uuid);
            if (remaining < item.price()) {
                config.send(player, "shop-not-enough-coins", purchaseResolvers(player, item, remaining));
            } else {
                config.send(player, "shop-purchase-failed");
            }
            gui.refresh();
            return;
        }

        long remaining = economy.getBalance(uuid);
        if (item.isCommand()) {
            for (String command : item.commands()) {
                String resolved = command.replace("%playername%", player.getName());
                if (resolved.startsWith("/")) {
                    resolved = resolved.substring(1);
                }
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
            }
            config.send(player, "shop-purchased", purchaseResolvers(player, item, remaining));
            gui.refresh();
            return;
        }

        List<ItemStack> leftover = new ArrayList<>();
        for (ItemStack stack : item.createDeliveryStacks(purchaseResolvers(player, item, remaining))) {
            leftover.addAll(player.getInventory().addItem(stack).values());
        }
        if (leftover.isEmpty()) {
            config.send(player, "shop-purchased", purchaseResolvers(player, item, remaining));
        } else {
            World world = player.getWorld();
            for (ItemStack stack : leftover) {
                if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0) {
                    continue;
                }
                Item drop = world.dropItem(player.getLocation(), stack);
                if (drop != null) {
                    tagDroppedItem(drop, uuid);
                }
            }
            config.send(player, "shop-inventory-full-dropped", purchaseResolvers(player, item, remaining));
        }
        gui.refresh();
    }

    private void tagDroppedItem(Item entity, UUID owner) {
        PersistentDataContainer data = entity.getPersistentDataContainer();
        data.set(dropOwnerKey, PersistentDataType.STRING, owner.toString());
        data.set(dropExpireKey, PersistentDataType.LONG, System.currentTimeMillis() + DROP_LOCK_MILLIS);
        entity.setPickupDelay(0);
    }

    private TagResolver[] purchaseResolvers(Player player, ShopItem item, long balance) {
        String plainItem = item.plainName();
        return new TagResolver[]{
                Placeholder.unparsed("player", player.getName()),
                Placeholder.unparsed("item", plainItem),
                Placeholder.unparsed("item_name", plainItem),
                Placeholder.unparsed("amount", Integer.toString(item.amount())),
                Placeholder.unparsed("raw_amount", Integer.toString(item.amount())),
                Placeholder.unparsed("price", config.format(item.price())),
                Placeholder.unparsed("raw_price", config.raw(item.price())),
                Placeholder.unparsed("price_unit", config.unit(item.price())),
                Placeholder.unparsed("price_unit_title", config.unitTitle(item.price())),
                Placeholder.unparsed("unit", config.unit(item.price())),
                Placeholder.unparsed("unit_title", config.unitTitle(item.price())),
                Placeholder.unparsed("balance", config.formatBalance(balance)),
                Placeholder.unparsed("raw_balance", config.raw(balance)),
                Placeholder.unparsed("balance_unit", config.unit(balance)),
                Placeholder.unparsed("balance_unit_title", config.unitTitle(balance))
        };
    }
}

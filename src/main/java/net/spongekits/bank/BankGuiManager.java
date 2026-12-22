package net.spongekits.bank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Opens bank menus, protects them from item theft and runs the button actions.
 */
public final class BankGuiManager implements Listener {

    private final EconomyManager economy;
    private final BankService service;
    private final PluginConfig config;
    /** Bank menus that are currently open, keyed by the owner's UUID. */
    private final Map<UUID, BankGui> openGuis = new HashMap<>();

    public BankGuiManager(EconomyManager economy, BankService service, PluginConfig config) {
        this.economy = economy;
        this.service = service;
        this.config = config;
    }

    /**
     * Creates and opens a fresh bank menu for a player.
     */
    public void open(Player player) {
        BankGui gui = new BankGui(player, economy, service, config);
        openGuis.put(player.getUniqueId(), gui);
        gui.refresh();
        gui.open();
    }

    /**
     * Cancels every click while a bank menu is open. This covers clicks on the menu icons,
     * shift-clicks, number-key swaps, double-clicks, clicks in the player's own inventory and
     * clicks outside the window. Only a plain left or right click on a button runs an action.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder() instanceof BankGui gui)) {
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
        handleButtonClick(gui, player, event.getRawSlot());
    }

    /**
     * Cancels every drag while a bank menu is open, in the menu and in the player's inventory.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BankGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BankGui gui) {
            openGuis.remove(gui.getOwnerId(), gui);
        }
    }

    /**
     * Redraws all open bank menus. Runs on a short timer so the balance item also follows
     * changes made outside the menu, such as kill rewards or picked-up coins.
     */
    public void refreshOpenGuis() {
        if (openGuis.isEmpty()) {
            return;
        }
        Iterator<BankGui> iterator = openGuis.values().iterator();
        while (iterator.hasNext()) {
            BankGui gui = iterator.next();
            Player owner = gui.getOwner();
            if (!owner.isOnline() || owner.getOpenInventory().getTopInventory().getHolder() != gui) {
                iterator.remove();
                continue;
            }
            gui.refresh();
        }
    }

    private void handleButtonClick(BankGui gui, Player player, int slot) {
        switch (slot) {
            case BankGui.WITHDRAW_1_SLOT -> performWithdraw(gui, player, 1);
            case BankGui.WITHDRAW_10_SLOT -> performWithdraw(gui, player, 10);
            case BankGui.WITHDRAW_64_SLOT -> performWithdraw(gui, player, 64);
            case BankGui.WITHDRAW_MAX_SLOT -> performWithdrawMax(gui, player);
            case BankGui.DEPOSIT_1_SLOT -> performDeposit(gui, player, 1);
            case BankGui.DEPOSIT_10_SLOT -> performDeposit(gui, player, 10);
            case BankGui.DEPOSIT_64_SLOT -> performDeposit(gui, player, 64);
            case BankGui.DEPOSIT_MAX_SLOT -> performDepositMax(gui, player);
            default -> {
                // Not a button. The click stays cancelled.
            }
        }
    }

    private void performWithdraw(BankGui gui, Player player, int amount) {
        BankService.Result result = service.withdraw(player, amount);
        gui.refresh();
        player.sendActionBar(withdrawFeedback(player, result, amount));
    }

    private void performWithdrawMax(BankGui gui, Player player) {
        BankService.Result result = service.withdrawMax(player);
        gui.refresh();
        player.sendActionBar(withdrawFeedback(player, result, 0L));
    }

    private void performDeposit(BankGui gui, Player player, int amount) {
        BankService.Result result = service.deposit(player, amount);
        gui.refresh();
        player.sendActionBar(depositFeedback(player, result, amount));
    }

    private void performDepositMax(BankGui gui, Player player) {
        BankService.Result result = service.depositMax(player);
        gui.refresh();
        player.sendActionBar(depositFeedback(player, result, 0L));
    }

    private Component withdrawFeedback(Player player, BankService.Result result, long requested) {
        long balance = economy.getBalance(player.getUniqueId());
        return switch (result.status()) {
            case SUCCESS -> config.component("bank-gui.messages.withdrawn",
                    actionResolvers(result.moved(), requested, balance, 0L, 0L));
            case NOT_ENOUGH_COINS -> config.component("bank-gui.messages.not-enough-coins",
                    actionResolvers(requested, requested, result.available(), 0L, 0L));
            case NOT_ENOUGH_SPACE -> config.component("bank-gui.messages.not-enough-space",
                    actionResolvers(requested, requested, balance, 0L, result.available()));
            case NO_COINS -> config.component("bank-gui.messages.no-coins",
                    actionResolvers(0L, 0L, balance, 0L, 0L));
            case NO_SPACE -> config.component("bank-gui.messages.inventory-full",
                    actionResolvers(0L, 0L, balance, 0L, 0L));
            default -> config.component("bank-gui.messages.action-failed");
        };
    }

    private Component depositFeedback(Player player, BankService.Result result, long requested) {
        long balance = economy.getBalance(player.getUniqueId());
        return switch (result.status()) {
            case SUCCESS -> config.component("bank-gui.messages.deposited",
                    actionResolvers(result.moved(), requested, balance, 0L, 0L));
            case NOT_ENOUGH_COINS -> config.component("bank-gui.messages.not-enough-physical-coins",
                    actionResolvers(requested, requested, balance, result.available(), 0L));
            case NO_ITEMS -> config.component("bank-gui.messages.no-physical-coins",
                    actionResolvers(0L, 0L, balance, 0L, 0L));
            case LIMIT_REACHED -> config.component("bank-gui.messages.limit-reached",
                    actionResolvers(requested, requested, balance, 0L, 0L));
            default -> config.component("bank-gui.messages.action-failed");
        };
    }

    private TagResolver[] actionResolvers(long amount, long requested, long balance, long physical, long space) {
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("amount", config.format(amount)));
        resolvers.add(Placeholder.unparsed("raw_amount", config.raw(amount)));
        resolvers.add(Placeholder.unparsed("unit", config.unit(amount)));
        resolvers.add(Placeholder.unparsed("unit_title", config.unitTitle(amount)));
        resolvers.add(Placeholder.unparsed("amount_unit", config.unit(amount)));
        resolvers.add(Placeholder.unparsed("amount_unit_title", config.unitTitle(amount)));
        resolvers.add(Placeholder.unparsed("requested", config.format(requested)));
        resolvers.add(Placeholder.unparsed("raw_requested", config.raw(requested)));
        resolvers.add(Placeholder.unparsed("requested_unit", config.unit(requested)));
        resolvers.add(Placeholder.unparsed("balance", config.format(balance)));
        resolvers.add(Placeholder.unparsed("raw_balance", config.raw(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit", config.unit(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit_title", config.unitTitle(balance)));
        resolvers.add(Placeholder.unparsed("physical", config.format(physical)));
        resolvers.add(Placeholder.unparsed("raw_physical", config.raw(physical)));
        resolvers.add(Placeholder.unparsed("physical_unit", config.unit(physical)));
        resolvers.add(Placeholder.unparsed("physical_unit_title", config.unitTitle(physical)));
        resolvers.add(Placeholder.unparsed("space", config.format(space)));
        resolvers.add(Placeholder.unparsed("raw_space", config.raw(space)));
        resolvers.add(Placeholder.unparsed("space_unit", config.unit(space)));
        return resolvers.toArray(TagResolver[]::new);
    }
}

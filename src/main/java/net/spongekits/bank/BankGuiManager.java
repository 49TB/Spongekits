package net.spongekits.bank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.economy.EconomyManager;
import net.spongekits.util.Text;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryView;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Opens bank menus, protects them from item theft and runs the button actions.
 */
public final class BankGuiManager implements Listener {

    private final EconomyManager economy;
    private final BankService service;
    /** Bank menus that are currently open, keyed by the owner's UUID. */
    private final Map<UUID, BankGui> openGuis = new HashMap<>();

    public BankGuiManager(EconomyManager economy, BankService service) {
        this.economy = economy;
        this.service = service;
    }

    /**
     * Creates and opens a fresh bank menu for a player.
     */
    public void open(Player player) {
        BankGui gui = new BankGui(player, economy, service);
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
        player.sendActionBar(withdrawFeedback(result, amount));
    }

    private void performWithdrawMax(BankGui gui, Player player) {
        BankService.Result result = service.withdrawMax(player);
        gui.refresh();
        player.sendActionBar(withdrawFeedback(result, 0L));
    }

    private void performDeposit(BankGui gui, Player player, int amount) {
        BankService.Result result = service.deposit(player, amount);
        gui.refresh();
        player.sendActionBar(depositFeedback(result, amount));
    }

    private void performDepositMax(BankGui gui, Player player) {
        BankService.Result result = service.depositMax(player);
        gui.refresh();
        player.sendActionBar(depositFeedback(result, 0L));
    }

    private static Component withdrawFeedback(BankService.Result result, long requested) {
        return switch (result.status()) {
            case SUCCESS -> Text.parse("<#FFE090>Withdrew <amount> <unit>.",
                    Placeholder.unparsed("amount", Text.amount(result.moved())),
                    Placeholder.unparsed("unit", Text.unit(result.moved())));
            case NOT_ENOUGH_COINS -> Text.parse("<red>You need <requested> <unit> to withdraw that. You have <balance>.</red>",
                    Placeholder.unparsed("requested", Text.amount(requested)),
                    Placeholder.unparsed("unit", Text.unit(requested)),
                    Placeholder.unparsed("balance", Text.amount(result.available())));
            case NOT_ENOUGH_SPACE -> Text.parse("<red>You need room for <requested> <unit>. You can only carry <space> more.</red>",
                    Placeholder.unparsed("requested", Text.amount(requested)),
                    Placeholder.unparsed("unit", Text.unit(requested)),
                    Placeholder.unparsed("space", Text.amount(result.available())));
            case NO_COINS -> Text.parse("<red>You do not have any coins to withdraw.</red>");
            case NO_SPACE -> Text.parse("<red>Your inventory is full.</red>");
            default -> Text.parse("<red>That action could not be completed.</red>");
        };
    }

    private static Component depositFeedback(BankService.Result result, long requested) {
        return switch (result.status()) {
            case SUCCESS -> Text.parse("<#FFE090>Deposited <amount> <unit>.",
                    Placeholder.unparsed("amount", Text.amount(result.moved())),
                    Placeholder.unparsed("unit", Text.unit(result.moved())));
            case NOT_ENOUGH_COINS -> Text.parse("<red>You need <requested> <unit> to deposit that. You have <physical> in your inventory.</red>",
                    Placeholder.unparsed("requested", Text.amount(requested)),
                    Placeholder.unparsed("unit", Text.unit(requested)),
                    Placeholder.unparsed("physical", Text.amount(result.available())));
            case NO_ITEMS -> Text.parse("<red>You do not have any coins to deposit.</red>");
            case LIMIT_REACHED -> Text.parse("<red>Your balance cannot hold that many coins.</red>");
            default -> Text.parse("<red>That action could not be completed.</red>");
        };
    }
}

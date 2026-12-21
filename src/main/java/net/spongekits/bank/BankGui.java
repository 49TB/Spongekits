package net.spongekits.bank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.economy.EconomyManager;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * The Sponge Bank chest menu. One instance belongs to one open menu of one player.
 *
 * <p>The menu uses the {@link InventoryHolder} pattern: every click in a view whose top
 * inventory is held by this class is cancelled by {@link BankGuiManager}. The balance item and
 * every button are redrawn by {@link #refresh()} after each action, so the display always
 * shows the current balance and inventory state.</p>
 *
 * <pre>
 * Row 1:  [ ] [ ] [ ] [ ] [Balance] [ ] [ ] [ ] [ ]
 * Row 2:  [W1] [W10] [W64] [WMax] [ | ] [D1] [D10] [D64] [DMax]
 * Row 3:  [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ]
 * </pre>
 */
public final class BankGui implements InventoryHolder {

    public static final int SIZE = 27;
    public static final int INFO_SLOT = 4;
    public static final int WITHDRAW_1_SLOT = 9;
    public static final int WITHDRAW_10_SLOT = 10;
    public static final int WITHDRAW_64_SLOT = 11;
    public static final int WITHDRAW_MAX_SLOT = 12;
    public static final int DIVIDER_SLOT = 13;
    public static final int DEPOSIT_1_SLOT = 14;
    public static final int DEPOSIT_10_SLOT = 15;
    public static final int DEPOSIT_64_SLOT = 16;
    public static final int DEPOSIT_MAX_SLOT = 17;

    private static final Component TITLE =
            Text.parse("<gradient:#FFE090:#FFC326><bold>Sponge Bank</bold></gradient>");
    private static final List<Integer> BORDER_SLOTS =
            List.of(0, 1, 2, 3, 5, 6, 7, 8, 18, 19, 20, 21, 22, 23, 24, 25, 26);

    private static final String GRADIENT_OPEN = "<gradient:#FFE090:#FFC326>";
    private static final String GRADIENT_CLOSE = "</gradient>";

    private final Player owner;
    private final UUID ownerId;
    private final EconomyManager economy;
    private final BankService service;
    private final Inventory inventory;

    public BankGui(Player owner, EconomyManager economy, BankService service) {
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
        this.economy = economy;
        this.service = service;
        this.inventory = Bukkit.createInventory(this, SIZE, TITLE);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Player getOwner() {
        return owner;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public boolean isOwner(Player player) {
        return ownerId.equals(player.getUniqueId());
    }

    /**
     * Opens this menu for its owner.
     */
    public void open() {
        owner.openInventory(inventory);
    }

    /**
     * Redraws every icon from the current balance and inventory. Only slots whose item
     * actually changed are updated, which avoids needless packets and tooltip flicker.
     */
    public void refresh() {
        long balance = economy.getBalance(ownerId);
        long physical = service.countPhysicalCoins(owner);
        int freeSpace = service.countFreeSpace(owner.getInventory());
        long maxWithdraw = Math.min(balance, (long) freeSpace);

        ItemStack border = createPane(Material.BLACK_STAINED_GLASS_PANE);
        for (int slot : BORDER_SLOTS) {
            setIfChanged(slot, border);
        }
        setIfChanged(DIVIDER_SLOT, createPane(Material.GRAY_STAINED_GLASS_PANE));

        setIfChanged(INFO_SLOT, createInfoItem(balance, physical));

        setIfChanged(WITHDRAW_1_SLOT, createWithdrawButton(1, balance, freeSpace));
        setIfChanged(WITHDRAW_10_SLOT, createWithdrawButton(10, balance, freeSpace));
        setIfChanged(WITHDRAW_64_SLOT, createWithdrawButton(64, balance, freeSpace));
        setIfChanged(WITHDRAW_MAX_SLOT, createWithdrawMaxButton(balance, freeSpace, maxWithdraw));

        setIfChanged(DEPOSIT_1_SLOT, createDepositButton(1, physical));
        setIfChanged(DEPOSIT_10_SLOT, createDepositButton(10, physical));
        setIfChanged(DEPOSIT_64_SLOT, createDepositButton(64, physical));
        setIfChanged(DEPOSIT_MAX_SLOT, createDepositMaxButton(physical));
    }

    private void setIfChanged(int slot, ItemStack item) {
        ItemStack current = inventory.getItem(slot);
        if (current != null && current.isSimilar(item)) {
            return;
        }
        inventory.setItem(slot, item);
    }

    private static ItemStack createPane(Material material) {
        ItemStack pane = new ItemStack(material);
        pane.editMeta(meta -> {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
        });
        return pane;
    }

    private static ItemStack createInfoItem(long balance, long physical) {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        item.editMeta(meta -> {
            meta.displayName(Text.parse("<!italic><gradient:#FFE090:#FFC326><bold>Bank Balance</bold></gradient>"));
            meta.lore(List.of(
                    Text.parse("<!italic><#555555>| <gray>Virtual balance: <#FFE090><balance> <unit>",
                            Placeholder.unparsed("balance", Text.amount(balance)),
                            Placeholder.unparsed("unit", Text.unit(balance))),
                    Text.parse("<!italic><#555555>| <gray>Coins in inventory: <#FFE090><physical>",
                            Placeholder.unparsed("physical", Text.amount(physical))),
                    Component.empty(),
                    Text.parse("<!italic><#555555>| <gray>Withdraw coins to carry them as items.")));
        });
        return item;
    }

    private static ItemStack createWithdrawButton(int amount, long balance, int freeSpace) {
        String status;
        if (balance < amount) {
            status = "<!italic><red>You do not have enough coins.</red>";
        } else if (freeSpace < amount) {
            status = "<!italic><red>Not enough inventory space.</red>";
        } else {
            status = "<!italic><green>Click to withdraw.</green>";
        }
        String amountText = Text.amount(amount);
        String unitText = Text.unit(amount);
        return createButton(Material.GOLD_NUGGET, "Withdraw " + amountText + " " + titleUnit(amount), List.of(
                Text.parse("<!italic><#555555>| <gray>Receive <white><amount></white> physical <unit>.",
                        Placeholder.unparsed("amount", amountText),
                        Placeholder.unparsed("unit", unitText)),
                Text.parse("<!italic><#555555>| <gray>Cost: <#FFE090><amount> <unit>",
                        Placeholder.unparsed("amount", amountText),
                        Placeholder.unparsed("unit", unitText)),
                Component.empty(),
                Text.parse(status)));
    }

    private static ItemStack createWithdrawMaxButton(long balance, int freeSpace, long maxWithdraw) {
        String status;
        if (balance <= 0L) {
            status = "<!italic><red>You do not have any coins.</red>";
        } else if (freeSpace <= 0) {
            status = "<!italic><red>Your inventory is full.</red>";
        } else {
            status = "<!italic><green>Click to withdraw.</green>";
        }
        return createButton(Material.GOLD_BLOCK, "Withdraw Max", List.of(
                Text.parse("<!italic><#555555>| <gray>Withdraw as many coins as you can carry."),
                Text.parse("<!italic><#555555>| <gray>You will receive: <#FFE090><max> <unit>",
                        Placeholder.unparsed("max", Text.amount(maxWithdraw)),
                        Placeholder.unparsed("unit", Text.unit(maxWithdraw))),
                Component.empty(),
                Text.parse(status)));
    }

    private static ItemStack createDepositButton(int amount, long physical) {
        String status = physical >= amount
                ? "<!italic><green>Click to deposit.</green>"
                : "<!italic><red>You do not have enough coins.</red>";
        String amountText = Text.amount(amount);
        String unitText = Text.unit(amount);
        return createButton(Material.GOLD_INGOT, "Deposit " + amountText + " " + titleUnit(amount), List.of(
                Text.parse("<!italic><#555555>| <gray>Deposit <white><amount></white> physical <unit> into your bank.",
                        Placeholder.unparsed("amount", amountText),
                        Placeholder.unparsed("unit", unitText)),
                Text.parse("<!italic><#555555>| <gray>Coins in inventory: <#FFE090><physical>",
                        Placeholder.unparsed("physical", Text.amount(physical))),
                Component.empty(),
                Text.parse(status)));
    }

    private static ItemStack createDepositMaxButton(long physical) {
        Component status = physical <= 0L
                ? Text.parse("<!italic><red>You do not have any coins to deposit.</red>")
                : Text.parse("<!italic><green>Click to deposit <physical> <unit>.</green>",
                        Placeholder.unparsed("physical", Text.amount(physical)),
                        Placeholder.unparsed("unit", Text.unit(physical)));
        return createButton(Material.HOPPER, "Deposit Max", List.of(
                Text.parse("<!italic><#555555>| <gray>Deposit every physical coin in your inventory."),
                Text.parse("<!italic><#555555>| <gray>Coins ready to deposit: <#FFE090><physical>",
                        Placeholder.unparsed("physical", Text.amount(physical))),
                Component.empty(),
                status));
    }

    private static String titleUnit(int amount) {
        return amount == 1 ? "Coin" : "Coins";
    }

    /**
     * Builds a button icon. The name is plain internal text, never user input.
     */
    private static ItemStack createButton(Material material, String name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Text.parse("<!italic><bold>" + GRADIENT_OPEN + name + GRADIENT_CLOSE + "</bold>"));
            meta.lore(lore);
        });
        return item;
    }
}

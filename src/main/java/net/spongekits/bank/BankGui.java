package net.spongekits.bank;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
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

    private static final List<Integer> BORDER_SLOTS =
            List.of(0, 1, 2, 3, 5, 6, 7, 8, 18, 19, 20, 21, 22, 23, 24, 25, 26);

    private final Player owner;
    private final UUID ownerId;
    private final EconomyManager economy;
    private final BankService service;
    private final PluginConfig config;
    private final Inventory inventory;

    public BankGui(Player owner, EconomyManager economy, BankService service, PluginConfig config) {
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
        this.economy = economy;
        this.service = service;
        this.config = config;
        this.inventory = Bukkit.createInventory(this, SIZE,
                config.component("bank-gui.title", Placeholder.unparsed("player", owner.getName())));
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

        setIfChanged(INFO_SLOT, createInfoItem(balance, physical, freeSpace));

        setIfChanged(WITHDRAW_1_SLOT, createWithdrawButton("withdraw-1", 1, balance, freeSpace));
        setIfChanged(WITHDRAW_10_SLOT, createWithdrawButton("withdraw-10", 10, balance, freeSpace));
        setIfChanged(WITHDRAW_64_SLOT, createWithdrawButton("withdraw-64", 64, balance, freeSpace));
        setIfChanged(WITHDRAW_MAX_SLOT, createWithdrawMaxButton(balance, physical, freeSpace, maxWithdraw));

        setIfChanged(DEPOSIT_1_SLOT, createDepositButton("deposit-1", 1, balance, physical, freeSpace));
        setIfChanged(DEPOSIT_10_SLOT, createDepositButton("deposit-10", 10, balance, physical, freeSpace));
        setIfChanged(DEPOSIT_64_SLOT, createDepositButton("deposit-64", 64, balance, physical, freeSpace));
        setIfChanged(DEPOSIT_MAX_SLOT, createDepositMaxButton(balance, physical, freeSpace));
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

    private ItemStack createInfoItem(long balance, long physical, int freeSpace) {
        TagResolver[] resolvers = baseResolvers(balance, balance, physical, freeSpace);
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent("bank-gui.balance-item.name", resolvers));
            meta.lore(config.itemLore("bank-gui.balance-item.lore", resolvers));
        });
        return item;
    }

    private ItemStack createWithdrawButton(String key, int amount, long balance, int freeSpace) {
        String statusKey;
        if (balance < amount) {
            statusKey = "bank-gui.status.not-enough-coins";
        } else if (freeSpace < amount) {
            statusKey = "bank-gui.status.not-enough-space";
        } else {
            statusKey = "bank-gui.status.click-withdraw";
        }
        return createButton(Material.GOLD_NUGGET, "bank-gui." + key, amount, balance, 0L, freeSpace, statusKey);
    }

    private ItemStack createWithdrawMaxButton(long balance, long physical, int freeSpace, long maxWithdraw) {
        String statusKey;
        if (balance <= 0L) {
            statusKey = "bank-gui.status.no-coins";
        } else if (freeSpace <= 0) {
            statusKey = "bank-gui.status.inventory-full";
        } else {
            statusKey = "bank-gui.status.click-withdraw";
        }
        return createButton(Material.GOLD_BLOCK, "bank-gui.withdraw-max", maxWithdraw, balance, physical, freeSpace, statusKey);
    }

    private ItemStack createDepositButton(String key, int amount, long balance, long physical, int freeSpace) {
        String statusKey = physical >= amount
                ? "bank-gui.status.click-deposit"
                : "bank-gui.status.not-enough-coins";
        return createButton(Material.GOLD_INGOT, "bank-gui." + key, amount, balance, physical, freeSpace, statusKey);
    }

    private ItemStack createDepositMaxButton(long balance, long physical, int freeSpace) {
        String statusKey = physical <= 0L
                ? "bank-gui.status.no-coins-to-deposit"
                : "bank-gui.status.deposit-ready";
        return createButton(Material.HOPPER, "bank-gui.deposit-max", physical, balance, physical, freeSpace, statusKey);
    }

    private ItemStack createButton(Material material, String path, long primaryAmount, long balance,
                                   long physical, int freeSpace, String statusPath) {
        TagResolver[] base = baseResolvers(primaryAmount, balance, physical, freeSpace);
        Component status = config.itemComponent(statusPath, base);
        TagResolver[] resolvers = new TagResolver[base.length + 1];
        System.arraycopy(base, 0, resolvers, 0, base.length);
        resolvers[base.length] = Placeholder.component("status", status);
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent(path + ".name", resolvers));
            meta.lore(config.itemLore(path + ".lore", resolvers));
        });
        return item;
    }

    private TagResolver[] baseResolvers(long primaryAmount, long balance, long physical, int freeSpace) {
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("player", owner.getName()));
        resolvers.add(Placeholder.unparsed("amount", config.format(primaryAmount)));
        resolvers.add(Placeholder.unparsed("raw_amount", config.raw(primaryAmount)));
        resolvers.add(Placeholder.unparsed("unit", config.unit(primaryAmount)));
        resolvers.add(Placeholder.unparsed("unit_title", config.unitTitle(primaryAmount)));
        resolvers.add(Placeholder.unparsed("amount_unit", config.unit(primaryAmount)));
        resolvers.add(Placeholder.unparsed("amount_unit_title", config.unitTitle(primaryAmount)));
        resolvers.add(Placeholder.unparsed("max_withdraw", config.format(primaryAmount)));
        resolvers.add(Placeholder.unparsed("raw_max_withdraw", config.raw(primaryAmount)));
        resolvers.add(Placeholder.unparsed("balance", config.formatBalance(balance)));
        resolvers.add(Placeholder.unparsed("raw_balance", config.raw(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit", config.unit(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit_title", config.unitTitle(balance)));
        resolvers.add(Placeholder.unparsed("physical", config.format(physical)));
        resolvers.add(Placeholder.unparsed("raw_physical", config.raw(physical)));
        resolvers.add(Placeholder.unparsed("physical_unit", config.unit(physical)));
        resolvers.add(Placeholder.unparsed("physical_unit_title", config.unitTitle(physical)));
        resolvers.add(Placeholder.unparsed("free_space", config.format(freeSpace)));
        resolvers.add(Placeholder.unparsed("raw_free_space", Long.toString(freeSpace)));
        return resolvers.toArray(TagResolver[]::new);
    }
}

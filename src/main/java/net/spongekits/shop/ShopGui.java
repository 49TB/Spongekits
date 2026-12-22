package net.spongekits.shop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.util.Text;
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
 * The Sponge Shop chest menu. One instance belongs to one open menu of one player.
 *
 * <p>The menu has two views. The main view (4 rows) shows the six categories in a centered
 * grid. A category view (6 rows) shows up to 45 offers in slots 0 to 44 and the navigation
 * bar in slots 45 to 53: previous page (45), back to categories (48), balance (49) and next
 * page (53). Every view shows the player's balance in the bottom bar.</p>
 *
 * <p>Turning a page or opening a category creates a new inventory so the title can show the
 * new page and category. The menu does not check clicks itself; {@link ShopGuiManager} owns
 * all menus and protects them from item theft.</p>
 */
public final class ShopGui implements InventoryHolder {

    public enum View {
        MAIN,
        CATEGORY
    }

    /** Main menu size: 4 rows. */
    public static final int MAIN_SIZE = 36;
    /** Categories shown on one main menu page. */
    public static final int MAIN_CATEGORIES_PER_PAGE = 6;
    /** Centered category slots in the main menu: columns 1, 4 and 7 on rows 2 and 3. */
    public static final int[] MAIN_CATEGORY_SLOTS = {10, 13, 16, 19, 22, 25};
    public static final int MAIN_PREVIOUS_SLOT = 29;
    public static final int MAIN_BALANCE_SLOT = 31;
    public static final int MAIN_NEXT_SLOT = 33;

    /** Category menu size: 6 rows. */
    public static final int SIZE = 54;
    /** Offers per category page: the top 5 rows. */
    public static final int PAGE_SIZE = 45;
    public static final int PREVIOUS_SLOT = 45;
    public static final int BACK_SLOT = 48;
    public static final int BALANCE_SLOT = 49;
    public static final int NEXT_SLOT = 53;

    private static final Material FILLER_MATERIAL = Material.BLACK_STAINED_GLASS_PANE;
    private static final Material BALANCE_MATERIAL = Material.SUNFLOWER;
    private static final Material NAV_MATERIAL = Material.ARROW;
    private static final Material BACK_MATERIAL = Material.DARK_OAK_DOOR;

    private final Player owner;
    private final UUID ownerId;
    private final EconomyManager economy;
    private final ShopConfig shopConfig;
    private final PluginConfig config;

    private Inventory inventory;
    private View view = View.MAIN;
    private int page = 1;
    private int totalPages = 1;
    private int categoryIndex = -1;
    private int lastMainPage = 1;
    private boolean closed;

    public ShopGui(Player owner, EconomyManager economy, ShopConfig shopConfig, PluginConfig config) {
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
        this.economy = economy;
        this.shopConfig = shopConfig;
        this.config = config;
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

    public View getView() {
        return view;
    }

    public int getPage() {
        return page;
    }

    public int getTotalPages() {
        return totalPages;
    }

    public int getCategoryIndex() {
        return categoryIndex;
    }

    public int getLastMainPage() {
        return lastMainPage;
    }

    /** Opens this menu for its owner. Call {@link #showMain(int, boolean)} first. */
    public void open() {
        closed = false;
        owner.openInventory(inventory);
    }

    /** Marks this menu as closed so late page changes do not reopen it. */
    public void markClosed() {
        closed = true;
    }

    /**
     * Shows the main category menu, creating a new inventory with the configured title.
     *
     * @param requestedPage the main menu page to show
     * @param reopen whether to open the new inventory for the owner
     */
    public void showMain(int requestedPage, boolean reopen) {
        int categoryCount = shopConfig.getCategories().size();
        totalPages = Math.max(1, (categoryCount + MAIN_CATEGORIES_PER_PAGE - 1) / MAIN_CATEGORIES_PER_PAGE);
        page = clamp(requestedPage, 1, totalPages);
        lastMainPage = page;
        view = View.MAIN;
        categoryIndex = -1;
        inventory = Bukkit.createInventory(this, MAIN_SIZE, createTitle());
        render();
        reopenIfOpen(reopen);
    }

    /**
     * Shows a category page, creating a new inventory with the configured title.
     *
     * @param index the category index in {@code shop.yml}
     * @param requestedPage the category page to show
     * @param reopen whether to open the new inventory for the owner
     */
    public void showCategory(int index, int requestedPage, boolean reopen) {
        List<ShopCategory> categories = shopConfig.getCategories();
        if (categories.isEmpty()) {
            showMain(1, reopen);
            return;
        }
        categoryIndex = clamp(index, 0, categories.size() - 1);
        ShopCategory category = categories.get(categoryIndex);
        int itemCount = category.items().size();
        totalPages = Math.max(1, (itemCount + PAGE_SIZE - 1) / PAGE_SIZE);
        page = clamp(requestedPage, 1, totalPages);
        view = View.CATEGORY;
        inventory = Bukkit.createInventory(this, SIZE, createTitle());
        render();
        reopenIfOpen(reopen);
    }

    private void reopenIfOpen(boolean reopen) {
        if (reopen && !closed && owner.isOnline()
                && owner.getOpenInventory().getTopInventory().getHolder() == this) {
            owner.openInventory(inventory);
        }
    }

    /** Rebuilds the open menu after {@code /sponge reload}, keeping the current view and page. */
    public void reloadDisplay() {
        if (closed || inventory == null || !owner.isOnline()
                || owner.getOpenInventory().getTopInventory().getHolder() != this) {
            return;
        }
        if (view == View.MAIN) {
            showMain(page, true);
        } else {
            showCategory(categoryIndex, page, true);
        }
    }

    /** Redraws the current page in the current inventory, for example after a purchase. */
    public void refresh() {
        if (closed || inventory == null) {
            return;
        }
        render();
    }

    /** Updates only the balance indicator. Runs on a short timer while the menu is open. */
    public void refreshBalance() {
        if (closed || inventory == null) {
            return;
        }
        int slot = view == View.MAIN ? MAIN_BALANCE_SLOT : BALANCE_SLOT;
        ItemStack current = inventory.getItem(slot);
        ItemStack item = createBalanceItem();
        if (current == null || !current.isSimilar(item)) {
            inventory.setItem(slot, item);
        }
    }

    /**
     * Returns the offer shown in a category slot, or {@code null} when the slot is empty or
     * is not an offer slot.
     */
    public ShopItem itemAtSlot(int slot) {
        if (view != View.CATEGORY || slot < 0 || slot >= PAGE_SIZE) {
            return null;
        }
        ShopCategory category = currentCategory();
        if (category == null) {
            return null;
        }
        int index = (page - 1) * PAGE_SIZE + slot;
        if (index < 0 || index >= category.items().size()) {
            return null;
        }
        return category.items().get(index);
    }

    /** Returns the position of a main menu slot in {@link #MAIN_CATEGORY_SLOTS}, or -1. */
    public static int categorySlotPosition(int slot) {
        for (int i = 0; i < MAIN_CATEGORY_SLOTS.length; i++) {
            if (MAIN_CATEGORY_SLOTS[i] == slot) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        ItemStack filler = createPane();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, filler);
        }
        if (view == View.MAIN) {
            renderMain();
        } else {
            renderCategory();
        }
    }

    private void renderMain() {
        List<ShopCategory> categories = shopConfig.getCategories();
        int from = (page - 1) * MAIN_CATEGORIES_PER_PAGE;
        for (int position = 0; position < MAIN_CATEGORY_SLOTS.length; position++) {
            int index = from + position;
            if (index >= categories.size()) {
                break;
            }
            inventory.setItem(MAIN_CATEGORY_SLOTS[position], createCategoryIcon(categories.get(index)));
        }
        inventory.setItem(MAIN_BALANCE_SLOT, createBalanceItem());
        if (page > 1) {
            inventory.setItem(MAIN_PREVIOUS_SLOT, createNavButton("shop-gui.previous-page", page - 1));
        }
        if (page < totalPages) {
            inventory.setItem(MAIN_NEXT_SLOT, createNavButton("shop-gui.next-page", page + 1));
        }
    }

    private void renderCategory() {
        ShopCategory category = currentCategory();
        if (category == null) {
            return;
        }
        int from = (page - 1) * PAGE_SIZE;
        for (int position = 0; position < PAGE_SIZE; position++) {
            int index = from + position;
            if (index >= category.items().size()) {
                break;
            }
            inventory.setItem(position, createItemDisplay(category.items().get(index), category));
        }
        if (page > 1) {
            inventory.setItem(PREVIOUS_SLOT, createNavButton("shop-gui.previous-page", page - 1));
        }
        inventory.setItem(BACK_SLOT, createBackButton());
        inventory.setItem(BALANCE_SLOT, createBalanceItem());
        if (page < totalPages) {
            inventory.setItem(NEXT_SLOT, createNavButton("shop-gui.next-page", page + 1));
        }
    }

    private Component createTitle() {
        TagResolver[] base = baseResolvers();
        if (view == View.MAIN) {
            return config.component("shop-gui.main-title", base);
        }
        ShopCategory category = currentCategory();
        Component categoryName = category == null ? Component.empty() : Text.parseItem(category.displayName());
        TagResolver[] resolvers = new TagResolver[base.length + 1];
        System.arraycopy(base, 0, resolvers, 0, base.length);
        resolvers[base.length] = Placeholder.component("category", categoryName);
        return config.component("shop-gui.category-title", resolvers);
    }

    private static ItemStack createPane() {
        ItemStack pane = new ItemStack(FILLER_MATERIAL);
        pane.editMeta(meta -> {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
        });
        return pane;
    }

    private TagResolver[] baseResolvers() {
        return new TagResolver[]{
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages))
        };
    }

    private ItemStack createBalanceItem() {
        long balance = economy.getBalance(ownerId);
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("balance", config.formatBalance(balance)),
                Placeholder.unparsed("raw_balance", config.raw(balance)),
                Placeholder.unparsed("unit", config.unit(balance)),
                Placeholder.unparsed("unit_title", config.unitTitle(balance)),
                Placeholder.unparsed("balance_unit", config.unit(balance)),
                Placeholder.unparsed("balance_unit_title", config.unitTitle(balance))
        };
        ItemStack item = new ItemStack(BALANCE_MATERIAL);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent("shop-gui.balance-item.name", resolvers));
            meta.lore(config.itemLore("shop-gui.balance-item.lore", resolvers));
        });
        return item;
    }

    private ItemStack createNavButton(String path, int targetPage) {
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(targetPage)),
                Placeholder.unparsed("current_page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages))
        };
        ItemStack item = new ItemStack(NAV_MATERIAL);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent(path + ".name", resolvers));
            meta.lore(config.itemLore(path + ".lore", resolvers));
        });
        return item;
    }

    private ItemStack createBackButton() {
        String categoryPlain = currentCategory() == null ? "" : currentCategory().plainName();
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("category", categoryPlain),
                Placeholder.unparsed("category_name", categoryPlain),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages))
        };
        ItemStack item = new ItemStack(BACK_MATERIAL);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent("shop-gui.back-button.name", resolvers));
            meta.lore(config.itemLore("shop-gui.back-button.lore", resolvers));
        });
        return item;
    }

    private ItemStack createCategoryIcon(ShopCategory category) {
        String plain = category.plainName();
        int itemCount = category.items().size();
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("category", plain),
                Placeholder.unparsed("category_name", plain),
                Placeholder.unparsed("items", config.format(itemCount)),
                Placeholder.unparsed("raw_items", Integer.toString(itemCount)),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages))
        };
        ItemStack icon = category.createIcon(resolvers);
        List<String> extra = config.stringList("shop-gui.category-extra-lore");
        if (!extra.isEmpty()) {
            icon.editMeta(meta -> {
                List<Component> lines = new ArrayList<>();
                List<Component> baseLore = meta.lore();
                if (baseLore != null) {
                    lines.addAll(baseLore);
                }
                for (String line : extra) {
                    lines.add(Text.parseItem(line, resolvers));
                }
                meta.lore(lines);
            });
        }
        return icon;
    }

    private ItemStack createItemDisplay(ShopItem item, ShopCategory category) {
        long balance = economy.getBalance(ownerId);
        TagResolver[] resolvers = itemResolvers(item, category, balance);
        boolean affordable = balance >= item.price();
        ItemStack display = item.createItem(resolvers);
        List<String> extra = List.of(
                config.string("shop-gui.item.price-lore"),
                config.string(affordable ? "shop-gui.item.buy-lore" : "shop-gui.item.not-enough-lore"));
        display.editMeta(meta -> {
            List<Component> lines = new ArrayList<>();
            List<Component> baseLore = meta.lore();
            if (baseLore != null) {
                lines.addAll(baseLore);
            }
            boolean added = false;
            for (String line : extra) {
                if (line == null || line.isEmpty()) {
                    continue;
                }
                if (!added && !lines.isEmpty()) {
                    lines.add(Component.empty());
                }
                lines.add(Text.parseItem(line, resolvers));
                added = true;
            }
            if (!lines.isEmpty()) {
                meta.lore(lines);
            }
        });
        return display;
    }

    private TagResolver[] itemResolvers(ShopItem item, ShopCategory category, long balance) {
        String plainItem = item.plainName();
        String plainCategory = category.plainName();
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("player", owner.getName()));
        resolvers.add(Placeholder.unparsed("page", Integer.toString(page)));
        resolvers.add(Placeholder.unparsed("max_page", Integer.toString(totalPages)));
        resolvers.add(Placeholder.unparsed("item", plainItem));
        resolvers.add(Placeholder.unparsed("item_name", plainItem));
        resolvers.add(Placeholder.unparsed("amount", Integer.toString(item.amount())));
        resolvers.add(Placeholder.unparsed("raw_amount", Integer.toString(item.amount())));
        resolvers.add(Placeholder.unparsed("category", plainCategory));
        resolvers.add(Placeholder.unparsed("category_name", plainCategory));
        resolvers.add(Placeholder.unparsed("price", config.format(item.price())));
        resolvers.add(Placeholder.unparsed("raw_price", config.raw(item.price())));
        resolvers.add(Placeholder.unparsed("price_unit", config.unit(item.price())));
        resolvers.add(Placeholder.unparsed("price_unit_title", config.unitTitle(item.price())));
        resolvers.add(Placeholder.unparsed("unit", config.unit(item.price())));
        resolvers.add(Placeholder.unparsed("unit_title", config.unitTitle(item.price())));
        resolvers.add(Placeholder.unparsed("balance", config.formatBalance(balance)));
        resolvers.add(Placeholder.unparsed("raw_balance", config.raw(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit", config.unit(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit_title", config.unitTitle(balance)));
        return resolvers.toArray(TagResolver[]::new);
    }

    private ShopCategory currentCategory() {
        List<ShopCategory> categories = shopConfig.getCategories();
        if (categoryIndex < 0 || categoryIndex >= categories.size()) {
            return null;
        }
        return categories.get(categoryIndex);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}

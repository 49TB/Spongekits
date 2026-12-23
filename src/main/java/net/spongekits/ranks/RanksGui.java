package net.spongekits.ranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Rank Info chest menu opened by {@code /sponge ranks}.
 *
 * <p>The menu has 3 rows (27 slots). Slots 10, 12, 14 and 16 hold the Iron, Gold, Diamond and
 * Sponge rank items, and every other slot holds a {@code /BUY} filler pane. Every title, item
 * name, lore line, material, slot, glint toggle and click URL comes from {@code ranks-gui} in
 * {@code config.yml}.</p>
 *
 * <p>The menu uses the {@link InventoryHolder} pattern: every click and drag in a view whose top
 * inventory is held by this class is cancelled by {@link RanksGuiManager}. Clicking a rank item
 * or a filler pane closes the menu and sends the configured clickable store link.</p>
 */
public final class RanksGui implements InventoryHolder {

    /** Menu size: 3 rows. */
    public static final int SIZE = 27;
    /** Rank key used by the {rank} placeholder when a filler pane is clicked. */
    public static final String FILLER_RANK_KEY = "buy";

    private static final String ITEMS_PATH = "ranks-gui.items.";
    private static final String FILLER_PATH = "ranks-gui.filler";
    private static final String DEFAULT_STORE_URL = "https://spongekits.net";
    private static final String DEFAULT_FILLER_MATERIAL = "BLACK_STAINED_GLASS_PANE";

    /** Default slot and material of the four rank items. */
    private static final List<RankDefault> RANK_DEFAULTS = List.of(
            new RankDefault("iron", 10, Material.IRON_INGOT),
            new RankDefault("gold", 12, Material.GOLD_INGOT),
            new RankDefault("diamond", 14, Material.DIAMOND),
            new RankDefault("sponge", 16, Material.SPONGE));

    private final Player owner;
    private final UUID ownerId;
    private final PluginConfig config;
    /** Store URL opened by clicking each slot, keyed by slot. */
    private final Map<Integer, String> slotUrls = new HashMap<>();
    /** Rank key used by {rank} for each slot ("buy" for filler panes). */
    private final Map<Integer, String> slotRanks = new HashMap<>();
    private Inventory inventory;
    private String storeUrl = DEFAULT_STORE_URL;
    private boolean closed;

    public RanksGui(Player owner, PluginConfig config) {
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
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

    /** Returns the store URL opened when the given slot is clicked. */
    public String urlForSlot(int slot) {
        return slotUrls.getOrDefault(slot, storeUrl);
    }

    /** Returns the rank key for the given slot: iron, gold, diamond, sponge or buy. */
    public String rankForSlot(int slot) {
        return slotRanks.getOrDefault(slot, FILLER_RANK_KEY);
    }

    /** Builds the inventory with the current config texts and opens it for its owner. */
    public void open() {
        closed = false;
        inventory = buildInventory();
        owner.openInventory(inventory);
    }

    /** Rebuilds the menu after {@code /sponge reload} and reopens it when it is still shown. */
    public void reloadDisplay() {
        if (closed || inventory == null || !owner.isOnline()
                || owner.getOpenInventory().getTopInventory().getHolder() != this) {
            return;
        }
        inventory = buildInventory();
        owner.openInventory(inventory);
    }

    /** Marks this menu as closed so a late reload does not reopen it. */
    public void markClosed() {
        closed = true;
    }

    private Inventory buildInventory() {
        slotUrls.clear();
        slotRanks.clear();
        storeUrl = safeUrl(config.string("ranks-gui.store-url", DEFAULT_STORE_URL), DEFAULT_STORE_URL);
        TagResolver[] resolvers = {Placeholder.unparsed("player", owner.getName())};
        // Read fresh on every open; Text.parse accepts MiniMessage tags and legacy color codes.
        String title = config.string("ranks-gui.title");
        Inventory menu = Bukkit.createInventory(this, SIZE, Text.parse(title, resolvers));

        // Every slot starts as a clickable /BUY filler pane.
        Material fillerMaterial = matchMaterial(config.string(FILLER_PATH + ".material", DEFAULT_FILLER_MATERIAL),
                Material.BLACK_STAINED_GLASS_PANE);
        Component fillerName = Text.parseItem(config.string(FILLER_PATH + ".name"), resolvers);
        List<Component> fillerLore = itemLore(FILLER_PATH + ".lore", resolvers);
        for (int slot = 0; slot < SIZE; slot++) {
            ItemStack pane = new ItemStack(fillerMaterial);
            pane.editMeta(meta -> {
                meta.displayName(fillerName);
                if (!fillerLore.isEmpty()) {
                    meta.lore(fillerLore);
                }
            });
            menu.setItem(slot, pane);
            slotUrls.put(slot, storeUrl);
            slotRanks.put(slot, FILLER_RANK_KEY);
        }

        // The four rank items replace the filler panes in their configured slots.
        for (RankDefault rank : RANK_DEFAULTS) {
            String path = ITEMS_PATH + rank.key() + ".";
            int slot = config.getInt(path + "slot", rank.slot());
            if (slot < 0 || slot >= SIZE) {
                continue;
            }
            Material material = matchMaterial(config.string(path + "material", rank.material().name()), rank.material());
            Component name = Text.parseItem(config.string(path + "name"), resolvers);
            List<Component> lore = itemLore(path + "lore", resolvers);
            boolean glint = config.getBoolean(path + "glint", true);
            ItemStack item = new ItemStack(material);
            item.editMeta(meta -> {
                meta.displayName(name);
                if (!lore.isEmpty()) {
                    meta.lore(lore);
                }
                if (glint) {
                    meta.setEnchantmentGlintOverride(true);
                }
            });
            menu.setItem(slot, item);
            String rankUrl = config.string(path + "url", "");
            slotUrls.put(slot, safeUrl(rankUrl, storeUrl));
            slotRanks.put(slot, rank.key());
        }
        return menu;
    }

    private List<Component> itemLore(String path, TagResolver[] resolvers) {
        List<String> lines = config.stringList(path);
        List<Component> lore = new ArrayList<>(lines.size());
        for (String line : lines) {
            lore.add(Text.parseItem(line, resolvers));
        }
        return lore;
    }

    private static Material matchMaterial(String name, Material fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        Material material = Material.matchMaterial(name.trim());
        return material != null && material.isItem() && !material.isAir() ? material : fallback;
    }

    /** Accepts only http and https links so ClickEvent.openUrl never fails at click time. */
    private static String safeUrl(String raw, String fallback) {
        String candidate = raw == null ? "" : raw.trim();
        if (candidate.isEmpty()) {
            return fallback;
        }
        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme();
            if (scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return candidate;
            }
        } catch (IllegalArgumentException ignored) {
            // Fall back to the default store URL.
        }
        return fallback;
    }

    private record RankDefault(String key, int slot, Material material) {
    }
}

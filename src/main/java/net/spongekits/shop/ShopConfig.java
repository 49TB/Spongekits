package net.spongekits.shop;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.spongekits.economy.EconomyManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionType;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

/**
 * Loads the shop categories and items from {@code shop.yml}.
 *
 * <p>The bundled {@code shop.yml} is read first, so a broken or missing file never leaves the
 * shop empty. {@link #reload()} reads the server's {@code plugins/SpongeKits/shop.yml}. When
 * the file cannot be read, the previous shop stays active.</p>
 */
public final class ShopConfig {

    private final Plugin plugin;
    private final Registry<Enchantment> enchantmentRegistry;
    private List<ShopCategory> categories = List.of();

    public ShopConfig(Plugin plugin) {
        this.plugin = plugin;
        this.enchantmentRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        loadBundledDefaults();
    }

    public List<ShopCategory> getCategories() {
        return categories;
    }

    /**
     * Reads {@code shop.yml} again. On failure the previous shop stays active.
     *
     * @return {@code true} when the new file was loaded
     */
    public boolean reload() {
        File file = new File(plugin.getDataFolder(), "shop.yml");
        if (!file.exists()) {
            try {
                plugin.saveResource("shop.yml", false);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not write the default shop.yml", e);
                return false;
            }
        }
        YamlConfiguration loaded = new YamlConfiguration();
        try {
            loaded.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load shop.yml. Keeping the previous shop.", e);
            return false;
        }
        categories = List.copyOf(parse(loaded, "shop.yml"));
        plugin.getLogger().info("Loaded " + categories.size() + " shop categories with " + countItems() + " items.");
        return true;
    }

    private void loadBundledDefaults() {
        try (InputStream in = plugin.getResource("shop.yml")) {
            if (in == null) {
                return;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
            categories = List.copyOf(parse(yaml, "bundled shop.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not read the bundled default shop.yml", e);
        }
    }

    private int countItems() {
        int total = 0;
        for (ShopCategory category : categories) {
            total += category.items().size();
        }
        return total;
    }

    // ------------------------------------------------------------------ parsing

    private List<ShopCategory> parse(YamlConfiguration yaml, String source) {
        ConfigurationSection root = yaml.getConfigurationSection("categories");
        if (root == null) {
            return List.of();
        }
        List<ShopCategory> parsed = new ArrayList<>();
        for (String id : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(id);
            if (section == null) {
                warn("Skipping shop category '" + id + "' in " + source + ": expected a section.");
                continue;
            }
            String iconName = section.getString("icon");
            Material icon = iconName == null ? null : Material.matchMaterial(iconName);
            if (icon == null || !icon.isItem() || icon.isAir()) {
                warn("Skipping shop category '" + id + "' in " + source + ": unknown icon material '" + iconName + "'.");
                continue;
            }
            String displayName = section.getString("display-name");
            if (displayName == null || displayName.isBlank()) {
                displayName = prettify(id);
            }
            List<String> lore = section.getStringList("lore");
            List<ShopItem> items = new ArrayList<>();
            List<Map<?, ?>> rawItems = section.getMapList("items");
            for (int index = 0; index < rawItems.size(); index++) {
                ShopItem item = parseItem(id, index, rawItems.get(index), source);
                if (item != null) {
                    items.add(item);
                }
            }
            if (items.isEmpty()) {
                warn("Skipping shop category '" + id + "' in " + source + ": it has no valid items.");
                continue;
            }
            parsed.add(new ShopCategory(id, icon, displayName, lore, items));
        }
        return parsed;
    }

    private ShopItem parseItem(String categoryId, int index, Map<?, ?> map, String source) {
        String label = categoryId + " item #" + (index + 1);
        Object materialRaw = map.get("material");
        Material material = materialRaw == null ? null : Material.matchMaterial(String.valueOf(materialRaw));
        if (material == null || !material.isItem() || material.isAir()) {
            warn("Skipping " + label + " in " + source + ": unknown material '" + materialRaw + "'.");
            return null;
        }
        Long price = asLong(map.get("price"));
        if (price == null || price <= 0L || price > EconomyManager.MAX_BALANCE) {
            warn("Skipping " + label + " in " + source + ": price must be a whole number from 1 to "
                    + EconomyManager.MAX_BALANCE + ".");
            return null;
        }
        int amount = 1;
        if (map.get("amount") != null) {
            Integer parsedAmount = asInt(map.get("amount"));
            if (parsedAmount == null || parsedAmount < 1 || parsedAmount > 64) {
                warn("Skipping " + label + " in " + source + ": amount must be a whole number from 1 to 64.");
                return null;
            }
            amount = parsedAmount;
        }
        String key = map.get("key") == null
                ? categoryId + "-" + (index + 1)
                : String.valueOf(map.get("key"));
        String displayName = map.get("display-name") == null
                ? prettify(material.name())
                : String.valueOf(map.get("display-name"));
        List<String> lore = stringList(map.get("lore"));
        Map<Enchantment, Integer> enchantments = new LinkedHashMap<>();
        Object enchantmentsRaw = map.get("enchantments");
        if (enchantmentsRaw instanceof Map<?, ?> enchantmentMap) {
            for (Map.Entry<?, ?> entry : enchantmentMap.entrySet()) {
                String enchantmentKey = String.valueOf(entry.getKey()).trim().toLowerCase(Locale.ROOT);
                if (enchantmentKey.startsWith("minecraft:")) {
                    enchantmentKey = enchantmentKey.substring("minecraft:".length());
                }
                Enchantment enchantment = enchantmentRegistry.get(NamespacedKey.minecraft(enchantmentKey));
                if (enchantment == null) {
                    warn("Ignoring unknown enchantment '" + entry.getKey() + "' on " + label + " in " + source + ".");
                    continue;
                }
                Integer level = asInt(entry.getValue());
                if (level == null || level < 1) {
                    warn("Ignoring invalid level '" + entry.getValue() + "' for enchantment '" + entry.getKey()
                            + "' on " + label + " in " + source + ".");
                    continue;
                }
                enchantments.put(enchantment, Math.min(level, 255));
            }
        } else if (enchantmentsRaw != null) {
            warn("Ignoring 'enchantments' on " + label + " in " + source + ": expected enchantment: level pairs.");
        }
        PotionType potionType = null;
        if (map.get("potion-type") != null) {
            String potionRaw = String.valueOf(map.get("potion-type")).trim().toUpperCase(Locale.ROOT);
            try {
                potionType = PotionType.valueOf(potionRaw);
            } catch (IllegalArgumentException e) {
                warn("Ignoring unknown potion-type '" + map.get("potion-type") + "' on " + label + " in " + source + ".");
            }
        }
        List<String> commands = stringList(map.get("commands"));
        return new ShopItem(key, material, amount, price, displayName, lore, enchantments, potionType, commands);
    }

    private static List<String> stringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry != null) {
                out.add(String.valueOf(entry));
            }
        }
        return out;
    }

    private static Long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Integer asInt(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static String prettify(String raw) {
        String cleaned = raw.replace('_', ' ').replace('-', ' ').trim().toLowerCase(Locale.ROOT);
        if (cleaned.isEmpty()) {
            return raw;
        }
        StringBuilder builder = new StringBuilder(cleaned.length());
        boolean upper = true;
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (Character.isWhitespace(c)) {
                upper = true;
                builder.append(' ');
            } else {
                builder.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return builder.toString();
    }

    private void warn(String message) {
        plugin.getLogger().warning(message);
    }
}

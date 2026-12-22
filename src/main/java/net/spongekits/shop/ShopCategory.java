package net.spongekits.shop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.spongekits.util.Text;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * One shop category from {@code shop.yml}: its menu icon, name, lore and offers.
 */
public record ShopCategory(
        String id,
        Material icon,
        String displayName,
        List<String> lore,
        List<ShopItem> items) {

    public ShopCategory {
        displayName = displayName == null ? "" : displayName;
        lore = List.copyOf(lore);
        items = List.copyOf(items);
    }

    /** Returns the plain category name without colors, for use in chat messages. */
    public String plainName(TagResolver... resolvers) {
        if (displayName.isEmpty()) {
            return id;
        }
        Component name = Text.parseItem(displayName, resolvers);
        return PlainTextComponentSerializer.plainText().serialize(name);
    }

    /** Builds the icon shown for this category in the main shop menu. */
    public ItemStack createIcon(TagResolver... resolvers) {
        ItemStack item = new ItemStack(icon);
        item.editMeta(meta -> {
            if (!displayName.isEmpty()) {
                meta.displayName(Text.parseItem(displayName, resolvers));
            }
            if (!lore.isEmpty()) {
                List<Component> lines = new ArrayList<>(lore.size());
                for (String line : lore) {
                    lines.add(Text.parseItem(line, resolvers));
                }
                meta.lore(lines);
            }
        });
        return item;
    }
}

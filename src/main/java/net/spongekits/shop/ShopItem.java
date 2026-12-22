package net.spongekits.shop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.spongekits.util.Text;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One item or command offer in the Sponge shop, loaded from {@code shop.yml}.
 *
 * <p>An offer with console commands is a command purchase: the icon is shown in the menu
 * but the buyer receives the command result instead of the icon item.</p>
 */
public record ShopItem(
        String key,
        Material material,
        int amount,
        long price,
        String displayName,
        List<String> lore,
        Map<Enchantment, Integer> enchantments,
        PotionType potionType,
        List<String> commands) {

    public ShopItem {
        displayName = displayName == null ? "" : displayName;
        lore = List.copyOf(lore);
        enchantments = Collections.unmodifiableMap(new LinkedHashMap<>(enchantments));
        commands = List.copyOf(commands);
    }

    /** Returns {@code true} when this offer runs console commands instead of giving an item. */
    public boolean isCommand() {
        return !commands.isEmpty();
    }

    /** Returns the plain item name without colors, for use in chat messages. */
    public String plainName(TagResolver... resolvers) {
        if (displayName.isEmpty()) {
            return material.name();
        }
        Component name = Text.parseItem(displayName, resolvers);
        return PlainTextComponentSerializer.plainText().serialize(name);
    }

    /** Stack size shown in the shop menu: never more than the material's max stack size. */
    public int displayAmount() {
        return Math.min(amount, material.getMaxStackSize());
    }

    /**
     * Builds a fresh item stack for the shop menu with its name, lore, enchantments and
     * potion type.
     */
    public ItemStack createItem(TagResolver... resolvers) {
        return createStack(displayAmount(), resolvers);
    }

    /**
     * Builds the stacks delivered to the buyer. A stackable offer gives one stack. An offer
     * with more items than one stack can hold, such as 4 TNT minecarts, gives several stacks
     * that add up to {@link #amount()}.
     */
    public List<ItemStack> createDeliveryStacks(TagResolver... resolvers) {
        List<ItemStack> stacks = new ArrayList<>();
        int maxStackSize = material.getMaxStackSize();
        int remaining = amount;
        while (remaining > 0) {
            int stackSize = Math.min(remaining, maxStackSize);
            stacks.add(createStack(stackSize, resolvers));
            remaining -= stackSize;
        }
        return stacks;
    }

    private ItemStack createStack(int stackSize, TagResolver... resolvers) {
        ItemStack item = new ItemStack(material, stackSize);
        item.editMeta(meta -> applyMeta(meta, resolvers));
        return item;
    }

    private void applyMeta(ItemMeta meta, TagResolver... resolvers) {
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
        for (Map.Entry<Enchantment, Integer> entry : enchantments.entrySet()) {
            meta.addEnchant(entry.getKey(), entry.getValue(), true);
        }
        if (potionType != null && meta instanceof PotionMeta potionMeta) {
            potionMeta.setBasePotionType(potionType);
        }
    }
}

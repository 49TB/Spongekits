package net.spongekits.coin;

import net.spongekits.config.PluginConfig;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;


/**
 * Creates and recognizes physical Sponge coins.
 *
 * <p>A physical coin is a {@link Material#GOLD_NUGGET} with the configured display name
 * and lore, plus a hidden persistent data tag ({@code sponge_coin = 1}). Only the
 * persistent data tag decides whether an item is a valid coin, so a copy made in an
 * anvil or with commands never counts as a coin.</p>
 */
public final class CoinItems {

    /** Maximum stack size of a coin item. */
    public static final int MAX_STACK_SIZE = 64;
    /** Material of every physical coin. */
    public static final Material MATERIAL = Material.GOLD_NUGGET;
    /** Value stored under the coin key. */
    public static final int TAG_VALUE = 1;

    private final NamespacedKey coinKey;
    private final PluginConfig config;

    public CoinItems(Plugin plugin, PluginConfig config) {
        this.coinKey = new NamespacedKey(plugin, "sponge_coin");
        this.config = config;
    }

    /**
     * Creates a stack of physical coins.
     *
     * @param amount stack size, from 1 to {@value #MAX_STACK_SIZE}
     * @return the tagged coin item
     */
    public ItemStack createCoin(int amount) {
        if (amount < 1 || amount > MAX_STACK_SIZE) {
            throw new IllegalArgumentException("Coin amount must be between 1 and " + MAX_STACK_SIZE + ", got " + amount);
        }
        ItemStack coin = new ItemStack(MATERIAL, amount);
        coin.editMeta(this::applyCoinMeta);
        return coin;
    }

    /**
     * Checks whether an item is a valid physical coin. The persistent data tag is the only
     * proof of authenticity.
     */
    public boolean isCoin(ItemStack item) {
        if (item == null || item.getType() != MATERIAL || item.getAmount() <= 0 || !item.hasItemMeta()) {
            return false;
        }
        Integer tag = item.getItemMeta().getPersistentDataContainer().get(coinKey, PersistentDataType.INTEGER);
        return tag != null && tag == TAG_VALUE;
    }

    private void applyCoinMeta(ItemMeta meta) {
        meta.displayName(config.itemComponent("coin-item.name"));
        meta.lore(config.itemLore("coin-item.lore"));
        meta.getPersistentDataContainer().set(coinKey, PersistentDataType.INTEGER, TAG_VALUE);
    }
}

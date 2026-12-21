package net.spongekits.coin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * Creates and recognizes physical Sponge coins.
 *
 * <p>A physical coin is a {@link Material#GOLD_NUGGET} with a fixed display name and lore,
 * plus a hidden persistent data tag ({@code sponge_coin = 1}). Only the persistent data tag
 * decides whether an item is a valid coin, so a copy made in an anvil or with commands never
 * counts as a coin.</p>
 */
public final class CoinItems {

    /** Maximum stack size of a coin item. */
    public static final int MAX_STACK_SIZE = 64;
    /** Material of every physical coin. */
    public static final Material MATERIAL = Material.GOLD_NUGGET;
    /** Value stored under the coin key. */
    public static final int TAG_VALUE = 1;

    /**
     * Display name: &#FFE090ᴄ&#FFD66Dᴏ&#FFCD49ɪ&#FFC326ɴ, not italic.
     */
    public static final String DISPLAY_NAME_MINI_MESSAGE =
            "<!italic><#FFE090>ᴄ<#FFD66D>ᴏ<#FFCD49>ɪ<#FFC326>ɴ";

    /**
     * Lore line 1: &8| ᴄᴜʀʀᴇɴᴄʏ, not italic.
     */
    public static final String LORE_CURRENCY_MINI_MESSAGE =
            "<!italic><#555555>| ᴄᴜʀʀᴇɴᴄʏ";

    /**
     * Lore line 2: &8| &#FFE0901&#FFDB7Ex &#FFD25Bᴄ&#FFCD49ᴏ&#FFC838ɪ&#FFC326ɴ, not italic.
     */
    public static final String LORE_VALUE_MINI_MESSAGE =
            "<!italic><#555555>| <#FFE090>1<#FFDB7E>x <#FFD25B>ᴄ<#FFCD49>ᴏ<#FFC838>ɪ<#FFC326>ɴ";

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final NamespacedKey coinKey;
    private final Component displayName;
    private final List<Component> lore;

    public CoinItems(Plugin plugin) {
        this.coinKey = new NamespacedKey(plugin, "sponge_coin");
        this.displayName = MINI_MESSAGE.deserialize(DISPLAY_NAME_MINI_MESSAGE);
        this.lore = List.of(
                MINI_MESSAGE.deserialize(LORE_CURRENCY_MINI_MESSAGE),
                MINI_MESSAGE.deserialize(LORE_VALUE_MINI_MESSAGE));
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
        meta.displayName(displayName);
        meta.lore(lore);
        meta.getPersistentDataContainer().set(coinKey, PersistentDataType.INTEGER, TAG_VALUE);
    }
}

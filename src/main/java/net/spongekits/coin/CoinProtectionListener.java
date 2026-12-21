package net.spongekits.coin;

import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;

/**
 * Stops physical coins from being converted or renamed through vanilla workstations.
 */
public final class CoinProtectionListener implements Listener {

    private final CoinItems coins;

    public CoinProtectionListener(CoinItems coins) {
        this.coins = coins;
    }

    /**
     * Blocks crafting gold ingots or gold blocks when any crafting grid slot holds a coin.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareItemCraft(PrepareItemCraftEvent event) {
        CraftingInventory inventory = event.getInventory();
        if (!isGoldConversion(inventory.getResult())) {
            return;
        }
        if (!containsCoin(inventory.getMatrix())) {
            return;
        }
        inventory.setResult(null);
    }

    /**
     * Blocks automated crafters from turning coins into gold ingots or gold blocks.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (!isGoldConversion(event.getResult())) {
            return;
        }
        if (!(event.getBlock().getState() instanceof Container container)) {
            return;
        }
        if (!containsCoin(container.getInventory().getContents())) {
            return;
        }
        event.setCancelled(true);
    }

    /**
     * Blocks every anvil operation that has a coin in either input slot, which covers
     * renaming, combining and using a coin as the rename payment.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        AnvilInventory inventory = event.getInventory();
        if (coins.isCoin(inventory.getFirstItem()) || coins.isCoin(inventory.getSecondItem())) {
            event.setResult(null);
        }
    }

    private static boolean isGoldConversion(ItemStack result) {
        return result != null
                && (result.getType() == Material.GOLD_INGOT || result.getType() == Material.GOLD_BLOCK);
    }

    private boolean containsCoin(ItemStack[] items) {
        if (items == null) {
            return false;
        }
        for (ItemStack item : items) {
            if (coins.isCoin(item)) {
                return true;
            }
        }
        return false;
    }
}

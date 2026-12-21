package net.spongekits.bank;

import net.spongekits.coin.CoinItems;
import net.spongekits.economy.EconomyManager;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.UUID;

/**
 * Moves coins between virtual balances and physical coin items.
 *
 * <p>Every operation is all-or-nothing: funds and inventory space (or the required physical
 * coins) are checked before anything changes. A failure never leaves the player short of coins
 * or items.</p>
 */
public final class BankService {

    /** Outcome of a bank action. */
    public enum Status {
        /** The action completed. */
        SUCCESS,
        /** "Withdraw Max" was used with a balance of 0. */
        NO_COINS,
        /** An exact withdraw or deposit was requested, but the player has too few coins. */
        NOT_ENOUGH_COINS,
        /** "Withdraw Max" was used with no free inventory space at all. */
        NO_SPACE,
        /** An exact withdraw was requested, but the inventory has too little free space. */
        NOT_ENOUGH_SPACE,
        /** "Deposit Max" was used with no physical coins in the inventory. */
        NO_ITEMS,
        /** The deposit would push the balance above {@link EconomyManager#MAX_BALANCE}. */
        LIMIT_REACHED
    }

    /**
     * Result of a bank action.
     *
     * @param status the outcome
     * @param moved coins moved on success, otherwise 0
     * @param available on failure, the amount that was available (balance, free space or
     *                  physical coins), otherwise 0
     */
    public record Result(Status status, long moved, long available) {

        public static Result success(long moved) {
            return new Result(Status.SUCCESS, moved, 0L);
        }

        public static Result failure(Status status, long available) {
            return new Result(status, 0L, available);
        }
    }

    private final EconomyManager economy;
    private final CoinItems coins;

    public BankService(EconomyManager economy, CoinItems coins) {
        this.economy = economy;
        this.coins = coins;
    }

    /**
     * Counts every valid coin item in the player's inventory (storage slots and offhand).
     */
    public long countPhysicalCoins(Player player) {
        long total = 0L;
        for (ItemStack item : player.getInventory().getContents()) {
            if (coins.isCoin(item)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    /**
     * Returns how many more coins fit into the 36 storage slots: free room on existing coin
     * stacks plus empty slots.
     */
    public int countFreeSpace(PlayerInventory inventory) {
        int space = 0;
        ItemStack[] storage = inventory.getStorageContents();
        for (ItemStack item : storage) {
            if (item == null || item.getType().isAir()) {
                space += CoinItems.MAX_STACK_SIZE;
            } else if (coins.isCoin(item)) {
                space += Math.max(0, CoinItems.MAX_STACK_SIZE - item.getAmount());
            }
        }
        return space;
    }

    /**
     * Withdraws an exact number of coins (used by the 1, 10 and 64 buttons).
     */
    public Result withdraw(Player player, int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive, got " + amount);
        }
        UUID uuid = player.getUniqueId();
        long balance = economy.getBalance(uuid);
        if (balance < amount) {
            return Result.failure(Status.NOT_ENOUGH_COINS, balance);
        }
        int space = countFreeSpace(player.getInventory());
        if (space < amount) {
            return Result.failure(Status.NOT_ENOUGH_SPACE, space);
        }

        // Funds and space are confirmed: deduct first, then hand out the items.
        if (!economy.withdraw(uuid, amount)) {
            return Result.failure(Status.NOT_ENOUGH_COINS, economy.getBalance(uuid));
        }
        int leftover = placeCoins(player.getInventory(), amount);
        if (leftover > 0) {
            // Unreachable while the space check is exact. Refund anything that did not fit.
            economy.deposit(uuid, player.getName(), leftover);
            int placed = amount - leftover;
            return placed > 0 ? Result.success(placed) : Result.failure(Status.NOT_ENOUGH_SPACE, 0L);
        }
        return Result.success(amount);
    }

    /**
     * Withdraws as many coins as both the virtual balance and the free inventory space allow.
     */
    public Result withdrawMax(Player player) {
        UUID uuid = player.getUniqueId();
        long balance = economy.getBalance(uuid);
        if (balance <= 0L) {
            return Result.failure(Status.NO_COINS, 0L);
        }
        int space = countFreeSpace(player.getInventory());
        if (space <= 0) {
            return Result.failure(Status.NO_SPACE, 0L);
        }
        int amount = (int) Math.min(balance, (long) space);

        if (!economy.withdraw(uuid, amount)) {
            return Result.failure(Status.NO_COINS, 0L);
        }
        int leftover = placeCoins(player.getInventory(), amount);
        if (leftover > 0) {
            economy.deposit(uuid, player.getName(), leftover);
            int placed = amount - leftover;
            return placed > 0 ? Result.success(placed) : Result.failure(Status.NO_SPACE, 0L);
        }
        return Result.success(amount);
    }

    /**
     * Deposits an exact number of physical coins (used by the 1, 10 and 64 buttons).
     */
    public Result deposit(Player player, int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("amount must be positive, got " + amount);
        }
        UUID uuid = player.getUniqueId();
        long physical = countPhysicalCoins(player);
        if (physical < amount) {
            return Result.failure(Status.NOT_ENOUGH_COINS, physical);
        }

        // The coins are confirmed: remove them first, then credit the balance.
        long removed = removeCoins(player.getInventory(), amount);
        if (removed <= 0L) {
            return Result.failure(Status.NOT_ENOUGH_COINS, physical);
        }
        if (!economy.deposit(uuid, player.getName(), removed)) {
            returnCoins(player, removed);
            return Result.failure(Status.LIMIT_REACHED, physical);
        }
        return Result.success(removed);
    }

    /**
     * Deposits every valid coin item in the player's inventory.
     */
    public Result depositMax(Player player) {
        UUID uuid = player.getUniqueId();
        long physical = countPhysicalCoins(player);
        if (physical <= 0L) {
            return Result.failure(Status.NO_ITEMS, 0L);
        }

        long removed = removeCoins(player.getInventory(), physical);
        if (removed <= 0L) {
            return Result.failure(Status.NO_ITEMS, 0L);
        }
        if (!economy.deposit(uuid, player.getName(), removed)) {
            returnCoins(player, removed);
            return Result.failure(Status.LIMIT_REACHED, physical);
        }
        return Result.success(removed);
    }

    /**
     * Places coin items into the storage slots: first tops up existing coin stacks, then fills
     * empty slots. Returns the number of coins that did not fit (0 when everything fit).
     */
    private int placeCoins(PlayerInventory inventory, int amount) {
        int remaining = amount;
        int storageSize = inventory.getStorageContents().length;

        for (int slot = 0; slot < storageSize && remaining > 0; slot++) {
            ItemStack current = inventory.getItem(slot);
            if (!coins.isCoin(current) || current.getAmount() >= CoinItems.MAX_STACK_SIZE) {
                continue;
            }
            int add = Math.min(CoinItems.MAX_STACK_SIZE - current.getAmount(), remaining);
            ItemStack updated = current.clone();
            updated.setAmount(current.getAmount() + add);
            inventory.setItem(slot, updated);
            remaining -= add;
        }

        for (int slot = 0; slot < storageSize && remaining > 0; slot++) {
            ItemStack current = inventory.getItem(slot);
            if (current != null && !current.getType().isAir()) {
                continue;
            }
            int add = Math.min(CoinItems.MAX_STACK_SIZE, remaining);
            inventory.setItem(slot, coins.createCoin(add));
            remaining -= add;
        }
        return remaining;
    }

    /**
     * Removes an exact number of coins from the player's inventory and returns how many were
     * actually removed.
     */
    private long removeCoins(PlayerInventory inventory, long amount) {
        long remaining = amount;
        int size = inventory.getSize();
        for (int slot = 0; slot < size && remaining > 0; slot++) {
            ItemStack current = inventory.getItem(slot);
            if (!coins.isCoin(current)) {
                continue;
            }
            int have = current.getAmount();
            int take = (int) Math.min(have, remaining);
            if (take >= have) {
                inventory.setItem(slot, null);
            } else {
                ItemStack updated = current.clone();
                updated.setAmount(have - take);
                inventory.setItem(slot, updated);
            }
            remaining -= take;
        }
        return amount - remaining;
    }

    /**
     * Gives coins back after a failed deposit. Anything that does not fit is dropped at the
     * player's location, so coins are never voided.
     */
    private void returnCoins(Player player, long amount) {
        int remaining = placeCoins(player.getInventory(), (int) amount);
        while (remaining > 0) {
            int stack = Math.min(CoinItems.MAX_STACK_SIZE, remaining);
            player.getWorld().dropItemNaturally(player.getLocation(), coins.createCoin(stack));
            remaining -= stack;
        }
    }
}

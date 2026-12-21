package net.spongekits.economy;

import java.util.UUID;

/**
 * One ranked player on the leaderboard.
 *
 * @param uuid the player's UUID
 * @param name the last known player name
 * @param balance the virtual coin balance
 */
public record LeaderboardEntry(UUID uuid, String name, long balance) {
}

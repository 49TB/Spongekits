package net.spongekits.stats;

import java.util.UUID;

/**
 * One ranked player on a stat leaderboard.
 *
 * @param uuid the player's UUID
 * @param name the last known player name, or an empty string when unknown
 * @param value the stat value: coins, kills, deaths or playtime in seconds
 */
public record StatEntry(UUID uuid, String name, long value) {
}

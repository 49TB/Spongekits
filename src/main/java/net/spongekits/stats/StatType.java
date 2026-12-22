package net.spongekits.stats;

import java.util.Locale;
import java.util.Optional;

/**
 * The player statistics that have a leaderboard GUI and a leaderboard hologram.
 */
public enum StatType {
    /** Virtual coin balance. */
    BALTOP("baltop"),
    /** Player kills. */
    KILLS("kills"),
    /** Player deaths. */
    DEATHS("deaths"),
    /** Total playtime in seconds. */
    PLAYTIME("playtime");

    private final String key;

    StatType(String key) {
        this.key = key;
    }

    /**
     * Lowercase name used in commands and config paths, for example {@code kills}.
     */
    public String key() {
        return key;
    }

    /**
     * Parses a stat name, ignoring case and surrounding spaces.
     *
     * @param input the raw stat name
     * @return the matching stat, or an empty optional when the name is unknown
     */
    public static Optional<StatType> fromKey(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        for (StatType type : values()) {
            if (type.key.equals(normalized)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}

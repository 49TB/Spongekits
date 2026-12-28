package net.spongekits.duel;

import java.util.UUID;

/**
 * Extension point for a future rank or division system. The default
 * implementation returns the placeholder {@code Unranked} for every player.
 */
public interface DuelRankProvider {

    String DEFAULT_RANK = "Unranked";

    /** Rank text shown for the player in the duel menu. */
    default String rank(UUID playerId) {
        return DEFAULT_RANK;
    }
}

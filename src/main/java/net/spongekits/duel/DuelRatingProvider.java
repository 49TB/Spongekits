package net.spongekits.duel;

import java.util.UUID;

/**
 * Extension point for a future ELO or rating system. The default implementation
 * returns a placeholder value of {@code 1000} for every player, so the duel GUI
 * already shows an ELO line without storing or changing any rating.
 */
public interface DuelRatingProvider {

    int DEFAULT_ELO = 1000;

    /** Rating shown for the player in the duel menu. */
    default int elo(UUID playerId) {
        return DEFAULT_ELO;
    }
}

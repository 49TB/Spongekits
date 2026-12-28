package net.spongekits.duel;

/**
 * Lifecycle states of a duel session. A pending challenge exists only as a
 * {@link DuelRequest}; a {@link DuelSession} starts in {@link #PREPARING}.
 */
public enum DuelState {
    /** A challenge was sent and waits for the target to accept it. */
    REQUESTED,
    /** The preparation phase before the players are teleported (default 10 seconds). */
    PREPARING,
    /** The 5-second countdown with the movement lock. */
    COUNTDOWN,
    /** Both players can fight and use their arena rules. */
    FIGHTING,
    /** The short pause between two rounds while the arena is restored. */
    ROUND_PAUSE,
    /** The victory delay after the last round before the match is cleaned up. */
    MATCH_END,
    /** The session is being cleaned up or has ended. */
    FINISHED
}

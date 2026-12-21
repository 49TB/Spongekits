package net.spongekits.economy;

/**
 * Immutable balance record for one player.
 *
 * @param name the last known player name, or an empty string when unknown
 * @param balance the virtual coin balance, never negative
 */
public record Account(String name, long balance) {
}

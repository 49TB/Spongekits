package net.spongekits.economy;

/**
 * Immutable player data record: name, virtual coin balance and the tracked player stats.
 *
 * @param name the last known player name, or an empty string when unknown
 * @param balance the virtual coin balance, never negative
 * @param kills player kills, never negative
 * @param deaths player deaths, never negative
 * @param playtimeSeconds total playtime in seconds, never negative
 */
public record Account(String name, long balance, long kills, long deaths, long playtimeSeconds) {

    public Account withName(String newName) {
        return new Account(newName, balance, kills, deaths, playtimeSeconds);
    }

    public Account withBalance(long newBalance) {
        return new Account(name, newBalance, kills, deaths, playtimeSeconds);
    }

    public Account withKills(long newKills) {
        return new Account(name, balance, newKills, deaths, playtimeSeconds);
    }

    public Account withDeaths(long newDeaths) {
        return new Account(name, balance, kills, newDeaths, playtimeSeconds);
    }

    public Account withPlaytime(long newPlaytimeSeconds) {
        return new Account(name, balance, kills, deaths, newPlaytimeSeconds);
    }
}

package net.spongekits.economy;

/**
 * Immutable player data record: name, virtual coin balance, the tracked player stats and the
 * persistent duel profile (ELO rating, wins, losses, win streak and best win streak).
 *
 * @param name the last known player name, or an empty string when unknown
 * @param balance the virtual coin balance, never negative
 * @param kills player kills, never negative
 * @param deaths player deaths, never negative
 * @param playtimeSeconds total playtime in seconds, never negative
 * @param elo the duel ELO rating, never negative
 * @param duelWins won duels, never negative
 * @param duelLosses lost duels, never negative
 * @param duelWinStreak current win streak, never negative
 * @param duelBestWinStreak highest win streak ever reached, never negative
 */
public record Account(String name, long balance, long kills, long deaths, long playtimeSeconds,
                      int elo, int duelWins, int duelLosses, int duelWinStreak, int duelBestWinStreak) {

    public Account withName(String newName) {
        return new Account(newName, balance, kills, deaths, playtimeSeconds,
                elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak);
    }

    public Account withBalance(long newBalance) {
        return new Account(name, newBalance, kills, deaths, playtimeSeconds,
                elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak);
    }

    public Account withKills(long newKills) {
        return new Account(name, balance, newKills, deaths, playtimeSeconds,
                elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak);
    }

    public Account withDeaths(long newDeaths) {
        return new Account(name, balance, kills, newDeaths, playtimeSeconds,
                elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak);
    }

    public Account withPlaytime(long newPlaytimeSeconds) {
        return new Account(name, balance, kills, deaths, newPlaytimeSeconds,
                elo, duelWins, duelLosses, duelWinStreak, duelBestWinStreak);
    }

    public Account withDuelStats(int newElo, int newDuelWins, int newDuelLosses,
                                 int newDuelWinStreak, int newDuelBestWinStreak) {
        return new Account(name, balance, kills, deaths, playtimeSeconds,
                newElo, newDuelWins, newDuelLosses, newDuelWinStreak, newDuelBestWinStreak);
    }
}

package net.spongekits.duel;

import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Persistent ELO ratings, duel record, ranked tiers and tier progress.
 *
 * <p>Every number is stored per player UUID in {@code balances.yml} through
 * {@link EconomyManager}. This service implements both the {@link DuelRatingProvider}
 * and the {@link DuelRankProvider} extension points, so the duel request messages,
 * the duel menu and PlaceholderAPI all show the live rank and ELO of a player.</p>
 */
public final class DuelStatsService implements DuelRatingProvider, DuelRankProvider {

    private static final Pattern MINI_MESSAGE_TAG = Pattern.compile("<[^>]+>");
    private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)[&\u00A7](?:#[0-9a-f]{6}|[0-9a-fk-or])");

    private final EconomyManager economy;
    private final PluginConfig config;

    /** One player's side of a finished duel. */
    public record EloSide(int oldElo, int newElo, RankTier oldTier, RankTier newTier,
                          int oldTierIndex, int newTierIndex) {

        public int delta() {
            return newElo - oldElo;
        }

        public boolean promoted() {
            return newTierIndex > oldTierIndex;
        }

        public boolean demoted() {
            return newTierIndex < oldTierIndex;
        }

        public boolean rankChanged() {
            return promoted() || demoted();
        }
    }

    /** ELO change of a completed match for both players. */
    public record EloChange(boolean applied, EloSide winner, EloSide loser) {
    }

    /** Live duel profile of one player, used by /duel stats, the results screen and placeholders. */
    public record DuelSnapshot(String name, int elo, int wins, int losses, int streak, int bestStreak,
                               int tierIndex, RankTier tier, RankTier nextTier, double progress) {

        /** Progress between the current tier minimum and the next tier minimum, rounded to 0-100. */
        public int percent() {
            return (int) Math.round(progress * 100.0);
        }
    }

    public DuelStatsService(EconomyManager economy, PluginConfig config) {
        this.economy = economy;
        this.config = config;
    }

    @Override
    public int elo(UUID playerId) {
        return playerId == null ? config.duelStartingElo() : economy.getElo(playerId);
    }

    @Override
    public String rank(UUID playerId) {
        return tier(elo(playerId)).display();
    }

    public List<RankTier> tiers() {
        return config.duelRankTiers();
    }

    /** Index of the tier that owns the ELO in the sorted tier list. */
    public int tierIndex(int elo) {
        return tierIndex(tiers(), elo);
    }

    private static int tierIndex(List<RankTier> tiers, int elo) {
        int index = 0;
        for (int i = 0; i < tiers.size(); i++) {
            if (elo >= tiers.get(i).minElo()) {
                index = i;
            } else {
                break;
            }
        }
        return index;
    }

    public RankTier tier(int elo) {
        return tiers().get(tierIndex(elo));
    }

    /** Tier after the given tier index, or {@code null} for the highest tier. */
    public RankTier nextTier(int tierIndex) {
        List<RankTier> tiers = tiers();
        return tierIndex >= 0 && tierIndex + 1 < tiers.size() ? tiers.get(tierIndex + 1) : null;
    }

    /** Progress from the tier minimum toward the next tier minimum, clamped to 0.0-1.0. */
    public double progressAt(int tierIndex, int elo) {
        List<RankTier> tiers = tiers();
        if (tierIndex < 0 || tierIndex >= tiers.size()) {
            return 0.0;
        }
        if (tierIndex + 1 >= tiers.size()) {
            return 1.0;
        }
        int span = tiers.get(tierIndex + 1).minElo() - tiers.get(tierIndex).minElo();
        if (span <= 0) {
            return 1.0;
        }
        double value = (elo - tiers.get(tierIndex).minElo()) / (double) span;
        return Math.max(0.0, Math.min(1.0, value));
    }

    public double progress(int elo) {
        return progressAt(tierIndex(elo), elo);
    }

    /** ELO with thousands separators, for example {@code 1,248}. */
    public String formattedElo(int elo) {
        return String.format(Locale.US, "%,d", elo);
    }

    /** Tier display text without MiniMessage tags and legacy color codes. */
    public String plainRank(int elo) {
        return stripFormatting(tier(elo).display());
    }

    public static String stripFormatting(String text) {
        if (text == null) {
            return "";
        }
        return LEGACY_COLOR.matcher(MINI_MESSAGE_TAG.matcher(text).replaceAll("")).replaceAll("").trim();
    }

    /** True when a completed duel with these rules changes ELO and the duel record. */
    public boolean affectsElo(DuelSettings settings) {
        return settings != null && (!config.duelEloRequireKeepInventory() || settings.keepInventory());
    }

    /**
     * Applies the standard configurable Elo formula to a completed duel, stores the
     * new ratings and duel records and returns the old and new values for the screen.
     */
    public EloChange applyResult(UUID winnerId, String winnerName, UUID loserId, String loserName, DuelSettings settings) {
        List<RankTier> tiers = tiers();
        int winnerOldElo = elo(winnerId);
        int loserOldElo = elo(loserId);
        int winnerOldIndex = tierIndex(tiers, winnerOldElo);
        int loserOldIndex = tierIndex(tiers, loserOldElo);
        if (!affectsElo(settings) || winnerId == null || loserId == null || winnerId.equals(loserId)) {
            return new EloChange(false,
                    new EloSide(winnerOldElo, winnerOldElo, tiers.get(winnerOldIndex), tiers.get(winnerOldIndex),
                            winnerOldIndex, winnerOldIndex),
                    new EloSide(loserOldElo, loserOldElo, tiers.get(loserOldIndex), tiers.get(loserOldIndex),
                            loserOldIndex, loserOldIndex));
        }
        int kFactor = config.duelKFactor();
        int minElo = config.duelMinElo();
        double expectedWinner = 1.0 / (1.0 + Math.pow(10.0, (loserOldElo - winnerOldElo) / 400.0));
        int raw = (int) Math.round(kFactor * (1.0 - expectedWinner));
        int minGain = config.duelMinWinGain();
        int maxGain = Math.max(minGain, config.duelMaxWinGain());
        int minLoss = config.duelMinLoss();
        int maxLoss = Math.max(minLoss, config.duelMaxLoss());
        int eloGain = Math.max(1, Math.max(minGain, Math.min(maxGain, raw)));
        int eloLoss = Math.max(minLoss, Math.min(maxLoss, raw));
        eloLoss = Math.max(0, Math.min(loserOldElo - minElo, eloLoss));
        int winnerNewElo = winnerOldElo + eloGain;
        int loserNewElo = loserOldElo - eloLoss;
        economy.recordDuelResult(winnerId, winnerName, winnerNewElo, loserId, loserName, loserNewElo);
        int winnerNewIndex = tierIndex(tiers, winnerNewElo);
        int loserNewIndex = tierIndex(tiers, loserNewElo);
        return new EloChange(true,
                new EloSide(winnerOldElo, winnerNewElo, tiers.get(winnerOldIndex), tiers.get(winnerNewIndex),
                        winnerOldIndex, winnerNewIndex),
                new EloSide(loserOldElo, loserNewElo, tiers.get(loserOldIndex), tiers.get(loserNewIndex),
                        loserOldIndex, loserNewIndex));
    }

    /** Full live profile of a player. A {@code null} id returns the starting values. */
    public DuelSnapshot snapshot(UUID playerId, String fallbackName) {
        int elo = elo(playerId);
        List<RankTier> tiers = tiers();
        int index = tierIndex(tiers, elo);
        String name = "";
        if (playerId != null) {
            String stored = economy.getName(playerId);
            if (stored != null && !stored.isEmpty()) {
                name = stored;
            }
        }
        if (name.isEmpty() && fallbackName != null) {
            name = fallbackName;
        }
        return new DuelSnapshot(name, elo,
                playerId == null ? 0 : economy.getDuelWins(playerId),
                playerId == null ? 0 : economy.getDuelLosses(playerId),
                playerId == null ? 0 : economy.getDuelWinStreak(playerId),
                playerId == null ? 0 : economy.getDuelBestWinStreak(playerId),
                index, tiers.get(index), nextTier(index), progressAt(index, elo));
    }

    public UUID findUuid(String name) {
        return economy.findUuid(name);
    }

    public String nameOf(UUID playerId) {
        return playerId == null ? null : economy.getName(playerId);
    }

    /** Names of every player stored in balances.yml, for command tab completion. */
    public List<String> knownNames() {
        return economy.getKnownNames();
    }
}

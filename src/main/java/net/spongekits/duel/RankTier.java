package net.spongekits.duel;

/**
 * One ranked tier of the duel system.
 *
 * @param id normalized tier id from config.yml
 * @param minElo smallest ELO that belongs to this tier
 * @param display formatted tier name (MiniMessage or legacy colors)
 * @param icon short icon shown in front of the rank name
 */
public record RankTier(String id, int minElo, String display, String icon) {
}

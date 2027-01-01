package net.spongekits.duel;

import org.bukkit.Material;

/**
 * One ranked tier of the duel system.
 *
 * @param id normalized tier id from config.yml
 * @param minElo smallest ELO that belongs to this tier
 * @param display formatted tier name (MiniMessage or legacy colors)
 * @param icon short text icon shown in front of the rank name
 * @param item item material shown on the results HUD rank emblem
 */
public record RankTier(String id, int minElo, String display, String icon, Material item) {
}

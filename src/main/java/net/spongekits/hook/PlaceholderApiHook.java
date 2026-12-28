package net.spongekits.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.spongekits.SpongeKitsPlugin;
import net.spongekits.config.PluginConfig;
import net.spongekits.duel.DuelStatsService;
import net.spongekits.economy.EconomyManager;
import net.spongekits.mine.Mine;
import net.spongekits.mine.MineManager;
import net.spongekits.stats.StatEntry;
import net.spongekits.stats.StatType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * PlaceholderAPI integration for SpongeKits.
 *
 * <p>This class is only loaded when PlaceholderAPI is installed and enabled. It registers the
 * expansion {@code sponge} with {@code persist() = true}, so {@code /papi reload} keeps the
 * expansion registered. The expansion answers requests for both online and offline players.</p>
 *
 * <p>Supported placeholders (identifier {@code sponge}):</p>
 * <ul>
 *   <li>{@code %sponge_bal%}, {@code %sponge_bal_short%}, {@code %sponge_bal_commas%},
 *       {@code %sponge_bal_raw%}</li>
 *   <li>{@code %sponge_kills%}, {@code %sponge_kills_raw%}, {@code %sponge_deaths%},
 *       {@code %sponge_deaths_raw%}, {@code %sponge_kdr%}</li>
 *   <li>{@code %sponge_playtime%}, {@code %sponge_playtime_hours%},
 *       {@code %sponge_playtime_seconds%}</li>
 *   <li>{@code %sponge_rank_<baltop|kills|deaths|playtime>%}</li>
 *   <li>{@code %sponge_top_<stat>_<rank>_<name|value|raw>%} for ranks 1 to 100</li>
 *   <li>{@code %sponge_mine_<name>_<time|seconds|interval|percent>%} for configured mines</li>
 *   <li>{@code %sponge_duel_elo%}, {@code %sponge_duel_elo_formatted%}, {@code %sponge_duel_rank%},
 *       {@code %sponge_duel_rank_plain%}, {@code %sponge_duel_rank_id%}, {@code %sponge_duel_wins%},
 *       {@code %sponge_duel_losses%}, {@code %sponge_duel_streak%}, {@code %sponge_duel_best_streak%}
 *       and {@code %sponge_duel_percent%} for the duel ELO, rank tier and duel record</li>
 * </ul>
 */
public final class PlaceholderApiHook implements PlaceholderHook {

    /** Name of the optional PlaceholderAPI plugin. */
    public static final String PLUGIN_NAME = "PlaceholderAPI";
    /** Placeholder identifier, for example {@code %sponge_bal%}. */
    public static final String IDENTIFIER = "sponge";
    /** Ranks above this number are unknown placeholders. */
    private static final int MAX_TOP_RANK = 100;

    private final SpongeKitsPlugin plugin;
    private final EconomyManager economy;
    private final PluginConfig config;
    private final MineManager mines;
    private final DuelStatsService duelStats;
    private final SpongeExpansion expansion;

    public PlaceholderApiHook(SpongeKitsPlugin plugin, EconomyManager economy, PluginConfig config, MineManager mines,
                              DuelStatsService duelStats) {
        this.plugin = plugin;
        this.economy = economy;
        this.config = config;
        this.mines = mines;
        this.duelStats = duelStats;
        this.expansion = new SpongeExpansion();
    }

    @Override
    public void register() {
        Plugin placeholderApi = Bukkit.getPluginManager().getPlugin(PLUGIN_NAME);
        if (placeholderApi == null || !placeholderApi.isEnabled()) {
            return;
        }
        if (!expansion.isRegistered() && expansion.register()) {
            plugin.getLogger().info("Registered PlaceholderAPI expansion %" + IDENTIFIER + "_...%.");
        }
    }

    @Override
    public void unregister() {
        if (expansion.isRegistered()) {
            expansion.unregister();
        }
    }

    private String resolve(OfflinePlayer player, String params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        String key = params.trim().toLowerCase(Locale.ROOT);
        UUID uuid = player == null ? null : player.getUniqueId();
        switch (key) {
            case "bal" -> {
                return uuid == null ? "0" : config.formatBalance(economy.getBalance(uuid));
            }
            case "bal_short" -> {
                return uuid == null ? "0" : config.formatShort(economy.getBalance(uuid));
            }
            case "bal_commas" -> {
                return uuid == null ? "0" : config.raw(economy.getBalance(uuid));
            }
            case "bal_raw" -> {
                return uuid == null ? "0" : Long.toString(economy.getBalance(uuid));
            }
            case "kills" -> {
                return uuid == null ? "0" : config.raw(economy.getKills(uuid));
            }
            case "kills_raw" -> {
                return uuid == null ? "0" : Long.toString(economy.getKills(uuid));
            }
            case "deaths" -> {
                return uuid == null ? "0" : config.raw(economy.getDeaths(uuid));
            }
            case "deaths_raw" -> {
                return uuid == null ? "0" : Long.toString(economy.getDeaths(uuid));
            }
            case "kdr" -> {
                return uuid == null ? "0.00" : formatKdr(economy.getKills(uuid), economy.getDeaths(uuid));
            }
            case "playtime" -> {
                return config.formatPlaytime(uuid == null ? 0L : economy.getPlaytime(uuid));
            }
            case "playtime_hours" -> {
                return uuid == null ? "0" : Long.toString(economy.getPlaytime(uuid) / 3600L);
            }
            case "playtime_seconds" -> {
                return uuid == null ? "0" : Long.toString(economy.getPlaytime(uuid));
            }
            default -> {
                // Prefixed placeholders are handled below.
            }
        }
        if (key.startsWith("rank_")) {
            return resolveRank(uuid, key.substring("rank_".length()));
        }
        if (key.startsWith("top_")) {
            return resolveTop(key.substring("top_".length()));
        }
        if (key.startsWith("mine_")) {
            return resolveMine(key.substring("mine_".length()));
        }
        if (key.startsWith("duel_")) {
            return resolveDuel(uuid, key.substring("duel_".length()));
        }
        return null;
    }

    /**
     * Resolves the duel placeholders: {@code elo}, {@code elo_formatted}, {@code rank},
     * {@code rank_plain}, {@code rank_id}, {@code wins}, {@code losses}, {@code streak},
     * {@code best_streak} and {@code percent} (progress toward the next tier, 0-100).
     */
    private String resolveDuel(UUID uuid, String field) {
        if (duelStats == null) {
            return null;
        }
        switch (field) {
            case "elo", "elo_formatted", "rank", "rank_plain", "rank_id", "wins", "losses",
                    "streak", "best_streak", "percent" -> {
                // Known field: resolve below.
            }
            default -> {
                return null;
            }
        }
        DuelStatsService.DuelSnapshot snapshot = duelStats.snapshot(uuid, "");
        return switch (field) {
            case "elo" -> Integer.toString(snapshot.elo());
            case "elo_formatted" -> duelStats.formattedElo(snapshot.elo());
            case "rank" -> snapshot.tier().display();
            case "rank_plain" -> duelStats.plainRank(snapshot.elo());
            case "rank_id" -> snapshot.tier().id();
            case "wins" -> Integer.toString(snapshot.wins());
            case "losses" -> Integer.toString(snapshot.losses());
            case "streak" -> Integer.toString(snapshot.streak());
            case "best_streak" -> Integer.toString(snapshot.bestStreak());
            case "percent" -> Integer.toString(snapshot.percent());
            default -> null;
        };
    }

    /**
     * Resolves {@code mine_<name>_<field>}. The field is read from the last underscore so mine
     * names may contain underscores themselves.
     */
    private String resolveMine(String rest) {
        int split = rest.lastIndexOf('_');
        if (split <= 0 || split == rest.length() - 1) {
            return null;
        }
        String name = rest.substring(0, split);
        String field = rest.substring(split + 1);
        Mine mine = mines.get(name);
        if (mine == null) {
            return null;
        }
        boolean hasTimer = mine.timerSeconds() > 0L;
        return switch (field) {
            case "time" -> hasTimer ? config.formatMineCountdown(mines.remainingSeconds(mine)) : config.mineNoTimer();
            case "seconds" -> hasTimer ? Long.toString(mines.remainingSeconds(mine)) : "0";
            case "interval" -> hasTimer ? config.formatMineInterval(mine.timerSeconds()) : config.mineNoTimer();
            case "percent" -> Integer.toString(mine.percentFilled());
            default -> null;
        };
    }

    private String resolveRank(UUID uuid, String statKey) {
        StatType type = StatType.fromKey(statKey).orElse(null);
        if (type == null) {
            return null;
        }
        // getRank returns 0 for a missing account, which maps to the unranked fallback.
        int rank = uuid == null ? 0 : economy.getRank(uuid, type);
        return rank <= 0 ? config.placeholderUnranked() : Integer.toString(rank);
    }

    private String resolveTop(String rest) {
        String[] parts = rest.split("_", -1);
        if (parts.length != 3) {
            return null;
        }
        StatType type = StatType.fromKey(parts[0]).orElse(null);
        if (type == null) {
            return null;
        }
        int rank;
        try {
            rank = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (rank < 1 || rank > MAX_TOP_RANK) {
            return null;
        }
        String field = parts[2];
        if (!field.equals("name") && !field.equals("value") && !field.equals("raw")) {
            return null;
        }
        List<StatEntry> entries = economy.getLeaderboard(type);
        StatEntry entry = rank <= entries.size() ? entries.get(rank - 1) : null;
        return switch (field) {
            case "name" -> entry == null || entry.name().isBlank()
                    ? config.placeholderEmptyName() : entry.name();
            case "value" -> entry == null ? config.placeholderEmptyValue() : config.formatStat(type, entry.value());
            default -> entry == null ? "0" : Long.toString(entry.value());
        };
    }

    /**
     * Formats the kill/death ratio with two decimals. With zero deaths every kill counts as a
     * full point ({@code 5.00}), and {@code 0 / 0} stays {@code 0.00}.
     */
    static String formatKdr(long kills, long deaths) {
        long safeKills = Math.max(0L, kills);
        BigDecimal ratio = deaths <= 0L
                ? BigDecimal.valueOf(safeKills)
                : BigDecimal.valueOf(safeKills).divide(BigDecimal.valueOf(deaths), 2, RoundingMode.HALF_UP);
        return ratio.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private final class SpongeExpansion extends PlaceholderExpansion {

        @Override
        public String getIdentifier() {
            return IDENTIFIER;
        }

        @Override
        public String getAuthor() {
            List<String> authors = plugin.getPluginMeta().getAuthors();
            return authors.isEmpty() ? "SpongeKits" : String.join(", ", authors);
        }

        @Override
        public String getVersion() {
            return plugin.getPluginMeta().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onRequest(OfflinePlayer player, String params) {
            return resolve(player, params);
        }
    }
}

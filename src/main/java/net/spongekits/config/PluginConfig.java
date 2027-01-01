package net.spongekits.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.duel.RankTier;
import net.spongekits.mine.Mine;
import net.spongekits.mine.MineTime;
import net.spongekits.stats.StatType;
import net.spongekits.util.NumberFormatMode;
import net.spongekits.util.NumberUtil;
import net.spongekits.util.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

/**
 * Holds every text template and number format setting from {@code config.yml}.
 *
 * <p>All text is parsed through {@link Text}, so MiniMessage tags, legacy color codes
 * ({@code &a}) and legacy hex colors ({@code &#RRGGBB}) work in every message.</p>
 */
public final class PluginConfig {

    /** Places that can have their own number format override. */
    public enum FormatContext {
        GENERAL,
        BALANCE,
        BALTOP
    }

    private final Plugin plugin;
    private final YamlConfiguration defaults = new YamlConfiguration();
    // Reloaded on the main thread, but read by placeholder requests that may arrive from
    // other threads (for example scoreboard plugins), so the reloaded fields are volatile.
    private volatile YamlConfiguration config = new YamlConfiguration();
    private volatile NumberFormatMode globalMode = NumberFormatMode.SHORT;
    private volatile NumberFormatMode balanceMode = NumberFormatMode.SHORT;
    private volatile NumberFormatMode baltopMode = NumberFormatMode.SHORT;
    private volatile int shortDecimals = 2;
    private volatile String[] numberSuffixes = {"K", "M", "B", "T"};
    private volatile String playtimeHoursSuffix = "h";
    private volatile String playtimeMinutesSuffix = "m";
    private volatile String playtimeSecondsSuffix = "s";
    private volatile Component prefix = Component.empty();
    private volatile boolean leaderboardAnimationEnabled = true;
    private volatile int leaderboardAnimationTicksPerHead = 2;
    private volatile Sound leaderboardAnimationSound = Sound.ENTITY_ITEM_PICKUP;
    private volatile float leaderboardAnimationVolume = 0.35f;
    private volatile float leaderboardAnimationStartPitch = 0.8f;
    private volatile float leaderboardAnimationEndPitch = 1.6f;
    private volatile List<RankTier> duelRankTiers = List.of(
            new RankTier("unranked", 0, "<gray>Unranked", "\u25CF", Material.PAPER));

    public PluginConfig(Plugin plugin) {
        this.plugin = plugin;
        loadBundledDefaults();
        this.config.setDefaults(defaults);
        applySettings();
    }

    private void loadBundledDefaults() {
        try (InputStream in = plugin.getResource("config.yml")) {
            if (in == null) {
                return;
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                defaults.load(reader);
            }
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not read the bundled default config.yml", e);
        }
    }

    /**
     * Reads {@code config.yml} again. Before loading, every key that exists in the bundled
     * {@code config.yml} but is missing from the server's file is added to the file and saved.
     * Existing values and comments are kept, so updating the plugin adds new
     * sections such as {@code ranks-gui} without touching customized messages. On failure the
     * previous settings stay active.
     *
     * @return {@code true} when the new file was loaded
     */
    public boolean reload() {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.exists()) {
            try {
                plugin.saveResource("config.yml", false);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not write the default config.yml", e);
                return false;
            }
        }
        YamlConfiguration loaded = new YamlConfiguration();
        try {
            loaded.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not load config.yml. Keeping the previous settings.", e);
            return false;
        }
        boolean migrated = migrateLegacyMineConfig(loaded);
        boolean prepUpdated = migratePreparationSeconds(loaded);
        boolean resultsHudMoved = migrateResultsScreenHud(loaded);
        boolean eloUpdated = migrateDuelElo(loaded);
        int added = mergeMissingKeys(loaded, defaults);
        if (added > 0 || migrated || prepUpdated || resultsHudMoved || eloUpdated) {
            try {
                loaded.save(file);
                if (migrated) {
                    plugin.getLogger().info("Moved the old 'mine' settings in config.yml to the new 'mines' section. Your values were kept.");
                }
                if (prepUpdated) {
                    plugin.getLogger().info("Updated duels.settings.preparation-seconds from the old 30-second default to 10 in config.yml.");
                }
                if (resultsHudMoved) {
                    plugin.getLogger().info("Updated the results HUD section in config.yml to the v2.2.1 card layout. Custom sounds, delta styles, rank labels and distance were kept; old HUD shape and title/outcome keys were removed. The /duel stats bar stays in duels.results-screen.progress-bar.");
                }
                if (eloUpdated) {
                    plugin.getLogger().info("Updated duels.elo and duels.ranks.tiers in config.yml to the faster v2.2.2 defaults (k-factor 64, 25-45 ELO gains, 12-18 ELO losses, 100 ELO tier gaps). Custom values were kept.");
                }
                if (added > 0) {
                    plugin.getLogger().info("Added " + added + " missing default key(s) from the bundled config.yml to config.yml.");
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save the config.yml updates (migrated 'mines' settings or missing default keys). They are active now and will be written on the next successful start or reload.", e);
            }
        }
        loaded.setDefaults(defaults);
        this.config = loaded;
        applySettings();
        return true;
    }

    /**
     * v2.0.0 shipped with {@code duels.settings.preparation-seconds: 30}. When a config from
     * that version (it has no v2.1.0 ELO or rank tier section yet) still stores the old default
     * {@code 30}, it is moved to the new default {@code 10} once. Later changes are kept.
     *
     * @return {@code true} when the value was changed
     */
    private boolean migratePreparationSeconds(YamlConfiguration loaded) {
        if (loaded.contains("duels.elo.starting-elo") || loaded.contains("duels.ranks.tiers")) {
            return false;
        }
        if (loaded.getInt("duels.settings.preparation-seconds", -1) != 30) {
            return false;
        }
        loaded.set("duels.settings.preparation-seconds", 10);
        return true;
    }

    /** Defaults that v2.2.0 stored for the results-screen.hud.texts keys kept in v2.2.1. */
    private static final Map<String, String> V220_TEXT_DEFAULTS = Map.of(
            "delta-gain", "<green><bold>{delta}</bold></green>",
            "delta-loss", "<red><bold>{delta}</bold></red>",
            "delta-none", "<gray>0</gray>",
            "max-rank", "<gold><bold>MAX</bold></gold>",
            "progress-left", "{left_rank}",
            "progress-right", "{right_rank}");

    /** Defaults that v2.1.0 stored for the root results-screen text keys. */
    private static final Map<String, String> V210_TEXT_DEFAULTS = Map.of(
            "delta-gain", "<green><bold>{delta} ELO</bold></green>",
            "delta-loss", "<red><bold>{delta} ELO</bold></red>",
            "delta-none", "<gray>No ELO change</gray>",
            "max-rank", "<gold><bold>MAX</bold></gold>");

    /** v2.2.1 defaults for the carried text keys whose format changed with the new card. */
    private static final Map<String, String> V221_TEXT_DEFAULTS = Map.of(
            "delta-gain", "<green><bold>{delta}</bold></green>",
            "delta-loss", "<red><bold>{delta}</bold></red>",
            "delta-none", "<gray><bold>0</bold></gray>",
            "max-rank", "<gray>Max Rank</gray>",
            "progress-left", "<gray>{left_rank_plain}</gray>",
            "progress-right", "<gray>{right_rank_plain}</gray>");

    /**
     * Moves a v2.1.0 or v2.2.0 results-screen layout to the v2.2.1 card layout once.
     *
     * <p>v2.2.0 stored the HUD shape under {@code duels.results-screen.hud} (border, panel,
     * accent, emblem, progress-bar, layout, text-scale, sounds and texts). v2.2.1 replaces that
     * card with the reference card layout whose geometry, materials, text scales, sounds and
     * texts live directly under {@code duels.results-screen}. This move keeps customized
     * sounds, delta styles, rank labels, max-rank text and a custom distance, drops the old HUD
     * shape and the obsolete title, victory, defeat, rank-line, rank-up, rank-down and footer
     * keys, and changes the old default distances ({@code 3.0} in v2.1.0, {@code 2.2} in
     * v2.2.0) to the new default {@code 1.35}. The {@code duels.results-screen.progress-bar}
     * section is kept because {@code /duel stats} still uses it.</p>
     *
     * @return {@code true} when something was moved, updated or removed
     */
    private boolean migrateResultsScreenHud(YamlConfiguration loaded) {
        String base = "duels.results-screen.";
        if (loaded.contains(base + "panel-width") || loaded.contains(base + "backdrop-material")
                || loaded.contains(base + "fit-text")) {
            return false;
        }
        boolean v220 = loaded.contains(base + "hud");
        boolean v210 = loaded.contains(base + "title")
                || loaded.contains(base + "backdrop")
                || loaded.contains(base + "text-scale")
                || loaded.contains(base + "progress-line");
        if (!v220 && !v210) {
            return false;
        }
        boolean changed = false;
        loaded.setComments(base + "distance", List.of(
                "Distance in blocks in front of the viewer's eye. 1.35 makes the card large and crisp."));
        String oldRoot = v220 ? base + "hud.texts." : base;
        for (String key : new String[]{"delta-gain", "delta-loss", "delta-none", "max-rank",
                "progress-left", "progress-right"}) {
            String oldPath = oldRoot + key;
            if (!loaded.contains(oldPath)) {
                continue;
            }
            String value = loaded.getString(oldPath);
            if (value != null) {
                String updated = value;
                String oldDefault = v220 ? V220_TEXT_DEFAULTS.get(key) : V210_TEXT_DEFAULTS.get(key);
                if ((oldDefault != null && value.equals(oldDefault))
                        || (v220 && value.equals(V210_TEXT_DEFAULTS.get(key)))) {
                    updated = V221_TEXT_DEFAULTS.get(key);
                }
                loaded.set(base + "texts." + key, updated == null ? value : updated);
            }
            loaded.set(oldPath, null);
            changed = true;
        }
        if (v220) {
            ConfigurationSection oldSounds = loaded.getConfigurationSection(base + "hud.sounds");
            if (oldSounds != null && !loaded.contains(base + "sounds")) {
                copyValues(oldSounds, loaded.createSection(base + "sounds"));
            }
            loaded.set(base + "hud", null);
            changed = true;
        }
        if (v210) {
            for (String obsolete : new String[]{"title", "victory", "defeat", "rank-line", "rank-up",
                    "rank-down", "footer", "backdrop", "text-scale", "progress-line"}) {
                if (loaded.contains(base + obsolete)) {
                    loaded.set(base + obsolete, null);
                    changed = true;
                }
            }
        }
        double oldDefaultDistance = v220 ? 2.2 : 3.0;
        if (loaded.contains(base + "distance")
                && Math.abs(loaded.getDouble(base + "distance", oldDefaultDistance) - oldDefaultDistance) < 1.0E-9) {
            loaded.set(base + "distance", 1.35);
            changed = true;
        }
        return changed;
    }

    /** Old default tier minimums shipped up to v2.2.1, keyed by tier id. */
    private static final Map<String, Integer> V221_TIER_MIN_ELO = Map.of(
            "silver", 1000, "gold", 1200, "platinum", 1400,
            "diamond", 1600, "master", 1900, "sponge_champion", 2200);

    /** v2.2.2 default tier minimums (100 ELO gaps from Silver to Master). */
    private static final Map<String, Integer> V222_TIER_MIN_ELO = Map.of(
            "silver", 1050, "gold", 1150, "platinum", 1250,
            "diamond", 1350, "master", 1450, "sponge_champion", 1600);

    /**
     * Moves a config from v2.2.1 or older to the faster v2.2.2 ELO defaults once: the old
     * default {@code k-factor: 32} becomes {@code 64}, and the bundled tier thresholds are
     * tightened to 100 ELO gaps when they still hold their old default values. Configs that
     * already have the new {@code min-win-gain} key are left untouched, and custom values are
     * never overwritten.
     *
     * @return {@code true} when something was updated
     */
    private boolean migrateDuelElo(YamlConfiguration loaded) {
        if (loaded.contains("duels.elo.min-win-gain") || loaded.contains("duels.elo.max-win-gain")) {
            return false;
        }
        if (!loaded.contains("duels.elo") && !loaded.contains("duels.ranks.tiers")) {
            return false;
        }
        boolean changed = false;
        if (loaded.contains("duels.elo.k-factor")
                && Math.abs(loaded.getDouble("duels.elo.k-factor", 32.0) - 32.0) < 1.0E-9) {
            loaded.set("duels.elo.k-factor", 64);
            changed = true;
        }
        for (Map.Entry<String, Integer> entry : V221_TIER_MIN_ELO.entrySet()) {
            String path = "duels.ranks.tiers." + entry.getKey() + ".min-elo";
            Integer replacement = V222_TIER_MIN_ELO.get(entry.getKey());
            if (replacement != null && loaded.contains(path)
                    && loaded.getInt(path, entry.getValue()) == entry.getValue()) {
                loaded.set(path, replacement);
                changed = true;
            }
        }
        return changed;
    }

    /** Copies every value of a configuration section into another section, keeping the tree shape. */
    private static void copyValues(ConfigurationSection source, ConfigurationSection target) {
        for (String key : source.getKeys(false)) {
            ConfigurationSection child = source.getConfigurationSection(key);
            if (child != null) {
                ConfigurationSection targetChild = target.getConfigurationSection(key);
                if (targetChild == null) {
                    targetChild = target.createSection(key);
                }
                copyValues(child, targetChild);
            } else {
                target.set(key, source.get(key));
            }
        }
    }

    /**
     * Copies every key from {@code source} that is missing in {@code target} into {@code target}.
     * Values that already exist in {@code target} are never changed, and comments of newly added
     * keys are copied from the bundled defaults.
     *
     * @return the number of added keys, including sections
     */
    private int mergeMissingKeys(ConfigurationSection target, ConfigurationSection source) {
        int added = 0;
        for (String key : source.getKeys(false)) {
            if (source.isConfigurationSection(key)) {
                ConfigurationSection sourceChild = source.getConfigurationSection(key);
                ConfigurationSection targetChild = target.getConfigurationSection(key);
                if (targetChild == null) {
                    if (target.contains(key)) {
                        // The server owner replaced this section with a plain value: keep it.
                        plugin.getLogger().warning("config.yml key '" + fullPath(target, key)
                                + "' is not a section. Its value in the file is kept and the bundled defaults are used for it in memory.");
                        continue;
                    }
                    targetChild = target.createSection(key);
                    copyComments(source, key, target, key);
                    added++;
                }
                added += mergeMissingKeys(targetChild, sourceChild);
            } else if (!target.contains(key)) {
                target.set(key, source.get(key));
                copyComments(source, key, target, key);
                added++;
            }
        }
        return added;
    }

    /** Old config.yml paths from 1.7.1 and earlier mapped to their new paths under "mines". */
    private static final Map<String, String> LEGACY_MINE_KEYS = buildLegacyMineKeys();

    private static Map<String, String> buildLegacyMineKeys() {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("mine.wand.material", "mines.wand.material");
        keys.put("mine.wand.name", "mines.wand.name");
        keys.put("mine.wand.lore", "mines.wand.lore");
        keys.put("mine.settings.blocks-per-tick", "mines.settings.blocks-per-tick");
        keys.put("mine.settings.max-volume", "mines.settings.max-volume");
        keys.put("mine.settings.teleport-players", "mines.settings.teleport-players");
        keys.put("mine.settings.broadcast-enabled", "mines.broadcast-reset");
        keys.put("mine.permission.message-cooldown", "mines.permission.message-cooldown");
        keys.put("mine.permission.none-text", "mines.permission.none-text");
        keys.put("mine.formats.countdown", "mines.formats.countdown");
        keys.put("mine.formats.interval", "mines.formats.interval");
        keys.put("mine.formats.units.days", "mines.formats.units.days");
        keys.put("mine.formats.units.hours", "mines.formats.units.hours");
        keys.put("mine.formats.units.minutes", "mines.formats.units.minutes");
        keys.put("mine.formats.units.seconds", "mines.formats.units.seconds");
        keys.put("mine.placeholders.no-timer", "mines.placeholders.no-timer");
        keys.put("mine.reset.broadcast", "mines.reset-broadcast");
        keys.put("mine.reset.actionbar", "mines.reset-actionbar");
        keys.put("mine.messages.wand-given", "mines.wand-given");
        keys.put("mine.messages.pos1-set", "mines.pos1-set");
        keys.put("mine.messages.pos1-set-first", "mines.pos1-set-first");
        keys.put("mine.messages.pos2-set", "mines.pos2-set");
        keys.put("mine.messages.pos2-set-first", "mines.pos2-set-first");
        keys.put("mine.messages.selection-missing", "mines.no-selection");
        keys.put("mine.messages.selection-world-mismatch", "mines.different-worlds");
        keys.put("mine.messages.invalid-name", "mines.invalid-name");
        keys.put("mine.messages.already-exists", "mines.already-exists");
        keys.put("mine.messages.not-found", "mines.not-found");
        keys.put("mine.messages.volume-too-large", "mines.volume-too-large");
        keys.put("mine.messages.created", "mines.created");
        keys.put("mine.messages.invalid-material", "mines.invalid-block");
        keys.put("mine.messages.invalid-percent", "mines.invalid-percentage");
        keys.put("mine.messages.percent-sum", "mines.percent-sum");
        keys.put("mine.messages.composition-set", "mines.blocks-set");
        keys.put("mine.messages.invalid-time", "mines.invalid-time");
        keys.put("mine.messages.timer-set", "mines.timer-set");
        keys.put("mine.messages.no-composition", "mines.no-composition");
        keys.put("mine.messages.world-missing", "mines.world-missing");
        keys.put("mine.messages.reset-started", "mines.reset-manual");
        keys.put("mine.messages.permission-info", "mines.permission-info");
        keys.put("mine.messages.invalid-permission", "mines.invalid-permission");
        keys.put("mine.messages.deleted", "mines.deleted");
        keys.put("mine.messages.list.header", "mines.list-header");
        keys.put("mine.messages.list.empty", "mines.list-empty");
        keys.put("mine.messages.list.entry", "mines.list-entry");
        keys.put("mine.messages.list.no-blocks", "mines.list-no-blocks");
        keys.put("mine-no-permission", "mines.no-permission");
        keys.put("mine-permission-updated", "mines.permission-updated");
        return keys;
    }

    /**
     * Moves values from the pre-1.7.2 {@code mine.*} layout, {@code mine-no-permission},
     * {@code mine-permission-updated} and {@code usage-text.mine} to the new {@code mines.*}
     * layout. Values that already exist in the new layout are never overwritten.
     *
     * @return {@code true} when something was moved or removed
     */
    private boolean migrateLegacyMineConfig(YamlConfiguration loaded) {
        boolean changed = false;
        for (Map.Entry<String, String> entry : LEGACY_MINE_KEYS.entrySet()) {
            String oldPath = entry.getKey();
            String newPath = entry.getValue();
            if (loaded.contains(oldPath) && !loaded.contains(newPath)) {
                loaded.set(newPath, loaded.get(oldPath));
                changed = true;
            }
        }
        for (String obsolete : new String[]{"mine", "mine-no-permission", "mine-permission-updated", "usage-text.mine"}) {
            if (loaded.contains(obsolete)) {
                loaded.set(obsolete, null);
                changed = true;
            }
        }
        return changed;
    }

    private static String fullPath(ConfigurationSection section, String key) {
        String parent = section.getCurrentPath();
        return parent.isEmpty() ? key : parent + "." + key;
    }

    private static void copyComments(ConfigurationSection source, String sourceKey,
                                     ConfigurationSection target, String targetKey) {
        List<String> comments = source.getComments(sourceKey);
        if (!comments.isEmpty()) {
            target.setComments(targetKey, comments);
        }
        List<String> inlineComments = source.getInlineComments(sourceKey);
        if (!inlineComments.isEmpty()) {
            target.setInlineComments(targetKey, inlineComments);
        }
    }

    private void applySettings() {
        globalMode = parseMode(config.getString("number-format.mode"), NumberFormatMode.SHORT,
                "number-format.mode", false);
        shortDecimals = clamp(config.getInt("number-format.short-decimals", 2), 0, 4);
        balanceMode = parseMode(config.getString("number-format.balance-mode"), globalMode,
                "number-format.balance-mode", true);
        baltopMode = parseMode(config.getString("number-format.baltop-mode"), globalMode,
                "number-format.baltop-mode", true);
        numberSuffixes = new String[]{
                suffix("suffixes.number.thousand", "K"),
                suffix("suffixes.number.million", "M"),
                suffix("suffixes.number.billion", "B"),
                suffix("suffixes.number.trillion", "T")
        };
        playtimeHoursSuffix = suffix("suffixes.playtime.hours", "h");
        playtimeMinutesSuffix = suffix("suffixes.playtime.minutes", "m");
        playtimeSecondsSuffix = suffix("suffixes.playtime.seconds", "s");
        String prefixText = config.getString("prefix", "");
        prefix = (prefixText == null || prefixText.isEmpty()) ? Component.empty() : Text.parse(prefixText);
        leaderboardAnimationEnabled = config.getBoolean("leaderboard-gui.animation.enabled", true);
        leaderboardAnimationTicksPerHead = clamp(config.getInt("leaderboard-gui.animation.ticks-per-head", 2), 1, 200);
        leaderboardAnimationSound = parseSound(config.getString("leaderboard-gui.animation.sound"),
                "leaderboard-gui.animation.sound");
        leaderboardAnimationVolume = finiteFloat(config.getDouble("leaderboard-gui.animation.volume", 0.35), 0.35, 0.0, 1.0);
        leaderboardAnimationStartPitch = finiteFloat(config.getDouble("leaderboard-gui.animation.start-pitch", 0.8), 0.8, 0.5, 2.0);
        leaderboardAnimationEndPitch = finiteFloat(config.getDouble("leaderboard-gui.animation.end-pitch", 1.6), 1.6, 0.5, 2.0);
        duelRankTiers = loadDuelRankTiers();
    }

    /**
     * Reads the ranked tiers from {@code duels.ranks.tiers.<id>} (min-elo, display, icon,
     * item) and sorts them by min-elo, lowest first. Missing or empty sections fall back to
     * one gray Unranked tier so the duel system always has a valid tier list.
     */
    private List<RankTier> loadDuelRankTiers() {
        List<RankTier> tiers = new ArrayList<>();
        ConfigurationSection section = config.getConfigurationSection("duels.ranks.tiers");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ConfigurationSection tier = section.getConfigurationSection(key);
                if (tier == null) {
                    plugin.getLogger().warning("config.yml key 'duels.ranks.tiers." + key + "' is not a section. It was ignored.");
                    continue;
                }
                String id = key.trim().toLowerCase(Locale.ROOT);
                if (id.isEmpty()) {
                    continue;
                }
                int minElo = Math.max(0, tier.getInt("min-elo", 0));
                String display = tier.getString("display", "");
                if (display == null || display.isBlank()) {
                    display = "<gray>" + Character.toUpperCase(id.charAt(0)) + id.substring(1);
                }
                String icon = tier.getString("icon", "\u25CF");
                String rawItem = tier.getString("item", "PAPER");
                Material item = rawItem == null || rawItem.isBlank() ? null : Material.matchMaterial(rawItem.trim());
                if (item == null || item.isAir() || !item.isItem()) {
                    plugin.getLogger().warning("Invalid item '" + rawItem + "' for duels.ranks.tiers." + key
                            + ".item. Using PAPER.");
                    item = Material.PAPER;
                }
                tiers.add(new RankTier(id, minElo, display, icon == null ? "" : icon, item));
            }
        }
        if (tiers.isEmpty()) {
            tiers.add(new RankTier("unranked", 0, "<gray>Unranked", "\u25CF", Material.PAPER));
        }
        tiers.sort(Comparator.comparingInt(RankTier::minElo));
        return List.copyOf(tiers);
    }

    /**
     * Accepts a Bukkit Sound name such as ENTITY_ITEM_PICKUP, a namespaced key such as
     * entity.item.pickup or minecraft:entity.item.pickup.
     */
    private Sound parseSound(String raw, String path) {
        if (raw == null || raw.isBlank()) {
            return Sound.ENTITY_ITEM_PICKUP;
        }
        Sound matched = lookupSound(raw.trim());
        if (matched != null) {
            return matched;
        }
        plugin.getLogger().warning("Unknown value '" + raw + "' for " + path + ". Using ENTITY_ITEM_PICKUP.");
        return Sound.ENTITY_ITEM_PICKUP;
    }

    private static Map<String, Sound> soundLookup;

    private static synchronized Sound lookupSound(String raw) {
        if (soundLookup == null) {
            Map<String, Sound> lookup = new LinkedHashMap<>();
            for (Sound sound : Registry.SOUNDS) {
                NamespacedKey key = Registry.SOUNDS.getKey(sound);
                if (key == null) {
                    continue;
                }
                String path = key.getKey().toLowerCase(Locale.ROOT);
                lookup.put(path, sound);
                lookup.put(key.toString().toLowerCase(Locale.ROOT), sound);
                lookup.put(path.replace('.', '_'), sound);
            }
            soundLookup = lookup;
        }
        String value = raw.toLowerCase(Locale.ROOT);
        Sound direct = soundLookup.get(value);
        if (direct != null) {
            return direct;
        }
        NamespacedKey key = NamespacedKey.fromString(value);
        if (key != null) {
            try {
                return Registry.SOUNDS.get(key);
            } catch (RuntimeException ignored) {
                // Unknown or unsupported key; report it as unknown below.
            }
        }
        return null;
    }

    private static float finiteFloat(double value, double fallback, double min, double max) {
        double chosen = Double.isFinite(value) ? value : fallback;
        return (float) Math.max(min, Math.min(max, chosen));
    }

    /** Reads a suffix text; an empty string is kept, only a missing key uses the fallback. */
    private String suffix(String path, String fallback) {
        String value = config.getString(path);
        return value == null ? fallback : value;
    }

    private NumberFormatMode parseMode(String raw, NumberFormatMode fallback, String path, boolean allowDefault) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (allowDefault && upper.equals("DEFAULT")) {
            return fallback;
        }
        return switch (upper) {
            case "SHORT" -> NumberFormatMode.SHORT;
            case "COMMAS" -> NumberFormatMode.COMMAS;
            default -> {
                plugin.getLogger().warning("Unknown value '" + raw + "' for " + path + ". Using " + fallback + ".");
                yield fallback;
            }
        };
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------------ text access

    public String string(String path) {
        String value = config.getString(path);
        return value == null ? "" : value;
    }

    public String string(String path, String fallback) {
        String value = config.getString(path);
        return value == null ? fallback : value;
    }

    public int getInt(String path, int fallback) {
        return config.getInt(path, fallback);
    }

    public double getDouble(String path, double fallback) {
        return config.getDouble(path, fallback);
    }

    public boolean getBoolean(String path, boolean fallback) {
        return config.getBoolean(path, fallback);
    }

    public List<String> stringList(String path) {
        List<String> value = config.getStringList(path);
        return value == null ? List.of() : value;
    }

    public Component component(String path, TagResolver... resolvers) {
        return Text.parse(string(path), resolvers);
    }

    public Component itemComponent(String path, TagResolver... resolvers) {
        return Text.parseItem(string(path), resolvers);
    }

    public List<Component> itemLore(String path, TagResolver... resolvers) {
        List<String> lines = stringList(path);
        List<Component> lore = new ArrayList<>(lines.size());
        for (String line : lines) {
            lore.add(Text.parseItem(line, resolvers));
        }
        return lore;
    }

    /** Returns the parsed message with the configured prefix in front of it. */
    public Component prefixed(String path, TagResolver... resolvers) {
        return prefix.append(component(path, resolvers));
    }

    /** Returns a raw MiniMessage text with the configured prefix in front of it. */
    public Component prefixedText(String text, TagResolver... resolvers) {
        return prefix.append(componentText(text, resolvers));
    }

    /** Returns a raw MiniMessage text without the prefix. */
    public Component componentText(String text, TagResolver... resolvers) {
        return Text.parse(text, resolvers);
    }

    public void send(CommandSender sender, String path, TagResolver... resolvers) {
        sender.sendMessage(prefixed(path, resolvers));
    }

    /** Sends a raw MiniMessage text with the configured prefix in front of it. */
    public void sendText(CommandSender sender, String text, TagResolver... resolvers) {
        sender.sendMessage(prefixedText(text, resolvers));
    }

    public void sendRaw(CommandSender sender, String path, TagResolver... resolvers) {
        sender.sendMessage(component(path, resolvers));
    }

    public void sendActionBar(Player player, String path, TagResolver... resolvers) {
        player.sendActionBar(component(path, resolvers));
    }

    /** Sends every configured MiniMessage line of a list without the prefix. */
    public void sendLines(CommandSender sender, String path) {
        for (String line : stringList(path)) {
            sender.sendMessage(Text.parse(line));
        }
    }

    // ------------------------------------------------------------------ number and unit formatting

    public String format(long value) {
        return format(value, FormatContext.GENERAL);
    }

    public String format(long value, FormatContext context) {
        NumberFormatMode mode = switch (context) {
            case BALANCE -> balanceMode;
            case BALTOP -> baltopMode;
            case GENERAL -> globalMode;
        };
        return NumberUtil.format(value, mode, shortDecimals, numberSuffixes);
    }

    public String formatBalance(long value) {
        return format(value, FormatContext.BALANCE);
    }

    public String formatBaltop(long value) {
        return format(value, FormatContext.BALTOP);
    }

    /** Compact SHORT format with the configured decimals and suffixes, whatever the display mode is. */
    public String formatShort(long value) {
        return NumberUtil.formatShort(value, shortDecimals, numberSuffixes);
    }

    /** Formatted playtime with the configured hour, minute and second suffixes. */
    public String formatPlaytime(long totalSeconds) {
        return NumberUtil.formatPlaytime(totalSeconds, playtimeHoursSuffix, playtimeMinutesSuffix, playtimeSecondsSuffix);
    }

    /** Exact number with thousands separators, independent of the display mode. */
    public String raw(long value) {
        return NumberUtil.formatCommas(value);
    }

    public String unit(long value) {
        String configured = string(value == 1L ? "currency.singular" : "currency.plural");
        if (configured.isBlank()) {
            return value == 1L ? "coin" : "coins";
        }
        return configured;
    }

    public String unitTitle(long value) {
        String configured = string(value == 1L ? "currency.title-singular" : "currency.title-plural");
        if (configured.isBlank()) {
            return value == 1L ? "Coin" : "Coins";
        }
        return configured;
    }

    // ------------------------------------------------------------------ leaderboard stats

    /**
     * Returns the configured theme color of a stat as a MiniMessage string, with legacy color
     * codes converted. The result is meant for {@link Placeholder#parsed(String, String)} so
     * the color applies to the text that follows it.
     */
    public String statColorTag(StatType type) {
        String raw = string("leaderboard-stats." + type.key() + ".color");
        if (raw.isBlank()) {
            raw = defaultStatColor(type);
        }
        return Text.convertLegacy(raw);
    }

    /** Configured label of a stat, used in GUI lore and sort descriptions. */
    public String statLabel(StatType type) {
        String label = string("leaderboard-stats." + type.key() + ".label");
        return label.isBlank() ? defaultStatLabel(type) : label;
    }

    /** Configured "Your ..." label of a stat on holograms. */
    public String yourLabel(StatType type) {
        String label = string("leaderboard-stats." + type.key() + ".your-label");
        return label.isBlank() ? statLabel(type) : label;
    }

    /** Formatted stat value for GUIs and holograms. */
    public String formatStat(StatType type, long value) {
        return switch (type) {
            case BALTOP -> formatBaltop(value);
            case KILLS, DEATHS -> raw(value);
            case PLAYTIME -> formatPlaytime(value);
        };
    }

    /** Exact stat value for the {raw_value} placeholder: coins, kills, deaths or seconds. */
    public String rawStat(StatType type, long value) {
        return type == StatType.PLAYTIME ? Long.toString(value) : raw(value);
    }

    /**
     * Resolvers shared by every leaderboard template: {stat}, {stat_label}, {your_label}
     * and {stat_color}.
     */
    public TagResolver[] statResolvers(StatType type) {
        return new TagResolver[]{
                Placeholder.unparsed("stat", type.key()),
                Placeholder.unparsed("stat_label", statLabel(type)),
                Placeholder.unparsed("your_label", yourLabel(type)),
                Placeholder.parsed("stat_color", statColorTag(type))
        };
    }

    private static String defaultStatColor(StatType type) {
        return switch (type) {
            case BALTOP -> "<green>";
            case KILLS -> "<red>";
            case DEATHS -> "<dark_red>";
            case PLAYTIME -> "<aqua>";
        };
    }

    private static String defaultStatLabel(StatType type) {
        return switch (type) {
            case BALTOP -> "Balance";
            case KILLS -> "Kills";
            case DEATHS -> "Deaths";
            case PLAYTIME -> "Playtime";
        };
    }

    // ------------------------------------------------------------------ leaderboard holograms

    /** Seconds between automatic hologram text refreshes, clamped to 1-300. */
    public int hologramUpdateIntervalSeconds() {
        return clamp(getInt("leaderboard-hologram.update-interval-seconds", 5), 1, 300);
    }

    /** Billboard mode of holograms. Unknown values fall back to VERTICAL. */
    public Display.Billboard hologramBillboard() {
        String raw = string("leaderboard-hologram.billboard", "VERTICAL").trim().toUpperCase(Locale.ROOT);
        if (raw.isEmpty()) {
            return Display.Billboard.VERTICAL;
        }
        try {
            return Display.Billboard.valueOf(raw);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Unknown leaderboard-hologram.billboard value '" + raw + "'. Using VERTICAL.");
            return Display.Billboard.VERTICAL;
        }
    }

    public boolean hologramShadow() {
        return getBoolean("leaderboard-hologram.shadow", true);
    }

    public boolean hologramSeeThrough() {
        return getBoolean("leaderboard-hologram.see-through", false);
    }

    /** Maximum line width of a hologram in pixels, clamped to 1-1000. */
    public int hologramLineWidth() {
        return clamp(getInt("leaderboard-hologram.line-width", 200), 1, 1000);
    }

    /** Number of ranked entries shown on a hologram, clamped to 1-10. */
    public int hologramTopEntries() {
        return clamp(getInt("leaderboard-hologram.top-entries", 10), 1, 10);
    }

    /** Smallest allowed hologram scale. */
    public double hologramMinScale() {
        double value = getDouble("leaderboard-hologram.min-scale", 0.2);
        return Double.isFinite(value) && value > 0.0 && value <= 100.0 ? value : 0.2;
    }

    /** Largest allowed hologram scale, never below the minimum. */
    public double hologramMaxScale() {
        double min = hologramMinScale();
        double value = getDouble("leaderboard-hologram.max-scale", 5.0);
        return Double.isFinite(value) && value >= min && value <= 100.0 ? value : Math.max(min, 5.0);
    }

    // ------------------------------------------------------------------ PlaceholderAPI fallbacks

    /** Text used by {@code %sponge_top_<stat>_<rank>_name%} when that rank is empty. */
    public String placeholderEmptyName() {
        return string("placeholders.empty-name", "---");
    }

    /** Text used by {@code %sponge_top_<stat>_<rank>_value%} when that rank is empty. */
    public String placeholderEmptyValue() {
        return string("placeholders.empty-value", "---");
    }

    /** Text used by {@code %sponge_rank_<stat>%} when the player has no account yet. */
    public String placeholderUnranked() {
        return string("placeholders.unranked", "-");
    }

    // ------------------------------------------------------------------ leaderboard animation

    /** Whether the leaderboard GUI reveals player heads one by one. */
    public boolean leaderboardAnimationEnabled() {
        return leaderboardAnimationEnabled;
    }

    /** Ticks between two heads during the leaderboard reveal animation, clamped to 1-200. */
    public int leaderboardAnimationTicksPerHead() {
        return leaderboardAnimationTicksPerHead;
    }

    /** Sound played for every revealed leaderboard head. */
    public Sound leaderboardAnimationSound() {
        return leaderboardAnimationSound;
    }

    /** Volume of the leaderboard reveal sound, clamped to 0.0-1.0. */
    public float leaderboardAnimationVolume() {
        return leaderboardAnimationVolume;
    }

    /** Pitch of the first revealed leaderboard head, clamped to 0.5-2.0. */
    public float leaderboardAnimationStartPitch() {
        return leaderboardAnimationStartPitch;
    }

    /** Pitch of the last revealed leaderboard head, clamped to 0.5-2.0. */
    public float leaderboardAnimationEndPitch() {
        return leaderboardAnimationEndPitch;
    }

    // ------------------------------------------------------------------ mines

    /** Blocks placed per tick while a mine resets, clamped to 1-100,000. */
    public int mineBlocksPerTick() {
        return clamp(getInt("mines.settings.blocks-per-tick", 4000), 1, 100_000);
    }

    /** Largest mine volume that can be created, clamped to 1-{@value Mine#MAX_VOLUME_LIMIT}. */
    public int mineMaxVolume() {
        return clamp(getInt("mines.settings.max-volume", 1_000_000), 1, Mine.MAX_VOLUME_LIMIT);
    }

    /** Whether players inside a mine are teleported to its top before blocks are placed. */
    public boolean mineTeleportPlayers() {
        return getBoolean("mines.settings.teleport-players", true);
    }

    /** Whether the reset broadcast is sent when a reset starts. */
    public boolean mineBroadcastReset() {
        return getBoolean("mines.broadcast-reset", true);
    }

    /**
     * Radius in blocks for reset broadcasts. {@code 0} sends the broadcast to every online
     * player; a positive value limits it to players near or inside the mine (minimum 1 block).
     */
    public double mineResetRadius() {
        double radius = getDouble("mines.reset-radius", 0.0);
        if (!Double.isFinite(radius) || radius <= 0.0) {
            return 0.0;
        }
        return Math.max(1.0, radius);
    }

    /** Format of countdowns such as {@code %sponge_mine_<name>_time%}. */
    public MineTime.Format mineCountdownFormat() {
        return parseMineFormat(string("mines.formats.countdown", "CLOCK"), "mines.formats.countdown", MineTime.Format.CLOCK);
    }

    /** Format of total reset intervals such as {@code %sponge_mine_<name>_interval%}. */
    public MineTime.Format mineIntervalFormat() {
        return parseMineFormat(string("mines.formats.interval", "UNITS"), "mines.formats.interval", MineTime.Format.UNITS);
    }

    private MineTime.Format parseMineFormat(String raw, String path, MineTime.Format fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "CLOCK" -> MineTime.Format.CLOCK;
            case "UNITS" -> MineTime.Format.UNITS;
            default -> {
                plugin.getLogger().warning("Unknown value '" + raw + "' for " + path + ". Using " + fallback + ".");
                yield fallback;
            }
        };
    }

    private String mineUnit(String unit, String fallback) {
        return string("mines.formats.units." + unit, fallback);
    }

    /** Remaining mine countdown with the configured {@code mines.formats.countdown} format. */
    public String formatMineCountdown(long totalSeconds) {
        return MineTime.format(totalSeconds, mineCountdownFormat(), false,
                mineUnit("days", "d"), mineUnit("hours", "h"), mineUnit("minutes", "m"), mineUnit("seconds", "s"));
    }

    /** Total mine reset interval with the configured {@code mines.formats.interval} format. */
    public String formatMineInterval(long totalSeconds) {
        return MineTime.format(totalSeconds, mineIntervalFormat(), true,
                mineUnit("days", "d"), mineUnit("hours", "h"), mineUnit("minutes", "m"), mineUnit("seconds", "s"));
    }

    /** Fallback text for mine placeholders and messages when a mine has no timer. */
    public String mineNoTimer() {
        return string("mines.placeholders.no-timer", "--:--");
    }

    /** Fallback text for the block list of a mine that has no blocks set. */
    public String mineNoBlocks() {
        return string("mines.list-no-blocks", "not set");
    }

    /** Seconds between "no permission" chat messages for the same player, clamped to 0-3600. */
    public int minePermissionMessageCooldown() {
        return clamp(getInt("mines.permission.message-cooldown", 3), 0, 3600);
    }

    /** Text used for {@code {permission}} when a mine has no required permission. */
    public String minePermissionNone() {
        return string("mines.permission.none-text", "none");
    }

    // ------------------------------------------------------------------ duels

    /** Seconds of the preparation phase before the arena teleport, clamped to 1-600. */
    public int duelPreparationSeconds() {
        return clamp(getInt("duels.settings.preparation-seconds", 10), 1, 600);
    }

    /** Seconds of the title countdown before a round, clamped to 1-30. */
    public int duelCountdownSeconds() {
        return clamp(getInt("duels.settings.countdown-seconds", 5), 1, 30);
    }

    /** Seconds between two rounds while the arena is restored, clamped to 0-60. */
    public int duelRoundPauseSeconds() {
        return clamp(getInt("duels.settings.round-pause-seconds", 3), 0, 60);
    }

    /** Seconds of the victory delay before the final cleanup, clamped to 0-60. */
    public int duelVictoryDelaySeconds() {
        return clamp(getInt("duels.settings.victory-delay-seconds", 3), 0, 60);
    }

    /** Seconds a duel request stays valid, clamped to 5-3600. */
    public int duelRequestExpireSeconds() {
        return clamp(getInt("duels.settings.request-expire-seconds", 60), 5, 3600);
    }

    /** Seconds between two requests from the same challenger to the same target, clamped to 0-3600. */
    public int duelRequestCooldownSeconds() {
        return clamp(getInt("duels.settings.request-cooldown-seconds", 5), 0, 3600);
    }

    /** Blocks restored per tick while applying an arena snapshot, clamped to 1-1,000,000. */
    public int duelRestoreBlocksPerTick() {
        return clamp(getInt("duels.settings.restore-blocks-per-tick", 25000), 1, 1_000_000);
    }

    /** Smallest match length, clamped to the Paper dialog range 1-15. */
    public int duelMinFirstTo() {
        return clamp(getInt("duels.settings.min-first-to", 1), 1, 15);
    }

    /** Largest match length, clamped to the Paper dialog range 1-15 and at least the minimum. */
    public int duelMaxFirstTo() {
        int min = duelMinFirstTo();
        return Math.max(min, clamp(getInt("duels.settings.max-first-to", 15), 1, 15));
    }

    /** Default "First to" value, clamped between the configured minimum and maximum. */
    public int duelDefaultFirstTo() {
        return clamp(getInt("duels.settings.defaults.first-to", 1), duelMinFirstTo(), duelMaxFirstTo());
    }

    public boolean duelDefaultKeepInventory() {
        return getBoolean("duels.settings.defaults.keep-inventory", true);
    }

    public boolean duelDefaultBuilding() {
        return getBoolean("duels.settings.defaults.building", false);
    }

    public boolean duelDefaultRekit() {
        return getBoolean("duels.settings.defaults.rekit", true);
    }

    /** Commands blocked during duel preparation and active duels. */
    public List<String> duelBlockedCommands() {
        return stringList("duels.settings.blocked-commands");
    }

    /** Title fade-in time in ticks, clamped to 0-200. */
    public int duelTitleFadeIn() {
        return clamp(getInt("duels.titles.fade-in", 0), 0, 200);
    }

    /** Title stay time in ticks, clamped to 1-200. */
    public int duelTitleStay() {
        return clamp(getInt("duels.titles.stay", 25), 1, 200);
    }

    /** Title fade-out time in ticks, clamped to 0-200. */
    public int duelTitleFadeOut() {
        return clamp(getInt("duels.titles.fade-out", 5), 0, 200);
    }

    /** Configured TRUE/FALSE text for boolean settings in duel lore and messages. */
    public String duelBoolText(boolean value) {
        return string(value ? "duels.values.true" : "duels.values.false", value ? "TRUE" : "FALSE");
    }

    // ------------------------------------------------------------------ duel ELO, ranks and results screen

    /** Sorted ranked tiers from {@code duels.ranks.tiers}. */
    public List<RankTier> duelRankTiers() {
        return duelRankTiers;
    }

    /** ELO of a player who has never played a duel, clamped to 0-10,000,000. */
    public int duelStartingElo() {
        return clamp(getInt("duels.elo.starting-elo", 1000), 0, 10_000_000);
    }

    /** K-factor of the Elo formula, clamped to 1-200. */
    public int duelKFactor() {
        return clamp(getInt("duels.elo.k-factor", 64), 1, 200);
    }

    /** Minimum ELO a win grants, clamped to 0-1000. */
    public int duelMinWinGain() {
        return clamp(getInt("duels.elo.min-win-gain", 25), 0, 1000);
    }

    /** Maximum ELO a win grants, clamped to 0-1000. */
    public int duelMaxWinGain() {
        return clamp(getInt("duels.elo.max-win-gain", 45), 0, 1000);
    }

    /** Minimum ELO a loss deducts, clamped to 0-1000. */
    public int duelMinLoss() {
        return clamp(getInt("duels.elo.min-loss", 12), 0, 1000);
    }

    /** Maximum ELO a loss deducts, clamped to 0-1000. */
    public int duelMaxLoss() {
        return clamp(getInt("duels.elo.max-loss", 18), 0, 1000);
    }

    /** Lowest ELO a lost duel can take a player to, clamped to 0-10,000,000. */
    public int duelMinElo() {
        return clamp(getInt("duels.elo.min-elo", 0), 0, 10_000_000);
    }

    /** When true, only duels with Keep Inventory ON change ELO and the duel record. */
    public boolean duelEloRequireKeepInventory() {
        return getBoolean("duels.elo.require-keep-inventory", false);
    }

    /** Seconds the results HUD stays visible, clamped to 0-60. */
    public int duelResultsSeconds() {
        return clamp(getInt("duels.results-screen.duration-seconds", 5), 0, 60);
    }

    /** True when the results HUD locks the viewer's camera to a spectator anchor. */
    public boolean duelResultsLockCamera() {
        return getBoolean("duels.results-screen.lock-camera", true);
    }

    /** Distance of the results HUD in front of the viewer's eye, clamped to 1.0-10.0 blocks. */
    public double duelResultsDistance() {
        double value = getDouble("duels.results-screen.distance", 1.35);
        return Double.isFinite(value) ? Math.max(1.0, Math.min(10.0, value)) : 1.35;
    }

    /** Ticks of the results HUD progress bar animation, clamped to 1-200. */
    public int duelResultsAnimationTicks() {
        return clamp(getInt("duels.results-screen.animation-ticks", 30), 1, 200);
    }

    /** Overall size multiplier of the results HUD panel, clamped to 0.25-4.0. */
    public double duelResultsScale() {
        double value = getDouble("duels.results-screen.scale", 1.0);
        return Double.isFinite(value) ? Math.max(0.25, Math.min(4.0, value)) : 1.0;
    }

    // ---- camera-locked 2D results HUD (BlockDisplay / ItemDisplay / TextDisplay)

    /** Material of the thin outer border frame. */
    public Material duelHudBorderMaterial() {
        return hudMaterial("border-material", Material.GRAY_CONCRETE);
    }

    /** Material of the solid dark inner card. */
    public Material duelHudBackdropMaterial() {
        return hudMaterial("backdrop-material", Material.BLACK_CONCRETE);
    }

    /** Material of the dark progress bar track. */
    public Material duelHudTrackMaterial() {
        return hudMaterial("bar-track-material", Material.GRAY_CONCRETE);
    }

    /** Material of the bright progress bar fill. */
    public Material duelHudFillMaterial() {
        return hudMaterial("bar-fill-material", Material.YELLOW_CONCRETE);
    }

    /** Material of the progress bar fill during the short rank-up flash. */
    public Material duelHudHighlightMaterial() {
        return hudMaterial("bar-highlight-material", Material.GOLD_BLOCK);
    }

    private Material hudMaterial(String key, Material fallback) {
        String path = "duels.results-screen." + key;
        String raw = config.getString(path);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        Material material = Material.matchMaterial(raw.trim());
        if (material == null || material.isAir() || !material.isBlock()) {
            plugin.getLogger().warning("Invalid block material '" + raw + "' for " + path + ". Using " + fallback + ".");
            return fallback;
        }
        return material;
    }

    public double duelHudBorderWidth() {
        return hudDouble("border-width", 1.32, 0.2, 10.0);
    }

    public double duelHudBorderHeight() {
        return hudDouble("border-height", 0.66, 0.1, 10.0);
    }

    public double duelHudBorderDepth() {
        return hudDouble("border-depth", 0.01, 0.001, 1.0);
    }

    public double duelHudPanelWidth() {
        return hudDouble("panel-width", 1.29, 0.2, 10.0);
    }

    public double duelHudPanelHeight() {
        return hudDouble("panel-height", 0.63, 0.1, 10.0);
    }

    public double duelHudBackdropDepth() {
        return hudDouble("backdrop-depth", 0.01, 0.001, 1.0);
    }

    public double duelHudIconScale() {
        return hudDouble("icon-scale", 0.34, 0.01, 2.0);
    }

    public double duelHudIconX() {
        return hudDouble("icon-x", 0.0, -5.0, 5.0);
    }

    public double duelHudIconY() {
        return hudDouble("icon-y", 0.315, -5.0, 5.0);
    }

    public double duelHudBarWidth() {
        return hudDouble("bar-width", 1.06, 0.1, 10.0);
    }

    public double duelHudBarHeight() {
        return hudDouble("bar-height", 0.042, 0.005, 2.0);
    }

    public double duelHudBarDepth() {
        return hudDouble("bar-depth", 0.01, 0.001, 1.0);
    }

    public double duelHudBarY() {
        return hudDouble("bar-y", -0.185, -5.0, 5.0);
    }

    public double duelHudLabelsY() {
        return hudDouble("labels-y", -0.255, -5.0, 5.0);
    }

    public double duelHudEloBarGap() {
        return hudDouble("elo-bar-gap", 0.025, 0.0, 2.0);
    }

    public double duelHudRankEloGap() {
        return hudDouble("rank-elo-gap", 0.02, 0.0, 2.0);
    }

    public double duelHudDeltaGap() {
        return hudDouble("delta-gap", 0.04, 0.0, 2.0);
    }

    public double duelHudLabelGap() {
        return hudDouble("label-gap", 0.05, 0.0, 2.0);
    }

    public double duelHudTextPadding() {
        return hudDouble("text-padding", 0.07, 0.0, 2.0);
    }

    public double duelHudIconGap() {
        return hudDouble("icon-gap", 0.01, 0.0, 2.0);
    }

    /** Whether HUD text shrinks as a group to fit the card when a line is too wide or too tall. */
    public boolean duelHudFitText() {
        return getBoolean("duels.results-screen.fit-text", true);
    }

    /** Maximum TextDisplay scale of one HUD label from {@code text-scale.<part>}. */
    public double duelHudTextScale(String part, double fallback) {
        return hudDouble("text-scale." + part, fallback, 0.02, 5.0);
    }

    /** Sound of one HUD sound section, or {@code null} when the sound is turned off. */
    public Sound duelHudSound(String section) {
        String path = "duels.results-screen.sounds." + section + ".sound";
        String raw = config.getString(path);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Sound sound = lookupSound(raw.trim());
        if (sound == null) {
            plugin.getLogger().warning("Unknown value '" + raw + "' for " + path + ". The sound is off.");
        }
        return sound;
    }

    public float duelHudSoundVolume(String section, float fallback) {
        String path = "duels.results-screen.sounds." + section + ".volume";
        return finiteFloat(getDouble(path, fallback), fallback, 0.0, 1.0);
    }

    public float duelHudSoundPitch(String section, float fallback) {
        String path = "duels.results-screen.sounds." + section + ".pitch";
        return finiteFloat(getDouble(path, fallback), fallback, 0.5, 2.0);
    }

    public float duelHudSoundStartPitch(String section, float fallback) {
        String path = "duels.results-screen.sounds." + section + ".start-pitch";
        return finiteFloat(getDouble(path, fallback), fallback, 0.5, 2.0);
    }

    public float duelHudSoundEndPitch(String section, float fallback) {
        String path = "duels.results-screen.sounds." + section + ".end-pitch";
        return finiteFloat(getDouble(path, fallback), fallback, 0.5, 2.0);
    }

    /** Ticks between two rising tick sounds while the bar fills, clamped to 1-20. */
    public int duelHudTickInterval() {
        return clamp(getInt("duels.results-screen.sounds.tick.interval-ticks", 2), 1, 20);
    }

    private double hudDouble(String path, double fallback, double min, double max) {
        double value = getDouble("duels.results-screen." + path, fallback);
        return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }
}

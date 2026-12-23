package net.spongekits.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.mine.Mine;
import net.spongekits.mine.MineTime;
import net.spongekits.stats.StatType;
import net.spongekits.util.NumberFormatMode;
import net.spongekits.util.NumberUtil;
import net.spongekits.util.Text;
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
import java.util.List;
import java.util.Locale;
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
        int added = mergeMissingKeys(loaded, defaults);
        if (added > 0) {
            try {
                loaded.save(file);
                plugin.getLogger().info("Added " + added + " missing default key(s) from the bundled config.yml to config.yml.");
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Could not save the missing default keys to config.yml. They are active now and will be written on the next successful start or reload.", e);
            }
        }
        loaded.setDefaults(defaults);
        this.config = loaded;
        applySettings();
        return true;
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

    public void send(CommandSender sender, String path, TagResolver... resolvers) {
        sender.sendMessage(prefixed(path, resolvers));
    }

    public void sendRaw(CommandSender sender, String path, TagResolver... resolvers) {
        sender.sendMessage(component(path, resolvers));
    }

    public void sendActionBar(Player player, String path, TagResolver... resolvers) {
        player.sendActionBar(component(path, resolvers));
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

    // ------------------------------------------------------------------ mines

    /** Blocks placed per tick while a mine resets, clamped to 1-100,000. */
    public int mineBlocksPerTick() {
        return clamp(getInt("mine.settings.blocks-per-tick", 4000), 1, 100_000);
    }

    /** Largest mine volume that can be created, clamped to 1-{@value Mine#MAX_VOLUME_LIMIT}. */
    public int mineMaxVolume() {
        return clamp(getInt("mine.settings.max-volume", 1_000_000), 1, Mine.MAX_VOLUME_LIMIT);
    }

    /** Whether players inside a mine are teleported to its top before blocks are placed. */
    public boolean mineTeleportPlayers() {
        return getBoolean("mine.settings.teleport-players", true);
    }

    /** Whether the reset broadcast is sent to online players when a reset starts. */
    public boolean mineBroadcastEnabled() {
        return getBoolean("mine.settings.broadcast-enabled", true);
    }

    /** Format of countdowns such as {@code %sponge_mine_<name>_time%}. */
    public MineTime.Format mineCountdownFormat() {
        return parseMineFormat(string("mine.formats.countdown", "CLOCK"), "mine.formats.countdown", MineTime.Format.CLOCK);
    }

    /** Format of total reset intervals such as {@code %sponge_mine_<name>_interval%}. */
    public MineTime.Format mineIntervalFormat() {
        return parseMineFormat(string("mine.formats.interval", "UNITS"), "mine.formats.interval", MineTime.Format.UNITS);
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
        return string("mine.formats.units." + unit, fallback);
    }

    /** Remaining mine countdown with the configured {@code mine.formats.countdown} format. */
    public String formatMineCountdown(long totalSeconds) {
        return MineTime.format(totalSeconds, mineCountdownFormat(), false,
                mineUnit("days", "d"), mineUnit("hours", "h"), mineUnit("minutes", "m"), mineUnit("seconds", "s"));
    }

    /** Total mine reset interval with the configured {@code mine.formats.interval} format. */
    public String formatMineInterval(long totalSeconds) {
        return MineTime.format(totalSeconds, mineIntervalFormat(), true,
                mineUnit("days", "d"), mineUnit("hours", "h"), mineUnit("minutes", "m"), mineUnit("seconds", "s"));
    }

    /** Fallback text for mine placeholders and messages when a mine has no timer. */
    public String mineNoTimer() {
        return string("mine.placeholders.no-timer", "--:--");
    }

    /** Fallback text for the block list of a mine that has no blocks set. */
    public String mineNoBlocks() {
        return string("mine.messages.list.no-blocks", "not set");
    }

    /** Seconds between "no permission" chat messages for the same player, clamped to 0-3600. */
    public int minePermissionMessageCooldown() {
        return clamp(getInt("mine.permission.message-cooldown", 3), 0, 3600);
    }

    /** Text used for {@code {permission}} when a mine has no required permission. */
    public String minePermissionNone() {
        return string("mine.permission.none-text", "none");
    }
}

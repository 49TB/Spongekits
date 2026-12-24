package net.spongekits.mine;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.command.SpongeCommand;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Handles {@code /sponge mine <wand|create|set|timer|reset|permission|broadcast|delete|list>} and
 * its tab completion. Every subcommand requires {@code sponge.admin}.
 */
public final class MineCommand {

    private static final Pattern PERCENT_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final List<String> SUBCOMMANDS = List.of(
            "wand", "create", "set", "timer", "reset", "permission", "broadcast", "delete", "list");
    private static final List<String> BROADCAST_SETTINGS = buildBroadcastSettings();
    private static final List<String> BROADCAST_SUGGESTIONS = buildBroadcastSuggestions();
    private static final List<String> RADIUS_SUGGESTIONS = List.of("inherit", "0", "32", "64", "128");
    private static final List<String> BOOLEAN_SUGGESTIONS = List.of("true", "false", "inherit");
    private static final List<String> INHERIT_SUGGESTION = List.of("inherit");
    private static final List<String> TIME_SUGGESTIONS = List.of(
            "30s", "1m", "5m", "10m", "15m", "30m", "1h", "1h30m", "6h", "1d");
    private static final List<String> PERCENT_SUGGESTIONS = List.of(
            "100", "99", "99.5", "50", "25", "10", "5", "1", "0.5");
    private static final Map<String, String> BLOCK_ALIASES = Map.ofEntries(
            Map.entry("coal", "COAL_ORE"),
            Map.entry("diamond", "DIAMOND_ORE"),
            Map.entry("iron", "IRON_ORE"),
            Map.entry("gold", "GOLD_ORE"),
            Map.entry("redstone", "REDSTONE_ORE"),
            Map.entry("lapis", "LAPIS_ORE"),
            Map.entry("emerald", "EMERALD_ORE"),
            Map.entry("copper", "COPPER_ORE"),
            Map.entry("quartz", "NETHER_QUARTZ_ORE"));
    private static final List<String> BLOCK_SUGGESTIONS = buildBlockSuggestions();

    private static List<String> buildBroadcastSettings() {
        List<String> settings = new ArrayList<>();
        settings.add("broadcast-reset");
        settings.add("reset-radius");
        for (Mine.ResetMessage message : Mine.ResetMessage.values()) {
            settings.add(message.key());
        }
        return List.copyOf(settings);
    }

    private static List<String> buildBroadcastSuggestions() {
        List<String> suggestions = new ArrayList<>(BROADCAST_SETTINGS);
        suggestions.add("reset");
        return List.copyOf(suggestions);
    }

    private final MineManager mines;
    private final PluginConfig config;

    public MineCommand(MineManager mines, PluginConfig config) {
        this.mines = mines;
        this.config = config;
    }

    // ------------------------------------------------------------------ dispatch

    public void handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission(SpongeCommand.PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length < 2) {
            sendHelp(sender);
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "wand" -> handleWand(sender, args);
            case "create" -> handleCreate(sender, args);
            case "set" -> handleSet(sender, args);
            case "timer" -> handleTimer(sender, args);
            case "reset" -> handleReset(sender, args);
            case "permission" -> handlePermission(sender, args);
            case "broadcast" -> handleBroadcast(sender, args);
            case "delete", "remove" -> handleDelete(sender, args);
            case "list" -> handleList(sender, args);
            default -> sendHelp(sender);
        }
    }

    private void sendHelp(CommandSender sender) {
        config.sendLines(sender, "mines.help");
        if (!config.string("mines.help-broadcast").isBlank()) {
            config.sendRaw(sender, "mines.help-broadcast");
        }
    }

    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (!sender.hasPermission(SpongeCommand.PERMISSION_ADMIN)) {
            return List.of();
        }
        if (args.length == 2) {
            return filter(SUBCOMMANDS, args[1]);
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            return switch (sub) {
                case "set", "timer", "reset", "permission", "broadcast", "delete", "remove" -> filter(mines.names(), args[2]);
                default -> List.of();
            };
        }
        if (sub.equals("broadcast")) {
            if (args.length == 4) {
                return filter(BROADCAST_SUGGESTIONS, args[3]);
            }
            if (args.length == 5) {
                return switch (args[3].toLowerCase(Locale.ROOT)) {
                    case "broadcast-reset" -> filter(BOOLEAN_SUGGESTIONS, args[4]);
                    case "reset-radius" -> filter(RADIUS_SUGGESTIONS, args[4]);
                    case "reset-broadcast", "reset-manual", "reset-actionbar" -> filter(INHERIT_SUGGESTION, args[4]);
                    default -> List.of();
                };
            }
            return List.of();
        }
        if (sub.equals("permission") && args.length == 4) {
            List<String> options = new ArrayList<>();
            options.add("none");
            Mine mine = mines.get(args[2]);
            if (mine != null) {
                String current = mine.permission();
                if (!current.isEmpty()) {
                    options.add(current);
                }
                String defaultNode = Mine.defaultPermission(mine.name());
                if (!options.contains(defaultNode)) {
                    options.add(defaultNode);
                }
            }
            return filter(options, args[3]);
        }
        if (sub.equals("set") && args.length >= 4) {
            int last = args.length - 1;
            // /sponge mine set <name> <block> <percent> <block> <percent> ...
            if ((last - 3) % 2 == 0) {
                return filter(BLOCK_SUGGESTIONS, args[last]);
            }
            return filter(PERCENT_SUGGESTIONS, args[last]);
        }
        if (sub.equals("timer") && args.length == 4) {
            return filter(TIME_SUGGESTIONS, args[3]);
        }
        return List.of();
    }

    // ------------------------------------------------------------------ subcommands

    private void handleWand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 2) {
            sendUsage(sender, "mine-wand");
            return;
        }
        ItemStack wand = mines.createWand(player);
        for (ItemStack leftover : player.getInventory().addItem(wand).values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
        config.send(player, "mines.wand-given", Placeholder.unparsed("player", player.getName()));
    }

    private void handleCreate(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 3) {
            sendUsage(sender, "mine-create");
            return;
        }
        String rawName = args[2];
        String name = rawName.toLowerCase(Locale.ROOT);
        if (!MineManager.isValidName(name)) {
            config.send(sender, "mines.invalid-name", Placeholder.unparsed("input", rawName));
            return;
        }
        if (mines.exists(name)) {
            config.send(sender, "mines.already-exists", Placeholder.unparsed("mine", name));
            return;
        }
        MineManager.Selection selection = mines.selection(player.getUniqueId());
        if (selection == null || !selection.isComplete()) {
            config.send(sender, "mines.no-selection");
            return;
        }
        if (!selection.isSameWorld()) {
            config.send(sender, "mines.different-worlds");
            return;
        }
        Location pos1 = selection.pos1();
        Location pos2 = selection.pos2();
        int minX = Math.min(pos1.getBlockX(), pos2.getBlockX());
        int minY = Math.min(pos1.getBlockY(), pos2.getBlockY());
        int minZ = Math.min(pos1.getBlockZ(), pos2.getBlockZ());
        int maxX = Math.max(pos1.getBlockX(), pos2.getBlockX());
        int maxY = Math.max(pos1.getBlockY(), pos2.getBlockY());
        int maxZ = Math.max(pos1.getBlockZ(), pos2.getBlockZ());
        long volume = selection.volume();
        long maxVolume = config.mineMaxVolume();
        if (volume > maxVolume) {
            config.send(sender, "mines.volume-too-large",
                    Placeholder.unparsed("volume", config.raw(volume)),
                    Placeholder.unparsed("raw_volume", Long.toString(volume)),
                    Placeholder.unparsed("max", config.raw(maxVolume)),
                    Placeholder.unparsed("raw_max", Long.toString(maxVolume)));
            return;
        }
        String worldName = pos1.getWorld().getName();
        if (!mines.createMine(name, worldName, minX, minY, minZ, maxX, maxY, maxZ)) {
            config.send(sender, "mines.already-exists", Placeholder.unparsed("mine", name));
            return;
        }
        config.send(sender, "mines.created",
                Placeholder.unparsed("mine", name),
                Placeholder.unparsed("world", worldName),
                Placeholder.unparsed("volume", config.raw(volume)),
                Placeholder.unparsed("raw_volume", Long.toString(volume)),
                Placeholder.unparsed("min_x", Integer.toString(minX)),
                Placeholder.unparsed("min_y", Integer.toString(minY)),
                Placeholder.unparsed("min_z", Integer.toString(minZ)),
                Placeholder.unparsed("max_x", Integer.toString(maxX)),
                Placeholder.unparsed("max_y", Integer.toString(maxY)),
                Placeholder.unparsed("max_z", Integer.toString(maxZ)));
    }

    private void handleSet(CommandSender sender, String[] args) {
        if (args.length < 5 || (args.length - 3) % 2 != 0) {
            sendUsage(sender, "mine-set");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        Map<Material, BigDecimal> merged = new LinkedHashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 3; i < args.length; i += 2) {
            Material material = resolveBlock(args[i]);
            if (material == null) {
                config.send(sender, "mines.invalid-block",
                        Placeholder.unparsed("block", args[i]),
                        Placeholder.unparsed("input", args[i]));
                return;
            }
            BigDecimal percent = parsePercent(args[i + 1]);
            if (percent == null) {
                config.send(sender, "mines.invalid-percentage",
                        Placeholder.unparsed("percentage", args[i + 1]),
                        Placeholder.unparsed("input", args[i + 1]));
                return;
            }
            merged.merge(material, percent, BigDecimal::add);
            total = total.add(percent);
        }
        if (total.compareTo(HUNDRED) != 0) {
            config.send(sender, "mines.percent-sum",
                    Placeholder.unparsed("sum", total.stripTrailingZeros().toPlainString()));
            return;
        }
        List<Mine.BlockWeight> blocks = new ArrayList<>(merged.size());
        for (Map.Entry<Material, BigDecimal> entry : merged.entrySet()) {
            blocks.add(new Mine.BlockWeight(entry.getKey(), entry.getValue().doubleValue()));
        }
        boolean started = mines.setComposition(mine, blocks);
        if (!started) {
            sendWorldMissing(sender, mine);
            return;
        }
        int volume = mine.volume();
        config.send(sender, "mines.blocks-set",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("blocks", mine.compositionText(config.mineNoBlocks())),
                Placeholder.unparsed("volume", config.raw(volume)),
                Placeholder.unparsed("raw_volume", Integer.toString(volume)));
    }

    private void handleTimer(CommandSender sender, String[] args) {
        if (args.length != 4) {
            sendUsage(sender, "mine-timer");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        long seconds;
        try {
            seconds = MineTime.parseSeconds(args[3]);
        } catch (NumberFormatException e) {
            config.send(sender, "mines.invalid-time", Placeholder.unparsed("input", args[3]));
            return;
        }
        mines.setTimer(mine, seconds);
        config.send(sender, "mines.timer-set",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("interval", config.formatMineInterval(seconds)),
                Placeholder.unparsed("time", config.formatMineCountdown(seconds)),
                Placeholder.unparsed("seconds", Long.toString(seconds)));
    }

    private void handleReset(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sendUsage(sender, "mine-reset");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        if (mine.composition().isEmpty()) {
            config.send(sender, "mines.no-composition", Placeholder.unparsed("mine", mine.name()));
            return;
        }
        MineManager.ResetOutcome outcome = mines.startResetDetailed(mine);
        if (!outcome.started()) {
            sendWorldMissing(sender, mine);
            return;
        }
        String manual = mines.effectiveResetMessage(mine, Mine.ResetMessage.MANUAL);
        if (!manual.isBlank()) {
            config.sendText(sender, manual, mines.resetMessageResolvers(mine, outcome.movedPlayers()));
        }
    }

    private void handlePermission(CommandSender sender, String[] args) {
        if (args.length != 3 && args.length != 4) {
            sendUsage(sender, "mine-permission");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        if (args.length == 3) {
            config.send(sender, "mines.permission-info", permissionResolvers(mine));
            return;
        }
        String permission = Mine.normalizePermission(args[3]);
        if (permission == null) {
            config.send(sender, "mines.invalid-permission", Placeholder.unparsed("input", args[3]));
            return;
        }
        mines.setPermission(mine, permission);
        config.send(sender, "mines.permission-updated", permissionResolvers(mine));
    }

    private TagResolver[] permissionResolvers(Mine mine) {
        return new TagResolver[]{
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("permission", mine.permissionText(config.minePermissionNone()))
        };
    }

    private void handleBroadcast(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sendUsage(sender, "mine-broadcast");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        if (args.length == 3) {
            sendBroadcastInfo(sender, mine);
            return;
        }
        String setting = args[3].toLowerCase(Locale.ROOT);
        if (setting.equals("reset")) {
            if (args.length != 4) {
                sendUsage(sender, "mine-broadcast");
                return;
            }
            mines.clearBroadcastOverrides(mine);
            config.send(sender, "mines.broadcast-cleared", Placeholder.unparsed("mine", mine.name()));
            return;
        }
        if (!BROADCAST_SETTINGS.contains(setting)) {
            sendUsage(sender, "mine-broadcast");
            return;
        }
        if (setting.equals("broadcast-reset")) {
            if (args.length != 5) {
                sendUsage(sender, "mine-broadcast");
                return;
            }
            String raw = args[4];
            if (raw.equalsIgnoreCase("inherit")) {
                mines.setBroadcastReset(mine, null);
                sendInherited(sender, mine, setting,
                        Placeholder.unparsed("value", Boolean.toString(mines.effectiveBroadcastReset(mine))));
            } else if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("false")) {
                mines.setBroadcastReset(mine, Boolean.parseBoolean(raw));
                sendUpdated(sender, mine, setting,
                        Placeholder.unparsed("value", Boolean.toString(mines.effectiveBroadcastReset(mine))));
            } else {
                config.send(sender, "mines.invalid-boolean", Placeholder.unparsed("input", raw));
            }
            return;
        }
        if (setting.equals("reset-radius")) {
            if (args.length != 5) {
                sendUsage(sender, "mine-broadcast");
                return;
            }
            String raw = args[4];
            if (raw.equalsIgnoreCase("inherit")) {
                mines.setResetRadius(mine, null);
                sendInherited(sender, mine, setting,
                        Placeholder.unparsed("value", formatRadius(mines.effectiveResetRadius(mine))));
                return;
            }
            double parsed;
            try {
                parsed = Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                parsed = Double.NaN;
            }
            if (!Double.isFinite(parsed) || parsed < 0.0) {
                config.send(sender, "mines.invalid-radius", Placeholder.unparsed("input", raw));
                return;
            }
            mines.setResetRadius(mine, parsed);
            sendUpdated(sender, mine, setting,
                    Placeholder.unparsed("value", formatRadius(mines.effectiveResetRadius(mine))));
            return;
        }
        if (args.length < 5) {
            sendUsage(sender, "mine-broadcast");
            return;
        }
        Mine.ResetMessage message = resetMessage(setting);
        if (message == null) {
            sendUsage(sender, "mine-broadcast");
            return;
        }
        String value = String.join(" ", Arrays.copyOfRange(args, 4, args.length)).trim();
        if (value.equalsIgnoreCase("inherit")) {
            mines.setResetMessage(mine, message, null);
            sendInherited(sender, mine, setting,
                    messageValue(mines.effectiveResetMessage(mine, message)));
            return;
        }
        if (value.isEmpty()) {
            sendUsage(sender, "mine-broadcast");
            return;
        }
        mines.setResetMessage(mine, message, value);
        sendUpdated(sender, mine, setting, messageValue(value));
    }

    private void sendBroadcastInfo(CommandSender sender, Mine mine) {
        String overrideLabel = config.string("mines.broadcast-source-override", "mine override");
        String defaultLabel = config.string("mines.broadcast-source-default", "config default");
        config.sendRaw(sender, "mines.broadcast-info-header", Placeholder.unparsed("mine", mine.name()));
        sendBroadcastInfoLine(sender, "broadcast-reset",
                Placeholder.unparsed("value", Boolean.toString(mines.effectiveBroadcastReset(mine))),
                mine.broadcastResetOverride() != null ? overrideLabel : defaultLabel);
        sendBroadcastInfoLine(sender, "reset-radius",
                Placeholder.unparsed("value", formatRadius(mines.effectiveResetRadius(mine))),
                mine.resetRadiusOverride() != null ? overrideLabel : defaultLabel);
        for (Mine.ResetMessage message : Mine.ResetMessage.values()) {
            sendBroadcastInfoLine(sender, message.key(),
                    messageValue(mines.effectiveResetMessage(mine, message)),
                    mine.resetMessageOverride(message) != null ? overrideLabel : defaultLabel);
        }
    }

    private void sendBroadcastInfoLine(CommandSender sender, String setting, TagResolver value, String source) {
        config.sendRaw(sender, "mines.broadcast-info-line",
                Placeholder.unparsed("setting", setting),
                value,
                Placeholder.unparsed("source", source));
    }

    private void sendUpdated(CommandSender sender, Mine mine, String setting, TagResolver value) {
        config.send(sender, "mines.broadcast-updated",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("setting", setting),
                value);
    }

    private void sendInherited(CommandSender sender, Mine mine, String setting, TagResolver value) {
        config.send(sender, "mines.broadcast-inherited",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("setting", setting),
                value);
    }

    private static Mine.ResetMessage resetMessage(String setting) {
        for (Mine.ResetMessage message : Mine.ResetMessage.values()) {
            if (message.key().equals(setting)) {
                return message;
            }
        }
        return null;
    }

    private static TagResolver messageValue(String text) {
        return Placeholder.component("value", Text.parse(text, MineManager.templateResolvers()));
    }

    private static String formatRadius(double radius) {
        return BigDecimal.valueOf(radius).stripTrailingZeros().toPlainString();
    }

    private void handleDelete(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sendUsage(sender, "mine-delete");
            return;
        }
        Mine mine = requireMine(sender, args[2]);
        if (mine == null) {
            return;
        }
        mines.deleteMine(mine);
        config.send(sender, "mines.deleted", Placeholder.unparsed("mine", mine.name()));
    }

    private void handleList(CommandSender sender, String[] args) {
        if (args.length != 2) {
            sendUsage(sender, "mine-list");
            return;
        }
        List<Mine> all = mines.all();
        config.sendRaw(sender, "mines.list-header", Placeholder.unparsed("count", Integer.toString(all.size())));
        if (all.isEmpty()) {
            config.sendRaw(sender, "mines.list-empty");
            return;
        }
        for (Mine mine : all) {
            int volume = mine.volume();
            long interval = mine.timerSeconds();
            long remaining = mines.remainingSeconds(mine);
            boolean hasTimer = interval > 0L;
            config.sendRaw(sender, "mines.list-entry",
                    Placeholder.unparsed("mine", mine.name()),
                    Placeholder.unparsed("world", mine.worldName()),
                    Placeholder.unparsed("blocks", mine.compositionText(config.mineNoBlocks())),
                    Placeholder.unparsed("volume", config.raw(volume)),
                    Placeholder.unparsed("raw_volume", Integer.toString(volume)),
                    Placeholder.unparsed("interval", hasTimer ? config.formatMineInterval(interval) : config.mineNoTimer()),
                    Placeholder.unparsed("time", hasTimer ? config.formatMineCountdown(remaining) : config.mineNoTimer()),
                    Placeholder.unparsed("seconds", Long.toString(remaining)),
                    Placeholder.unparsed("timer_seconds", Long.toString(interval)),
                    Placeholder.unparsed("percent", Integer.toString(mine.percentFilled())),
                    Placeholder.unparsed("permission", mine.permissionText(config.minePermissionNone())));
        }
    }

    // ------------------------------------------------------------------ helpers

    private void sendWorldMissing(CommandSender sender, Mine mine) {
        config.send(sender, "mines.world-missing",
                Placeholder.unparsed("mine", mine.name()),
                Placeholder.unparsed("world", mine.worldName()));
    }

    private Mine requireMine(CommandSender sender, String rawName) {
        Mine mine = mines.get(rawName);
        if (mine == null) {
            config.send(sender, "mines.not-found",
                    Placeholder.unparsed("mine", rawName.toLowerCase(Locale.ROOT)));
        }
        return mine;
    }

    private void sendUsage(CommandSender sender, String key) {
        config.send(sender, "usage", Placeholder.unparsed("usage", config.string("usage-text." + key)));
    }

    /** Resolves a block alias or exact {@link Material} name to a placeable block. */
    static Material resolveBlock(String input) {
        if (input == null) {
            return null;
        }
        String key = input.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return null;
        }
        String alias = BLOCK_ALIASES.get(key);
        if (alias != null) {
            Material aliased = Material.matchMaterial(alias);
            if (MineManager.isPlaceableBlock(aliased)) {
                return aliased;
            }
        }
        Material material = Material.matchMaterial(key);
        return MineManager.isPlaceableBlock(material) ? material : null;
    }

    private static BigDecimal parsePercent(String input) {
        if (input == null) {
            return null;
        }
        String text = input.trim();
        if (!PERCENT_PATTERN.matcher(text).matches()) {
            return null;
        }
        BigDecimal value = new BigDecimal(text);
        return value.signum() > 0 ? value : null;
    }

    private static List<String> buildBlockSuggestions() {
        TreeSet<String> names = new TreeSet<>();
        for (Material material : Material.values()) {
            if (MineManager.isPlaceableBlock(material)) {
                names.add(material.name().toLowerCase(Locale.ROOT));
            }
        }
        names.addAll(BLOCK_ALIASES.keySet());
        return List.copyOf(names);
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                matches.add(option);
            }
        }
        return matches;
    }
}

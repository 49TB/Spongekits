package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Handles {@code /duel <player>}, the internal clickable subcommands
 * ({@code accept}, {@code cancel}, {@code preview}) and the admin arena setup
 * commands {@code /duel admin ...} (also reachable as {@code /sponge duel ...}).
 */
public final class DuelCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION_DUEL = "sponge.duel";
    public static final String PERMISSION_ADMIN = "sponge.admin";
    private static final List<String> ADMIN_SUBCOMMANDS = List.of(
            "setpos1", "setpos2", "setspawn1", "setspawn2", "info", "reload", "test");
    private static final List<String> TEST_MODES = List.of("win", "lose");
    private static final int TARGET_BLOCK_REACH = 6;

    private final PluginConfig config;
    private final DuelManager duelManager;
    private final ArenaManager arenaManager;
    private final DuelGuiManager guiManager;

    public DuelCommand(PluginConfig config, DuelManager duelManager, ArenaManager arenaManager, DuelGuiManager guiManager) {
        this.config = config;
        this.duelManager = duelManager;
        this.arenaManager = arenaManager;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!hasDuelAccess(sender)) {
                config.send(sender, "no-permission");
                return true;
            }
            config.sendLines(sender, "duels.help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "admin" -> handleAdmin(sender, Arrays.copyOfRange(args, 1, args.length));
            case "accept" -> handleAccept(sender, args);
            case "cancel" -> handleCancel(sender, args);
            case "preview" -> handlePreview(sender, args);
            case "stats" -> handleStats(sender, args);
            default -> handleOpen(sender, args);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length <= 1) {
            List<String> options = new ArrayList<>();
            if (hasDuelAccess(sender)) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    options.add(online.getName());
                }
                options.add("accept");
                options.add("cancel");
                options.add("preview");
                options.add("stats");
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                options.add("admin");
            }
            return filter(options, args.length == 0 ? "" : args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("admin")) {
            return tabCompleteAdmin(sender, Arrays.copyOfRange(args, 1, args.length));
        }
        if (!hasDuelAccess(sender) || !(sender instanceof Player player)) {
            return List.of();
        }
        if (sub.equals("accept") && args.length == 2) {
            return filter(duelManager.pendingChallengerNames(player), args[1]);
        }
        if (sub.equals("preview") && args.length == 2) {
            return filter(duelManager.previewTargetNames(player), args[1]);
        }
        if (sub.equals("stats") && args.length == 2) {
            List<String> names = new ArrayList<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                names.add(online.getName());
            }
            if (duelManager.statsService() != null) {
                for (String known : duelManager.statsService().knownNames()) {
                    if (!names.contains(known)) {
                        names.add(known);
                    }
                }
            }
            return filter(names, args[1]);
        }
        return List.of();
    }

    // ------------------------------------------------------------------ player commands

    private void handleOpen(CommandSender sender, String[] args) {
        if (!hasDuelAccess(sender)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 1) {
            config.sendLines(sender, "duels.help");
            return;
        }
        Player target = findOnlinePlayer(args[0]);
        if (target == null) {
            config.send(sender, "duels.messages.player-not-found", Placeholder.unparsed("player", args[0]));
            return;
        }
        if (target.equals(player)) {
            config.send(sender, "duels.messages.cannot-duel-self");
            return;
        }
        guiManager.openConfigGui(player, target, duelManager.defaultSettings());
    }

    private void handleAccept(CommandSender sender, String[] args) {
        if (!hasDuelAccess(sender)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length < 2 || args.length > 3) {
            config.sendLines(sender, "duels.help");
            return;
        }
        duelManager.acceptRequest(player, args[1], args.length == 3 ? args[2] : null);
    }

    private void handleCancel(CommandSender sender, String[] args) {
        if (!hasDuelAccess(sender)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        duelManager.cancelPreparation(player, args.length >= 2 ? args[1] : null);
    }

    private void handlePreview(CommandSender sender, String[] args) {
        if (!hasDuelAccess(sender)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length < 2 || args.length > 3) {
            config.sendLines(sender, "duels.help");
            return;
        }
        Player target = findOnlinePlayer(args[1]);
        if (target == null) {
            config.send(sender, "duels.messages.preview-offline", Placeholder.unparsed("player", args[1]));
            return;
        }
        String token = args.length == 3 ? args[2] : null;
        if (!duelManager.canPreview(player.getUniqueId(), target.getUniqueId(), token)) {
            config.send(sender, "duels.messages.preview-unavailable");
            return;
        }
        guiManager.openPreview(player, target);
    }

    // ------------------------------------------------------------------ duel stats

    /** Shows the ELO, rank, duel record and tier progress of the sender or a named player. */
    private void handleStats(CommandSender sender, String[] args) {
        if (!hasDuelAccess(sender)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length > 2) {
            config.sendLines(sender, "duels.help");
            return;
        }
        DuelStatsService stats = duelManager.statsService();
        UUID targetId;
        String displayName;
        if (args.length == 2) {
            String input = args[1];
            targetId = stats == null ? null : stats.findUuid(input);
            if (targetId == null) {
                Player online = findOnlinePlayer(input);
                if (online != null) {
                    targetId = online.getUniqueId();
                }
            }
            if (targetId == null) {
                config.send(sender, "duels.stats.player-not-found", Placeholder.unparsed("player", input));
                return;
            }
            Player online = Bukkit.getPlayer(targetId);
            displayName = online != null ? online.getName() : (stats == null ? input : stats.nameOf(targetId));
            if (displayName == null || displayName.isEmpty()) {
                displayName = input;
            }
        } else {
            if (!(sender instanceof Player player)) {
                config.send(sender, "player-only");
                return;
            }
            targetId = player.getUniqueId();
            displayName = player.getName();
        }
        if (stats == null || targetId == null) {
            config.send(sender, "duels.stats.player-not-found", Placeholder.unparsed("player", displayName));
            return;
        }
        DuelStatsService.DuelSnapshot snapshot = stats.snapshot(targetId, displayName);
        if (snapshot.name() != null && !snapshot.name().isEmpty()) {
            displayName = snapshot.name();
        }
        config.sendRaw(sender, "duels.stats.header", Placeholder.unparsed("player", displayName));
        Component currentRank = Text.parse(snapshot.tier().display());
        Component nextRank = snapshot.nextTier() != null
                ? Text.parse(snapshot.nextTier().display())
                : config.component("duels.results-screen.hud.texts.max-rank");
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("player", displayName));
        resolvers.add(Placeholder.unparsed("rank_icon", snapshot.tier().icon() == null ? "" : snapshot.tier().icon()));
        resolvers.add(Placeholder.component("rank", currentRank));
        resolvers.add(Placeholder.unparsed("rank_id", snapshot.tier().id()));
        resolvers.add(Placeholder.unparsed("elo", stats.formattedElo(snapshot.elo())));
        resolvers.add(Placeholder.unparsed("elo_raw", Integer.toString(snapshot.elo())));
        resolvers.add(Placeholder.unparsed("wins", Integer.toString(snapshot.wins())));
        resolvers.add(Placeholder.unparsed("losses", Integer.toString(snapshot.losses())));
        resolvers.add(Placeholder.unparsed("streak", Integer.toString(snapshot.streak())));
        resolvers.add(Placeholder.unparsed("best_streak", Integer.toString(snapshot.bestStreak())));
        resolvers.add(Placeholder.component("current_rank", currentRank));
        resolvers.add(Placeholder.component("left_rank", currentRank));
        resolvers.add(Placeholder.component("next_rank", nextRank));
        resolvers.add(Placeholder.component("right_rank", nextRank));
        resolvers.add(Placeholder.component("bar", DuelProgressBar.build(config, snapshot.progress(), false)));
        resolvers.add(Placeholder.unparsed("percent", Integer.toString(snapshot.percent())));
        TagResolver[] all = resolvers.toArray(TagResolver[]::new);
        config.sendRaw(sender, "duels.stats.rank", all);
        config.sendRaw(sender, "duels.stats.record", all);
        config.sendRaw(sender, "duels.stats.progress", all);
    }

    // ------------------------------------------------------------------ admin arena commands

    /** Handles {@code /duel admin ...} and {@code /sponge duel ...} arguments (without the admin or duel label). */
    public void handleAdmin(CommandSender sender, String[] adminArgs) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (adminArgs.length == 0) {
            config.sendLines(sender, "duels.admin.help");
            return;
        }
        String sub = adminArgs[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "setpos1", "setpos2", "setspawn1", "setspawn2" -> handleSet(sender, sub, adminArgs);
            case "info" -> handleInfo(sender, adminArgs);
            case "reload" -> {
                if (arenaManager.reload()) {
                    config.send(sender, "duels.admin.reload-success");
                } else {
                    config.send(sender, "duels.admin.reload-failed");
                }
            }
            case "test" -> handleTestHud(sender, adminArgs);
            default -> config.sendLines(sender, "duels.admin.help");
        }
    }

    /**
     * Previews the camera-locked results HUD (with {@code +24} or {@code -22} simulated ELO)
     * for the executing admin without touching saved stats.
     */
    private void handleTestHud(CommandSender sender, String[] adminArgs) {
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (adminArgs.length != 2) {
            config.send(sender, "duels.admin.test-usage");
            return;
        }
        String mode = adminArgs[1].toLowerCase(Locale.ROOT);
        if (!mode.equals("win") && !mode.equals("lose")) {
            config.send(sender, "duels.admin.test-usage");
            return;
        }
        boolean win = mode.equals("win");
        if (!duelManager.showTestHud(player, win)) {
            config.send(sender, "duels.admin.test-unavailable");
            return;
        }
        config.send(sender, win ? "duels.admin.test-win" : "duels.admin.test-lose");
    }

    /** Reloads arenas.yml. Used by {@code /sponge reload}. */
    public boolean reloadArenas() {
        return duelManager.reloadArenas();
    }

    /** Tab completion for admin arena arguments (without the admin or duel label). */
    public List<String> tabCompleteAdmin(CommandSender sender, String[] adminArgs) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            return List.of();
        }
        if (adminArgs.length <= 1) {
            return filter(ADMIN_SUBCOMMANDS, adminArgs.length == 0 ? "" : adminArgs[0]);
        }
        String sub = adminArgs[0].toLowerCase(Locale.ROOT);
        if (adminArgs.length == 2 && (sub.equals("setpos1") || sub.equals("setpos2")
                || sub.equals("setspawn1") || sub.equals("setspawn2") || sub.equals("info"))) {
            List<String> names = new ArrayList<>();
            names.add(DuelArena.DEFAULT_NAME);
            names.addAll(arenaManager.names());
            return filter(names, adminArgs[1]);
        }
        if (adminArgs.length == 2 && sub.equals("test")) {
            return filter(TEST_MODES, adminArgs[1]);
        }
        return List.of();
    }

    /** Tab completion for {@code /sponge admin ...} (args include the leading "admin"). */
    public List<String> tabCompleteSpongeAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN) || args.length == 0) {
            return List.of();
        }
        if (args.length == 2) {
            return filter(List.of("test"), args[1]);
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("test")) {
            return filter(TEST_MODES, args[2]);
        }
        return List.of();
    }

    private void handleSet(CommandSender sender, String sub, String[] adminArgs) {
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        String rawArena = adminArgs.length >= 2 ? adminArgs[1] : DuelArena.DEFAULT_NAME;
        String arenaName = DuelArena.normalizeName(rawArena);
        if (!DuelArena.isValidName(arenaName)) {
            config.send(sender, "duels.admin.invalid-name", Placeholder.unparsed("input", rawArena));
            return;
        }
        switch (sub) {
            case "setpos1", "setpos2" -> {
                Block targetBlock = player.getTargetBlockExact(TARGET_BLOCK_REACH);
                Location location = targetBlock != null ? targetBlock.getLocation() : player.getLocation();
                if (sub.equals("setpos1")) {
                    arenaManager.setPos1(arenaName, location);
                } else {
                    arenaManager.setPos2(arenaName, location);
                }
                config.send(sender, "duels.admin." + (sub.equals("setpos1") ? "pos1-set" : "pos2-set"),
                        Placeholder.unparsed("arena", arenaName),
                        Placeholder.unparsed("world", location.getWorld().getName()),
                        Placeholder.unparsed("x", Integer.toString(location.getBlockX())),
                        Placeholder.unparsed("y", Integer.toString(location.getBlockY())),
                        Placeholder.unparsed("z", Integer.toString(location.getBlockZ())));
            }
            case "setspawn1", "setspawn2" -> {
                Location location = player.getLocation();
                if (sub.equals("setspawn1")) {
                    arenaManager.setSpawn1(arenaName, location);
                } else {
                    arenaManager.setSpawn2(arenaName, location);
                }
                config.send(sender, "duels.admin." + (sub.equals("setspawn1") ? "spawn1-set" : "spawn2-set"),
                        Placeholder.unparsed("arena", arenaName),
                        Placeholder.unparsed("world", location.getWorld().getName()),
                        Placeholder.unparsed("x", formatDecimal(location.getX())),
                        Placeholder.unparsed("y", formatDecimal(location.getY())),
                        Placeholder.unparsed("z", formatDecimal(location.getZ())),
                        Placeholder.unparsed("yaw", formatDecimal(location.getYaw())),
                        Placeholder.unparsed("pitch", formatDecimal(location.getPitch())));
            }
            default -> {
                // Not a set command.
            }
        }
    }

    private void handleInfo(CommandSender sender, String[] adminArgs) {
        String rawArena = adminArgs.length >= 2 ? adminArgs[1] : DuelArena.DEFAULT_NAME;
        String arenaName = DuelArena.normalizeName(rawArena);
        if (!DuelArena.isValidName(arenaName)) {
            config.send(sender, "duels.admin.invalid-name", Placeholder.unparsed("input", rawArena));
            return;
        }
        DuelArena arena = arenaManager.get(arenaName);
        if (arena == null) {
            config.send(sender, "duels.admin.not-found", Placeholder.unparsed("arena", arenaName));
            return;
        }
        String notSet = config.string("duels.admin.not-set", "not set");
        List<String> problems = arena.validationProblems();
        Component status;
        if (problems.isEmpty()) {
            status = config.component("duels.admin.status-valid");
        } else {
            List<String> reasons = new ArrayList<>();
            for (String problem : problems) {
                reasons.add(config.string("duels.admin.reasons." + problem, problem));
            }
            status = config.component("duels.admin.status-invalid", Placeholder.unparsed("reasons",
                    String.join(config.string("duels.admin.reason-separator", ", "), reasons)));
        }
        TagResolver[] resolvers = {
                Placeholder.unparsed("arena", arenaName),
                Placeholder.unparsed("pos1", formatCorner(arena.pos1(), notSet)),
                Placeholder.unparsed("pos2", formatCorner(arena.pos2(), notSet)),
                Placeholder.unparsed("volume", Long.toString(arena.volume())),
                Placeholder.unparsed("spawn1", formatSpawn(arena.spawn1(), notSet)),
                Placeholder.unparsed("spawn2", formatSpawn(arena.spawn2(), notSet)),
                Placeholder.component("status", status)
        };
        config.sendRaw(sender, "duels.admin.info-header", resolvers);
        config.sendRaw(sender, "duels.admin.info-region", resolvers);
        config.sendRaw(sender, "duels.admin.info-spawn1", resolvers);
        config.sendRaw(sender, "duels.admin.info-spawn2", resolvers);
        config.sendRaw(sender, "duels.admin.info-status", resolvers);
    }

    private String formatCorner(DuelArena.Corner corner, String notSet) {
        if (corner == null) {
            return notSet;
        }
        return config.string("duels.admin.format-corner", "{world} {x}, {y}, {z}")
                .replace("{world}", corner.world())
                .replace("{x}", Integer.toString(corner.x()))
                .replace("{y}", Integer.toString(corner.y()))
                .replace("{z}", Integer.toString(corner.z()));
    }

    private String formatSpawn(DuelArena.Spawn spawn, String notSet) {
        if (spawn == null) {
            return notSet;
        }
        return config.string("duels.admin.format-spawn", "{world} {x}, {y}, {z} (yaw {yaw}, pitch {pitch})")
                .replace("{world}", spawn.world())
                .replace("{x}", formatDecimal(spawn.x()))
                .replace("{y}", formatDecimal(spawn.y()))
                .replace("{z}", formatDecimal(spawn.z()))
                .replace("{yaw}", formatDecimal(spawn.yaw()))
                .replace("{pitch}", formatDecimal(spawn.pitch()));
    }

    private static String formatDecimal(double value) {
        String text = String.format(Locale.US, "%.2f", value);
        if (text.indexOf('.') >= 0) {
            text = text.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return text.equals("-0") ? "0" : text;
    }

    // ------------------------------------------------------------------ helpers

    private boolean hasDuelAccess(CommandSender sender) {
        return sender.hasPermission(PERMISSION_DUEL) || sender.hasPermission(PERMISSION_ADMIN);
    }

    private static Player findOnlinePlayer(String name) {
        Player exact = Bukkit.getPlayerExact(name);
        if (exact != null) {
            return exact;
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.getName().equalsIgnoreCase(name)) {
                return online;
            }
        }
        return null;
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

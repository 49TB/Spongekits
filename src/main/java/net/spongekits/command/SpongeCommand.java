package net.spongekits.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.bank.BankGuiManager;
import net.spongekits.config.PluginConfig;
import net.spongekits.duel.DuelCommand;
import net.spongekits.economy.EconomyManager;
import net.spongekits.hologram.HologramManager;
import net.spongekits.hologram.LeaderboardHologram;
import net.spongekits.leaderboard.LeaderboardGuiManager;
import net.spongekits.mine.MineCommand;
import net.spongekits.mine.MineManager;
import net.spongekits.ranks.RanksGuiManager;
import net.spongekits.shop.ShopConfig;
import net.spongekits.shop.ShopGuiManager;
import net.spongekits.stats.StatType;
import net.spongekits.util.NumberUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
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
import java.util.regex.Pattern;

/**
 * Handles {@code /sponge <bank|bal|pay|baltop|leaderboard|ranks|shop|mine|give|set|reload>} and its
 * tab completion, including the {@code /sponge leaderboard hologram ...} and {@code /sponge mine ...}
 * management commands.
 */
public final class SpongeCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION_USE = "sponge.use";
    public static final String PERMISSION_ADMIN = "sponge.admin";
    public static final String PERMISSION_BANK = "sponge.bank";
    public static final String PERMISSION_BAL = "sponge.bal";
    public static final String PERMISSION_PAY = "sponge.pay";
    public static final String PERMISSION_BALTOP = "sponge.baltop";
    public static final String PERMISSION_SHOP = "sponge.shop";
    public static final String PERMISSION_RANKS = "sponge.ranks";

    private static final List<String> AMOUNT_SUGGESTIONS = List.of("100", "1k", "10k", "100k", "1m");
    private static final List<String> STAT_OPTIONS = List.of("kills", "deaths", "baltop", "playtime");
    /** Actions offered in help and tab completion. {@code teleport} is a hidden button target. */
    private static final List<String> HOLOGRAM_ACTIONS = List.of(
            "summon", "list", "move", "tphere", "scale", "remove");
    private static final List<String> SCALE_SUGGESTIONS = List.of("0.5", "0.75", "1.0", "1.5", "2.0");
    private static final List<String> COORDINATE_SUGGESTIONS = List.of("~", "~0.5", "~-0.5");
    private static final Pattern NUMBER_PATTERN = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)");
    private static final double MAX_COORDINATE = 30_000_000.0;

    private final EconomyManager economy;
    private final BankGuiManager bankGuis;
    private final LeaderboardGuiManager leaderboardGuis;
    private final ShopGuiManager shopGuis;
    private final RanksGuiManager ranksGuis;
    private final HologramManager hologramManager;
    private final MineManager mines;
    private final MineCommand mineCommand;
    /** Re-checks and registers the optional PlaceholderAPI expansion after a reload. */
    private final Runnable placeholderRefresh;
    private final PluginConfig config;
    private final ShopConfig shopConfig;
    private final DuelCommand duelCommand;

    public SpongeCommand(EconomyManager economy, BankGuiManager bankGuis, LeaderboardGuiManager leaderboardGuis,
                         ShopGuiManager shopGuis, RanksGuiManager ranksGuis, HologramManager hologramManager,
                         MineManager mines, Runnable placeholderRefresh, PluginConfig config, ShopConfig shopConfig,
                         DuelCommand duelCommand) {
        this.economy = economy;
        this.bankGuis = bankGuis;
        this.leaderboardGuis = leaderboardGuis;
        this.shopGuis = shopGuis;
        this.ranksGuis = ranksGuis;
        this.hologramManager = hologramManager;
        this.mines = mines;
        this.mineCommand = new MineCommand(mines, config);
        this.placeholderRefresh = placeholderRefresh;
        this.config = config;
        this.shopConfig = shopConfig;
        this.duelCommand = duelCommand;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "bank" -> handleBank(sender, args);
            case "bal" -> handleBalance(sender, args);
            case "pay" -> handlePay(sender, args);
            case "baltop" -> handleBaltop(sender, args);
            case "leaderboard" -> handleLeaderboard(sender, args);
            case "ranks" -> handleRanks(sender, args);
            case "shop" -> handleShop(sender, args);
            case "mine" -> mineCommand.handle(sender, args);
            case "duel" -> handleDuel(sender, args);
            case "admin" -> handleSpongeAdmin(sender, args);
            case "give" -> handleGive(sender, args);
            case "set" -> handleSet(sender, args);
            case "reload" -> handleReload(sender, args);
            default -> config.send(sender, "unknown-subcommand");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            if (sender.hasPermission(PERMISSION_BAL)) {
                options.add("bal");
            }
            if (sender.hasPermission(PERMISSION_BANK)) {
                options.add("bank");
            }
            if (sender.hasPermission(PERMISSION_BALTOP)) {
                options.add("baltop");
                options.add("leaderboard");
            }
            if (sender.hasPermission(PERMISSION_RANKS)) {
                options.add("ranks");
            }
            if (sender.hasPermission(PERMISSION_SHOP)) {
                options.add("shop");
            }
            if (sender.hasPermission(PERMISSION_PAY)) {
                options.add("pay");
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                options.add("admin");
                options.add("duel");
                options.add("give");
                options.add("mine");
                options.add("reload");
                options.add("set");
            }
            return filter(options, args[0]);
        }

        String subcommand = args[0].toLowerCase(Locale.ROOT);
        if (subcommand.equals("leaderboard")) {
            return completeLeaderboard(sender, args);
        }
        if (subcommand.equals("mine")) {
            return mineCommand.tabComplete(sender, args);
        }
        if (subcommand.equals("duel")) {
            return sender.hasPermission(PERMISSION_ADMIN)
                    ? duelCommand.tabCompleteAdmin(sender, Arrays.copyOfRange(args, 1, args.length))
                    : List.of();
        }
        if (subcommand.equals("admin")) {
            return sender.hasPermission(PERMISSION_ADMIN)
                    ? duelCommand.tabCompleteSpongeAdmin(sender, args)
                    : List.of();
        }
        if (args.length == 2) {
            boolean allowed = (subcommand.equals("bal") && sender.hasPermission(PERMISSION_BAL))
                    || (subcommand.equals("pay") && sender.hasPermission(PERMISSION_PAY))
                    || ((subcommand.equals("give") || subcommand.equals("set"))
                    && sender.hasPermission(PERMISSION_ADMIN));
            return allowed ? filter(economy.getKnownNames(), args[1]) : List.of();
        }

        if (args.length == 3) {
            boolean allowed = (subcommand.equals("pay") && sender.hasPermission(PERMISSION_PAY))
                    || ((subcommand.equals("give") || subcommand.equals("set"))
                    && sender.hasPermission(PERMISSION_ADMIN));
            if (allowed) {
                return filter(AMOUNT_SUGGESTIONS, args[2]);
            }
        }
        return List.of();
    }

    private List<String> completeLeaderboard(CommandSender sender, String[] args) {
        if (args.length == 2) {
            List<String> options = new ArrayList<>();
            if (sender.hasPermission(PERMISSION_BALTOP)) {
                options.addAll(STAT_OPTIONS);
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                options.add("hologram");
            }
            return filter(options, args[1]);
        }
        if (!args[1].equalsIgnoreCase("hologram") || !sender.hasPermission(PERMISSION_ADMIN)) {
            return List.of();
        }
        if (args.length == 3) {
            return filter(HOLOGRAM_ACTIONS, args[2]);
        }
        String action = args[2].toLowerCase(Locale.ROOT);
        if (args.length == 4) {
            return switch (action) {
                case "summon" -> filter(STAT_OPTIONS, args[3]);
                case "move", "tphere", "teleport", "scale", "remove" -> filter(hologramIds(), args[3]);
                default -> List.of();
            };
        }
        if (args.length == 5) {
            if (action.equals("scale")) {
                return filter(SCALE_SUGGESTIONS, args[4]);
            }
            if (action.equals("move")) {
                return filter(COORDINATE_SUGGESTIONS, args[4]);
            }
            return List.of();
        }
        if (action.equals("move") && (args.length == 6 || args.length == 7)) {
            return filter(COORDINATE_SUGGESTIONS, args[args.length - 1]);
        }
        return List.of();
    }

    private List<String> hologramIds() {
        List<String> ids = new ArrayList<>();
        for (LeaderboardHologram hologram : hologramManager.all()) {
            ids.add(hologram.id());
        }
        return ids;
    }

    // ------------------------------------------------------------------ subcommands

    private void handleBank(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_BANK)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "bank");
            return;
        }
        bankGuis.open(player);
    }

    private void handleBalance(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_BAL)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length == 1) {
            if (!(sender instanceof Player player)) {
                config.send(sender, "player-only");
                return;
            }
            long balance = economy.getBalance(player.getUniqueId());
            config.send(player, "bal-self", balanceResolvers(balance));
            return;
        }
        if (args.length != 2) {
            sendUsage(sender, "bal");
            return;
        }

        String targetName = args[1];
        UUID targetId = economy.findUuid(targetName);
        if (targetId == null) {
            sendUnknownPlayer(sender, targetName);
            return;
        }
        long balance = economy.getBalance(targetId);
        String displayName = economy.getName(targetId);
        if (displayName == null || displayName.isEmpty()) {
            displayName = targetName;
        }
        config.send(sender, "bal-other", withPlayer(displayName, balanceResolvers(balance)));
    }

    private void handlePay(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_PAY)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 3) {
            sendUsage(player, "pay");
            return;
        }
        Target target = resolveTarget(player, args[1]);
        if (target == null) {
            return;
        }
        if (target.uuid().equals(player.getUniqueId())) {
            config.send(player, "cannot-pay-self");
            return;
        }
        Long amount = parseAmount(player, args[2], 1L);
        if (amount == null) {
            return;
        }

        long balance = economy.getBalance(player.getUniqueId());
        if (balance < amount) {
            config.send(player, "not-enough-coins", balanceResolvers(balance));
            return;
        }
        if (economy.getBalance(target.uuid()) > EconomyManager.MAX_BALANCE - amount) {
            sendLimitReached(player, target.name());
            return;
        }
        // transfer() checks both accounts again and moves the coins in one atomic step.
        if (!economy.transfer(player.getUniqueId(), target.uuid(), amount)) {
            config.send(player, "pay-failed");
            return;
        }

        long remaining = economy.getBalance(player.getUniqueId());
        config.send(player, "pay-sent", transactionResolvers(target.name(), amount, remaining));
        if (target.online() != null && !target.online().equals(player)) {
            long targetBalance = economy.getBalance(target.uuid());
            config.send(target.online(), "pay-received",
                    transactionResolvers(player.getName(), amount, targetBalance));
        }
    }

    private void handleBaltop(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_BALTOP)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "baltop");
            return;
        }
        // /sponge baltop is an alias for /sponge leaderboard baltop.
        leaderboardGuis.open(player, StatType.BALTOP);
    }

    private void handleLeaderboard(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("hologram")) {
            handleHologram(sender, args);
            return;
        }
        if (!sender.hasPermission(PERMISSION_BALTOP)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length != 2) {
            sendUsage(sender, "leaderboard");
            return;
        }
        StatType stat = StatType.fromKey(args[1]).orElse(null);
        if (stat == null) {
            sendInvalidStat(sender, args[1]);
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        leaderboardGuis.open(player, stat);
    }

    private void handleRanks(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_RANKS)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "ranks");
            return;
        }
        ranksGuis.open(player);
    }

    private void handleShop(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_SHOP)) {
            config.send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "shop");
            return;
        }
        shopGuis.open(player);
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length != 3) {
            sendUsage(sender, "give");
            return;
        }
        Target target = resolveTarget(sender, args[1]);
        if (target == null) {
            return;
        }
        Long amount = parseAmount(sender, args[2], 1L);
        if (amount == null) {
            return;
        }

        long current = economy.getBalance(target.uuid());
        if (current > EconomyManager.MAX_BALANCE - amount) {
            sendLimitReached(sender, target.name());
            return;
        }
        if (!economy.deposit(target.uuid(), target.name(), amount)) {
            sendLimitReached(sender, target.name());
            return;
        }

        long newBalance = economy.getBalance(target.uuid());
        config.send(sender, "admin-give", transactionResolvers(target.name(), amount, newBalance));
        if (target.online() != null && !target.online().equals(sender)) {
            config.send(target.online(), "admin-give-received",
                    transactionResolvers(sender.getName(), amount, newBalance));
        }
    }

    private void handleSet(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length != 3) {
            sendUsage(sender, "set");
            return;
        }
        Target target = resolveTarget(sender, args[1]);
        if (target == null) {
            return;
        }
        Long amount = parseAmount(sender, args[2], 0L);
        if (amount == null) {
            return;
        }
        if (!economy.setBalance(target.uuid(), target.name(), amount)) {
            sendLimitReached(sender, target.name());
            return;
        }

        long newBalance = economy.getBalance(target.uuid());
        config.send(sender, "admin-set", transactionResolvers(target.name(), amount, newBalance));
        if (target.online() != null && !target.online().equals(sender)) {
            config.send(target.online(), "admin-set-received",
                    transactionResolvers(sender.getName(), amount, newBalance));
        }
    }

    private void handleReload(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length != 1) {
            sendUsage(sender, "reload");
            return;
        }
        boolean configLoaded = config.reload();
        economy.setDefaultElo(config.duelStartingElo());
        boolean shopLoaded = shopConfig.reload();
        boolean hologramsLoaded = hologramManager.reloadAll();
        boolean minesLoaded = mines.reloadAll();
        boolean arenasLoaded = duelCommand.reloadArenas();
        placeholderRefresh.run();
        bankGuis.refreshOpenGuis();
        leaderboardGuis.reloadOpenGuis();
        ranksGuis.reloadOpenGuis();
        shopGuis.reloadOpenGuis();
        if (!configLoaded || !shopLoaded || !hologramsLoaded || !minesLoaded || !arenasLoaded) {
            config.send(sender, "reload-failed");
            return;
        }
        config.send(sender, "reload-success");
    }

    private void handleDuel(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        duelCommand.handleAdmin(sender, Arrays.copyOfRange(args, 1, args.length));
    }

    /** {@code /sponge admin test <win|lose>} (permission sponge.admin). */
    private void handleSpongeAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("test")) {
            duelCommand.handleAdmin(sender, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        config.send(sender, "duels.admin.test-usage");
    }

    // ------------------------------------------------------------------ hologram subcommands

    private void handleHologram(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            config.send(sender, "no-permission");
            return;
        }
        if (args.length < 3) {
            sendUsage(sender, "hologram");
            return;
        }
        switch (args[2].toLowerCase(Locale.ROOT)) {
            case "summon" -> handleHologramSummon(sender, args);
            case "list" -> handleHologramList(sender, args);
            case "move" -> handleHologramMove(sender, args);
            case "tphere" -> handleHologramTpHere(sender, args);
            case "teleport" -> handleHologramTeleport(sender, args);
            case "scale" -> handleHologramScale(sender, args);
            case "remove" -> handleHologramRemove(sender, args);
            default -> sendUsage(sender, "hologram");
        }
    }

    private void handleHologramSummon(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        if (args.length != 4 && args.length != 5) {
            sendUsage(sender, "hologram");
            return;
        }
        StatType stat = StatType.fromKey(args[3]).orElse(null);
        if (stat == null) {
            sendInvalidStat(sender, args[3]);
            return;
        }
        String id;
        if (args.length == 5) {
            id = HologramManager.normalizeId(args[4]);
            if (!hologramManager.isValidId(id)) {
                config.send(sender, "leaderboard-hologram.messages.invalid-id");
                return;
            }
            if (hologramManager.find(id).isPresent()) {
                config.send(sender, "leaderboard-hologram.messages.already-exists",
                        Placeholder.unparsed("id", id));
                return;
            }
        } else {
            id = hologramManager.nextId(stat);
        }
        Location location = player.getLocation();
        Location target = new Location(location.getWorld(), location.getX(), location.getY(), location.getZ(),
                snapYaw(location.getYaw() + 180.0f), 0.0f);
        double defaultScale = Math.max(config.hologramMinScale(), Math.min(config.hologramMaxScale(), 1.0));
        LeaderboardHologram hologram = hologramManager.add(stat, id, target, defaultScale);
        config.send(sender, "leaderboard-hologram.messages.summoned", hologramResolvers(hologram));
    }

    private void handleHologramMove(CommandSender sender, String[] args) {
        if (args.length != 4 && args.length != 7) {
            sendUsage(sender, "hologram");
            return;
        }
        LeaderboardHologram hologram = findHologram(sender, args[3]);
        if (hologram == null) {
            return;
        }
        if (args.length == 4) {
            if (!(sender instanceof Player player)) {
                config.send(sender, "player-only");
                return;
            }
            moveToPlayer(sender, player, hologram);
            return;
        }
        Location base = sender instanceof Player player ? player.getLocation() : null;
        double x;
        double y;
        double z;
        try {
            x = parseCoordinate(args[4], base == null ? 0.0 : base.getX(), base != null);
            y = parseCoordinate(args[5], base == null ? 0.0 : base.getY(), base != null);
            z = parseCoordinate(args[6], base == null ? 0.0 : base.getZ(), base != null);
        } catch (NumberFormatException e) {
            config.send(sender, "leaderboard-hologram.messages.invalid-coordinates");
            return;
        }
        hologramManager.move(hologram, x, y, z);
        config.send(sender, "leaderboard-hologram.messages.moved", hologramResolvers(hologram));
    }

    private void handleHologramTpHere(CommandSender sender, String[] args) {
        if (args.length != 4) {
            sendUsage(sender, "hologram");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        LeaderboardHologram hologram = findHologram(sender, args[3]);
        if (hologram == null) {
            return;
        }
        moveToPlayer(sender, player, hologram);
    }

    private void moveToPlayer(CommandSender sender, Player player, LeaderboardHologram hologram) {
        Location location = player.getLocation();
        Location target = new Location(location.getWorld(), location.getX(), location.getY(), location.getZ(),
                snapYaw(location.getYaw() + 180.0f), 0.0f);
        hologramManager.move(hologram, target);
        config.send(sender, "leaderboard-hologram.messages.moved", hologramResolvers(hologram));
    }

    private void handleHologramTeleport(CommandSender sender, String[] args) {
        if (args.length != 4) {
            sendUsage(sender, "hologram");
            return;
        }
        if (!(sender instanceof Player player)) {
            config.send(sender, "player-only");
            return;
        }
        LeaderboardHologram hologram = findHologram(sender, args[3]);
        if (hologram == null) {
            return;
        }
        Location location = hologram.location();
        if (location == null) {
            config.send(sender, "leaderboard-hologram.messages.teleport-failed", hologramResolvers(hologram));
            return;
        }
        player.teleport(location);
        config.send(sender, "leaderboard-hologram.messages.teleported", hologramResolvers(hologram));
    }

    private void handleHologramScale(CommandSender sender, String[] args) {
        if (args.length != 5) {
            sendUsage(sender, "hologram");
            return;
        }
        LeaderboardHologram hologram = findHologram(sender, args[3]);
        if (hologram == null) {
            return;
        }
        double scale;
        try {
            scale = parseDecimal(args[4]);
        } catch (NumberFormatException e) {
            sendInvalidScale(sender);
            return;
        }
        if (scale < config.hologramMinScale() || scale > config.hologramMaxScale()) {
            sendInvalidScale(sender);
            return;
        }
        hologramManager.setScale(hologram, scale);
        config.send(sender, "leaderboard-hologram.messages.scaled", hologramResolvers(hologram));
    }

    private void handleHologramRemove(CommandSender sender, String[] args) {
        if (args.length != 4) {
            sendUsage(sender, "hologram");
            return;
        }
        LeaderboardHologram hologram = findHologram(sender, args[3]);
        if (hologram == null) {
            return;
        }
        hologramManager.remove(hologram.id());
        config.send(sender, "leaderboard-hologram.messages.removed", hologramResolvers(hologram));
    }

    private void handleHologramList(CommandSender sender, String[] args) {
        if (args.length != 3) {
            sendUsage(sender, "hologram");
            return;
        }
        List<LeaderboardHologram> all = hologramManager.all();
        config.sendRaw(sender, "leaderboard-hologram.list.header",
                Placeholder.unparsed("count", Integer.toString(all.size())));
        if (all.isEmpty()) {
            config.sendRaw(sender, "leaderboard-hologram.list.empty");
            return;
        }
        for (LeaderboardHologram hologram : all) {
            TagResolver[] base = hologramResolvers(hologram);
            Component teleportButton = button("teleport",
                    "/sponge leaderboard hologram teleport " + hologram.id(), base);
            Component moveButton = button("move",
                    "/sponge leaderboard hologram tphere " + hologram.id(), base);
            Component removeButton = button("remove",
                    "/sponge leaderboard hologram remove " + hologram.id(), base);
            TagResolver[] resolvers = new TagResolver[base.length + 3];
            System.arraycopy(base, 0, resolvers, 0, base.length);
            resolvers[base.length] = Placeholder.component("teleport_button", teleportButton);
            resolvers[base.length + 1] = Placeholder.component("move_button", moveButton);
            resolvers[base.length + 2] = Placeholder.component("remove_button", removeButton);
            config.sendRaw(sender, "leaderboard-hologram.list.entry", resolvers);
        }
    }

    private Component button(String name, String command, TagResolver[] resolvers) {
        String base = "leaderboard-hologram.list.buttons." + name;
        Component label = config.component(base, resolvers);
        Component hover = config.component(base + "-hover", resolvers);
        return label.clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(hover));
    }

    private LeaderboardHologram findHologram(CommandSender sender, String rawId) {
        String id = HologramManager.normalizeId(rawId);
        LeaderboardHologram hologram = hologramManager.find(id).orElse(null);
        if (hologram == null) {
            config.send(sender, "leaderboard-hologram.messages.not-found", Placeholder.unparsed("id", id));
        }
        return hologram;
    }

    private void sendInvalidScale(CommandSender sender) {
        config.send(sender, "leaderboard-hologram.messages.invalid-scale",
                Placeholder.unparsed("min", formatDecimal(config.hologramMinScale())),
                Placeholder.unparsed("max", formatDecimal(config.hologramMaxScale())));
    }

    private void sendInvalidStat(CommandSender sender, String input) {
        config.send(sender, "leaderboard-invalid-stat",
                Placeholder.unparsed("input", input),
                Placeholder.unparsed("stats", String.join(", ", STAT_OPTIONS)));
    }

    private TagResolver[] hologramResolvers(LeaderboardHologram hologram) {
        TagResolver[] base = config.statResolvers(hologram.stat());
        TagResolver[] all = new TagResolver[base.length + 6];
        System.arraycopy(base, 0, all, 0, base.length);
        all[base.length] = Placeholder.unparsed("id", hologram.id());
        all[base.length + 1] = Placeholder.unparsed("world", hologram.worldName());
        all[base.length + 2] = Placeholder.unparsed("x", formatDecimal(hologram.x()));
        all[base.length + 3] = Placeholder.unparsed("y", formatDecimal(hologram.y()));
        all[base.length + 4] = Placeholder.unparsed("z", formatDecimal(hologram.z()));
        all[base.length + 5] = Placeholder.unparsed("scale", formatDecimal(hologram.scale()));
        return all;
    }

    private static double parseCoordinate(String raw, double base, boolean hasBase) {
        String text = raw.trim();
        boolean relative = text.startsWith("~");
        if (relative && !hasBase) {
            throw new NumberFormatException("relative coordinate without a player position");
        }
        String number = relative ? text.substring(1) : text;
        double offset = 0.0;
        if (!number.isEmpty()) {
            if (!NUMBER_PATTERN.matcher(number).matches()) {
                throw new NumberFormatException("not a number");
            }
            offset = Double.parseDouble(number);
            if (!Double.isFinite(offset)) {
                throw new NumberFormatException("not a finite number");
            }
        }
        double value = relative ? base + offset : offset;
        if (!Double.isFinite(value) || Math.abs(value) > MAX_COORDINATE) {
            throw new NumberFormatException("coordinate out of range");
        }
        return value;
    }

    private static double parseDecimal(String raw) {
        String text = raw.trim();
        if (!NUMBER_PATTERN.matcher(text).matches()) {
            throw new NumberFormatException("not a number");
        }
        double value = Double.parseDouble(text);
        if (!Double.isFinite(value)) {
            throw new NumberFormatException("not a finite number");
        }
        return value;
    }

    private static float snapYaw(float yaw) {
        float snapped = Math.round(yaw / 45.0f) * 45.0f;
        snapped %= 360.0f;
        if (snapped > 180.0f) {
            snapped -= 360.0f;
        } else if (snapped <= -180.0f) {
            snapped += 360.0f;
        }
        return snapped;
    }

    private static String formatDecimal(double value) {
        String text = String.format(Locale.US, "%.2f", value);
        if (text.indexOf('.') >= 0) {
            text = text.replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return text.equals("-0") ? "0" : text;
    }

    // ------------------------------------------------------------------ helpers

    private void sendHelp(CommandSender sender) {
        boolean use = sender.hasPermission(PERMISSION_USE);
        boolean admin = sender.hasPermission(PERMISSION_ADMIN);
        boolean bank = sender.hasPermission(PERMISSION_BANK);
        boolean bal = sender.hasPermission(PERMISSION_BAL);
        boolean pay = sender.hasPermission(PERMISSION_PAY);
        boolean baltop = sender.hasPermission(PERMISSION_BALTOP);
        boolean ranks = sender.hasPermission(PERMISSION_RANKS);
        boolean shop = sender.hasPermission(PERMISSION_SHOP);
        if (!use && !admin && !bank && !bal && !pay && !baltop && !ranks && !shop) {
            config.send(sender, "no-permission");
            return;
        }
        config.sendRaw(sender, "help.header");
        if (bank) {
            sendHelpLine(sender, "bank");
        }
        if (bal) {
            sendHelpLine(sender, "bal");
        }
        if (pay) {
            sendHelpLine(sender, "pay");
        }
        if (baltop) {
            sendHelpLine(sender, "baltop");
            sendHelpLine(sender, "leaderboard");
        }
        if (ranks) {
            sendHelpLine(sender, "ranks");
        }
        if (shop) {
            sendHelpLine(sender, "shop");
        }
        if (admin) {
            sendHelpLine(sender, "give");
            sendHelpLine(sender, "set");
            sendHelpLine(sender, "mine");
            sendHelpLine(sender, "duel");
            sendHelpLine(sender, "admin");
            sendHelpLine(sender, "hologram");
            sendHelpLine(sender, "reload");
        }
    }

    private void sendHelpLine(CommandSender sender, String key) {
        config.sendRaw(sender, "help.line",
                Placeholder.unparsed("usage", config.string("help." + key + ".usage")),
                Placeholder.unparsed("description", config.string("help." + key + ".description")));
    }

    private void sendUsage(CommandSender sender, String key) {
        config.send(sender, "usage",
                Placeholder.unparsed("usage", config.string("usage-text." + key)));
    }

    private void sendUnknownPlayer(CommandSender sender, String name) {
        config.send(sender, "player-not-found", Placeholder.unparsed("player", name));
    }

    private void sendLimitReached(CommandSender sender, String playerName) {
        config.send(sender, "limit-reached",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("max", config.format(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("raw_max", config.raw(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("unit", config.unit(EconomyManager.MAX_BALANCE)));
    }

    private Target resolveTarget(CommandSender sender, String name) {
        UUID uuid = economy.findUuid(name);
        if (uuid == null) {
            sendUnknownPlayer(sender, name);
            return null;
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) {
            economy.recordPlayer(online);
        }
        String canonicalName = online != null ? online.getName() : economy.getName(uuid);
        if (canonicalName == null || canonicalName.isEmpty()) {
            canonicalName = name;
        }
        return new Target(uuid, canonicalName, online);
    }

    /**
     * Parses an amount with {@link NumberUtil#parseAmount(String)} and checks the allowed range.
     * Sends the configured {@code invalid-amount} message and returns {@code null} on failure.
     */
    private Long parseAmount(CommandSender sender, String raw, long minimum) {
        long value;
        try {
            value = NumberUtil.parseAmount(raw);
        } catch (NumberFormatException e) {
            sendInvalidAmount(sender, raw, minimum, e.getMessage());
            return null;
        }
        if (value < minimum || value > EconomyManager.MAX_BALANCE) {
            sendInvalidAmount(sender, raw, minimum, NumberUtil.REASON_OUT_OF_RANGE);
            return null;
        }
        return value;
    }

    private void sendInvalidAmount(CommandSender sender, String raw, long minimum, String reasonKey) {
        String key = reasonKey == null ? "invalid" : reasonKey;
        String reason = config.string("invalid-amount-reasons." + key);
        if (reason.isBlank()) {
            reason = config.string("invalid-amount-reasons.invalid", key);
        }
        config.send(sender, "invalid-amount",
                Placeholder.unparsed("input", raw),
                Placeholder.unparsed("min", config.format(minimum)),
                Placeholder.unparsed("raw_min", Long.toString(minimum)),
                Placeholder.unparsed("max", config.format(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("raw_max", config.raw(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("reason", reason));
    }

    private TagResolver[] balanceResolvers(long balance) {
        return new TagResolver[]{
                Placeholder.unparsed("balance", config.formatBalance(balance)),
                Placeholder.unparsed("raw_balance", config.raw(balance)),
                Placeholder.unparsed("unit", config.unit(balance)),
                Placeholder.unparsed("unit_title", config.unitTitle(balance)),
                Placeholder.unparsed("balance_unit", config.unit(balance)),
                Placeholder.unparsed("balance_unit_title", config.unitTitle(balance))
        };
    }

    private static TagResolver[] withPlayer(String playerName, TagResolver[] base) {
        TagResolver[] resolvers = new TagResolver[base.length + 1];
        resolvers[0] = Placeholder.unparsed("player", playerName);
        System.arraycopy(base, 0, resolvers, 1, base.length);
        return resolvers;
    }

    private TagResolver[] transactionResolvers(String playerName, long amount, long balance) {
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.unparsed("player", playerName));
        resolvers.add(Placeholder.unparsed("amount", config.format(amount)));
        resolvers.add(Placeholder.unparsed("raw_amount", config.raw(amount)));
        resolvers.add(Placeholder.unparsed("unit", config.unit(amount)));
        resolvers.add(Placeholder.unparsed("unit_title", config.unitTitle(amount)));
        resolvers.add(Placeholder.unparsed("amount_unit", config.unit(amount)));
        resolvers.add(Placeholder.unparsed("amount_unit_title", config.unitTitle(amount)));
        resolvers.add(Placeholder.unparsed("balance", config.format(balance)));
        resolvers.add(Placeholder.unparsed("raw_balance", config.raw(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit", config.unit(balance)));
        resolvers.add(Placeholder.unparsed("balance_unit_title", config.unitTitle(balance)));
        return resolvers.toArray(TagResolver[]::new);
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

    private record Target(UUID uuid, String name, Player online) {
    }
}

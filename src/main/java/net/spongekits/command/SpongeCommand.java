package net.spongekits.command;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.baltop.BaltopGuiManager;
import net.spongekits.bank.BankGuiManager;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.shop.ShopConfig;
import net.spongekits.shop.ShopGuiManager;
import net.spongekits.util.NumberUtil;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Handles {@code /sponge <bank|bal|pay|baltop|shop|give|set|reload>} and its tab completion.
 */
public final class SpongeCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION_USE = "sponge.use";
    public static final String PERMISSION_ADMIN = "sponge.admin";

    private static final List<String> AMOUNT_SUGGESTIONS = List.of("100", "1k", "10k", "100k", "1m");

    private final EconomyManager economy;
    private final BankGuiManager bankGuis;
    private final BaltopGuiManager baltopGuis;
    private final ShopGuiManager shopGuis;
    private final PluginConfig config;
    private final ShopConfig shopConfig;

    public SpongeCommand(EconomyManager economy, BankGuiManager bankGuis, BaltopGuiManager baltopGuis,
                         ShopGuiManager shopGuis, PluginConfig config, ShopConfig shopConfig) {
        this.economy = economy;
        this.bankGuis = bankGuis;
        this.baltopGuis = baltopGuis;
        this.shopGuis = shopGuis;
        this.config = config;
        this.shopConfig = shopConfig;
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
            case "shop" -> handleShop(sender, args);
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
            if (sender.hasPermission(PERMISSION_USE)) {
                options.add("bal");
                options.add("bank");
                options.add("baltop");
                options.add("shop");
                options.add("pay");
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                options.add("give");
                options.add("reload");
                options.add("set");
            }
            return filter(options, args[0]);
        }

        String subcommand = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            boolean useSubcommand = subcommand.equals("bal") || subcommand.equals("pay");
            boolean adminSubcommand = subcommand.equals("give") || subcommand.equals("set");
            boolean allowed = (useSubcommand && sender.hasPermission(PERMISSION_USE))
                    || (adminSubcommand && sender.hasPermission(PERMISSION_ADMIN));
            return allowed ? filter(economy.getKnownNames(), args[1]) : List.of();
        }

        if (args.length == 3) {
            boolean allowed = (subcommand.equals("pay") && sender.hasPermission(PERMISSION_USE))
                    || ((subcommand.equals("give") || subcommand.equals("set"))
                    && sender.hasPermission(PERMISSION_ADMIN));
            if (allowed) {
                return filter(AMOUNT_SUGGESTIONS, args[2]);
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------------ subcommands

    private void handleBank(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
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
        if (!sender.hasPermission(PERMISSION_USE)) {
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
        if (!sender.hasPermission(PERMISSION_USE)) {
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
        if (!sender.hasPermission(PERMISSION_USE)) {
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
        baltopGuis.open(player);
    }

    private void handleShop(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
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
                    transactionResolvers(target.name(), amount, newBalance));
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
        boolean shopLoaded = shopConfig.reload();
        bankGuis.refreshOpenGuis();
        baltopGuis.reloadOpenGuis();
        shopGuis.reloadOpenGuis();
        if (!configLoaded || !shopLoaded) {
            config.send(sender, "reload-failed");
            return;
        }
        config.send(sender, "reload-success");
    }

    // ------------------------------------------------------------------ helpers

    private void sendHelp(CommandSender sender) {
        boolean use = sender.hasPermission(PERMISSION_USE);
        boolean admin = sender.hasPermission(PERMISSION_ADMIN);
        if (!use && !admin) {
            config.send(sender, "no-permission");
            return;
        }
        config.sendRaw(sender, "help.header");
        if (use) {
            sendHelpLine(sender, "bank");
            sendHelpLine(sender, "bal");
            sendHelpLine(sender, "pay");
            sendHelpLine(sender, "baltop");
            sendHelpLine(sender, "shop");
        }
        if (admin) {
            sendHelpLine(sender, "give");
            sendHelpLine(sender, "set");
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
            sendInvalidAmount(sender, raw, minimum, "out of range");
            return null;
        }
        return value;
    }

    private void sendInvalidAmount(CommandSender sender, String raw, long minimum, String reason) {
        config.send(sender, "invalid-amount",
                Placeholder.unparsed("input", raw),
                Placeholder.unparsed("min", config.format(minimum)),
                Placeholder.unparsed("raw_min", Long.toString(minimum)),
                Placeholder.unparsed("max", config.format(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("raw_max", config.raw(EconomyManager.MAX_BALANCE)),
                Placeholder.unparsed("reason", reason == null ? "invalid" : reason));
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

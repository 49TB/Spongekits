package net.spongekits.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.baltop.BaltopGuiManager;
import net.spongekits.bank.BankGuiManager;
import net.spongekits.economy.EconomyManager;
import net.spongekits.util.Text;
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
 * Handles {@code /sponge <bank|bal|pay|baltop|give|set>} and its tab completion.
 */
public final class SpongeCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION_USE = "sponge.use";
    public static final String PERMISSION_ADMIN = "sponge.admin";

    private static final Component NO_PERMISSION =
            Text.parse("<red>You do not have permission to use this command.</red>");
    private static final List<String> PAY_AMOUNTS = List.of("1", "10", "64", "100");
    private static final List<String> GIVE_AMOUNTS = List.of("1", "10", "64", "100");
    private static final List<String> SET_AMOUNTS = List.of("0", "1", "10", "64", "100");

    private final EconomyManager economy;
    private final BankGuiManager bankGuis;
    private final BaltopGuiManager baltopGuis;

    public SpongeCommand(EconomyManager economy, BankGuiManager bankGuis, BaltopGuiManager baltopGuis) {
        this.economy = economy;
        this.bankGuis = bankGuis;
        this.baltopGuis = baltopGuis;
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
            case "give" -> handleGive(sender, args);
            case "set" -> handleSet(sender, args);
            default -> sender.sendMessage(Text.parse("<red>Unknown subcommand. Use <white>/sponge</white> for help.</red>"));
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
                options.add("pay");
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                options.add("give");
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
            if (subcommand.equals("pay") && sender.hasPermission(PERMISSION_USE)) {
                return filter(PAY_AMOUNTS, args[2]);
            }
            if (sender.hasPermission(PERMISSION_ADMIN)) {
                if (subcommand.equals("give")) {
                    return filter(GIVE_AMOUNTS, args[2]);
                }
                if (subcommand.equals("set")) {
                    return filter(SET_AMOUNTS, args[2]);
                }
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------------ subcommands

    private void handleBank(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Text.parse("<red>Only players can open the bank.</red>"));
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "/sponge bank");
            return;
        }
        bankGuis.open(player);
    }

    private void handleBalance(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (args.length == 1) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Text.parse("<red>Only players can check their own balance. Use <white>/sponge bal <player></white> from the console.</red>"));
                return;
            }
            long balance = economy.getBalance(player.getUniqueId());
            player.sendMessage(Text.parse("<#555555>| <gray>Your balance: <#FFE090><balance> <unit>",
                    Placeholder.unparsed("balance", Text.amount(balance)),
                    Placeholder.unparsed("unit", Text.unit(balance))));
            return;
        }
        if (args.length != 2) {
            sendUsage(sender, "/sponge bal [player]");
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
        sender.sendMessage(Text.parse("<#555555>| <gray><player> has <#FFE090><balance> <unit>.",
                Placeholder.unparsed("player", displayName),
                Placeholder.unparsed("balance", Text.amount(balance)),
                Placeholder.unparsed("unit", Text.unit(balance))));
    }

    private void handlePay(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Text.parse("<red>Only players can pay other players.</red>"));
            return;
        }
        if (args.length != 3) {
            sendUsage(player, "/sponge pay <player> <amount>");
            return;
        }
        Target target = resolveTarget(player, args[1]);
        if (target == null) {
            return;
        }
        if (target.uuid().equals(player.getUniqueId())) {
            player.sendMessage(Text.parse("<red>You cannot pay yourself.</red>"));
            return;
        }
        Long amount = parsePayAmount(player, args[2]);
        if (amount == null) {
            return;
        }

        long balance = economy.getBalance(player.getUniqueId());
        if (balance < amount) {
            player.sendMessage(Text.parse("<red>You do not have enough coins. You have <balance> <unit>.</red>",
                    Placeholder.unparsed("balance", Text.amount(balance)),
                    Placeholder.unparsed("unit", Text.unit(balance))));
            return;
        }
        if (economy.getBalance(target.uuid()) > EconomyManager.MAX_BALANCE - amount) {
            sendLimitReached(player, target.name());
            return;
        }
        // transfer() checks both accounts again and moves the coins in one atomic step.
        if (!economy.transfer(player.getUniqueId(), target.uuid(), amount)) {
            player.sendMessage(Text.parse("<red>Your payment could not be completed. Please try again.</red>"));
            return;
        }

        String amountText = Text.amount(amount);
        String unitText = Text.unit(amount);
        long remaining = economy.getBalance(player.getUniqueId());
        player.sendMessage(Text.parse("<#FFE090>You paid <amount> <unit> to <player>. <dark_gray>|</dark_gray> <gray>Balance: <#FFE090><balance> <unit>",
                Placeholder.unparsed("amount", amountText),
                Placeholder.unparsed("unit", unitText),
                Placeholder.unparsed("player", target.name()),
                Placeholder.unparsed("balance", Text.amount(remaining))));
        if (target.online() != null && !target.online().equals(player)) {
            target.online().sendMessage(Text.parse("<#FFE090>You received <amount> <unit> from <player>.",
                    Placeholder.unparsed("amount", amountText),
                    Placeholder.unparsed("unit", unitText),
                    Placeholder.unparsed("player", player.getName())));
        }
    }

    private void handleBaltop(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_USE)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Text.parse("<red>Only players can open the leaderboard.</red>"));
            return;
        }
        if (args.length != 1) {
            sendUsage(player, "/sponge baltop");
            return;
        }
        baltopGuis.open(player);
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (args.length != 3) {
            sendUsage(sender, "/sponge give <player> <amount>");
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

        Component confirmation = Text.parse("<#FFE090>Gave <amount> <unit> to <player>.",
                Placeholder.unparsed("amount", Text.amount(amount)),
                Placeholder.unparsed("unit", Text.unit(amount)),
                Placeholder.unparsed("player", target.name()));
        sender.sendMessage(confirmation);
        if (target.online() != null && !target.online().equals(sender)) {
            target.online().sendMessage(Text.parse("<#FFE090>You received <amount> <unit> from an admin.",
                    Placeholder.unparsed("amount", Text.amount(amount)),
                    Placeholder.unparsed("unit", Text.unit(amount))));
        }
    }

    private void handleSet(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        if (args.length != 3) {
            sendUsage(sender, "/sponge set <player> <amount>");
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

        sender.sendMessage(Text.parse("<#FFE090>Set <player>'s balance to <balance> <unit>.",
                Placeholder.unparsed("player", target.name()),
                Placeholder.unparsed("balance", Text.amount(amount)),
                Placeholder.unparsed("unit", Text.unit(amount))));
        if (target.online() != null && !target.online().equals(sender)) {
            target.online().sendMessage(Text.parse("<#FFE090>An admin set your balance to <balance> <unit>.",
                    Placeholder.unparsed("balance", Text.amount(amount)),
                    Placeholder.unparsed("unit", Text.unit(amount))));
        }
    }

    // ------------------------------------------------------------------ helpers

    private void sendHelp(CommandSender sender) {
        boolean use = sender.hasPermission(PERMISSION_USE);
        boolean admin = sender.hasPermission(PERMISSION_ADMIN);
        if (!use && !admin) {
            sender.sendMessage(NO_PERMISSION);
            return;
        }
        sender.sendMessage(Text.parse("<gradient:#FFE090:#FFC326><bold>SpongeKits</bold></gradient> <dark_gray>|</dark_gray> <gray>Coin Economy</gray>"));
        if (use) {
            sendHelpLine(sender, "/sponge bank", "Open the bank menu.");
            sendHelpLine(sender, "/sponge bal [player]", "Check a coin balance.");
            sendHelpLine(sender, "/sponge pay <player> <amount>", "Send coins to another player.");
            sendHelpLine(sender, "/sponge baltop", "Open the richest players menu.");
        }
        if (admin) {
            sendHelpLine(sender, "/sponge give <player> <amount>", "Give coins to a player.");
            sendHelpLine(sender, "/sponge set <player> <amount>", "Set a player's balance.");
        }
    }

    private static void sendHelpLine(CommandSender sender, String usage, String description) {
        sender.sendMessage(Text.parse("<#555555>| <white><usage></white> <dark_gray>-</dark_gray> <gray><description></gray>",
                Placeholder.unparsed("usage", usage),
                Placeholder.unparsed("description", description)));
    }

    private static void sendUsage(CommandSender sender, String usage) {
        sender.sendMessage(Text.parse("<red>Usage: <white><usage></white></red>",
                Placeholder.unparsed("usage", usage)));
    }

    private static void sendUnknownPlayer(CommandSender sender, String name) {
        sender.sendMessage(Text.parse("<red>Player <white><player></white> was not found. They must join the server once first.</red>",
                Placeholder.unparsed("player", name)));
    }

    private static void sendLimitReached(CommandSender sender, String playerName) {
        sender.sendMessage(Text.parse("<red>That would push <white><player></white>'s balance above the maximum of <white><max></white> coins.</red>",
                Placeholder.unparsed("player", playerName),
                Placeholder.unparsed("max", Text.amount(EconomyManager.MAX_BALANCE))));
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
     * Parses a whole-number amount. Sends a clean error and returns {@code null} when the input
     * is not a number or is out of range.
     */
    private static Long parseAmount(CommandSender sender, String raw, long minimum) {
        long value;
        try {
            value = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            sender.sendMessage(Text.parse("<red><input> is not a valid whole number.</red>",
                    Placeholder.unparsed("input", raw)));
            return null;
        }
        if (value < minimum || value > EconomyManager.MAX_BALANCE) {
            sender.sendMessage(Text.parse("<red>Amount must be between <min> and <max>.</red>",
                    Placeholder.unparsed("min", Text.amount(minimum)),
                    Placeholder.unparsed("max", Text.amount(EconomyManager.MAX_BALANCE))));
            return null;
        }
        return value;
    }

    /**
     * Parses a payment amount. Sends a clean error and returns {@code null} when the input is
     * not a number, is zero or negative, or is above the maximum balance.
     */
    private static Long parsePayAmount(CommandSender sender, String raw) {
        long value;
        try {
            value = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            sender.sendMessage(Text.parse("<red><input> is not a valid whole number. Use a number like <white>10</white> or <white>64</white>.</red>",
                    Placeholder.unparsed("input", raw)));
            return null;
        }
        if (value <= 0L) {
            sender.sendMessage(Text.parse("<red>Amount must be a positive whole number.</red>"));
            return null;
        }
        if (value > EconomyManager.MAX_BALANCE) {
            sender.sendMessage(Text.parse("<red>Amount must be between <min> and <max>.</red>",
                    Placeholder.unparsed("min", Text.amount(1L)),
                    Placeholder.unparsed("max", Text.amount(EconomyManager.MAX_BALANCE))));
            return null;
        }
        return value;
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

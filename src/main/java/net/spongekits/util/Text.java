package net.spongekits.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.regex.Pattern;

/**
 * Shared text helpers for chat messages, action bars and item text.
 *
 * <p>Every template accepts MiniMessage tags, legacy color codes such as {@code &a}
 * and legacy hex colors such as {@code &#FFE090} in the same string.</p>
 */
public final class Text {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    /** Curly placeholders such as {player} are expanded to MiniMessage tags such as <player>. */
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([a-zA-Z0-9_]+)}");

    private Text() {
    }

    /**
     * Parses a MiniMessage or legacy-colored string into a component.
     *
     * @param template the template text
     * @param resolvers optional tag resolvers, for example {@code Placeholder.unparsed(...)}
     * @return the parsed component
     */
    public static Component parse(String template, TagResolver... resolvers) {
        return MINI_MESSAGE.deserialize(prepare(template), resolvers);
    }

    /**
     * Parses an item display name or lore line. Item text is never italic unless the
     * template asks for it with an explicit {@code <italic>} tag.
     */
    public static Component parseItem(String template, TagResolver... resolvers) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }
        return MINI_MESSAGE.deserialize("<!italic>" + prepare(template), resolvers);
    }

    private static String prepare(String template) {
        String legacy = convertLegacy(template == null ? "" : template);
        return PLACEHOLDER_PATTERN.matcher(legacy).replaceAll("<$1>");
    }

    /**
     * Converts legacy color codes ({@code &a}, {@code §a}, {@code &#RRGGBB}) to
     * MiniMessage tags. MiniMessage tags already in the text are left untouched.
     */
    public static String convertLegacy(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        int length = input.length();
        for (int i = 0; i < length; i++) {
            char current = input.charAt(i);
            if ((current == '&' || current == '\u00A7') && i + 1 < length) {
                char next = input.charAt(i + 1);
                if (next == '#' && i + 7 < length) {
                    String hex = input.substring(i + 2, i + 8);
                    if (isHex(hex)) {
                        out.append("<#").append(hex).append('>');
                        i += 7;
                        continue;
                    }
                }
                String tag = legacyTag(next);
                if (tag != null) {
                    out.append('<').append(tag).append('>');
                    i++;
                    continue;
                }
            }
            out.append(current);
        }
        return out.toString();
    }

    private static boolean isHex(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean lower = c >= 'a' && c <= 'f';
            boolean upper = c >= 'A' && c <= 'F';
            if (!digit && !lower && !upper) {
                return false;
            }
        }
        return true;
    }

    private static String legacyTag(char code) {
        return switch (Character.toLowerCase(code)) {
            case '0' -> "black";
            case '1' -> "dark_blue";
            case '2' -> "dark_green";
            case '3' -> "dark_aqua";
            case '4' -> "dark_red";
            case '5' -> "dark_purple";
            case '6' -> "gold";
            case '7' -> "gray";
            case '8' -> "dark_gray";
            case '9' -> "blue";
            case 'a' -> "green";
            case 'b' -> "aqua";
            case 'c' -> "red";
            case 'd' -> "light_purple";
            case 'e' -> "yellow";
            case 'f' -> "white";
            case 'k' -> "obfuscated";
            case 'l' -> "bold";
            case 'm' -> "strikethrough";
            case 'n' -> "underlined";
            case 'o' -> "italic";
            case 'r' -> "reset";
            default -> null;
        };
    }
}

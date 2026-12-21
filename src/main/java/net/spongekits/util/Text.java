package net.spongekits.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.Locale;

/**
 * Shared text helpers for chat messages, action bars and item text.
 */
public final class Text {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private Text() {
    }

    /**
     * Parses a MiniMessage string into a component.
     *
     * @param miniMessage the MiniMessage template
     * @param resolvers optional tag resolvers, for example {@code Placeholder.unparsed(...)}
     * @return the parsed component
     */
    public static Component parse(String miniMessage, TagResolver... resolvers) {
        return MINI_MESSAGE.deserialize(miniMessage, resolvers);
    }

    /**
     * Formats a number with thousands separators, for example 1234 becomes "1,234".
     */
    public static String amount(long value) {
        return String.format(Locale.US, "%,d", value);
    }

    /**
     * Returns "coin" for exactly 1 and "coins" for every other amount.
     */
    public static String unit(long value) {
        return value == 1L ? "coin" : "coins";
    }
}

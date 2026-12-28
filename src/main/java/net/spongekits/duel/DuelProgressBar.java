package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.config.PluginConfig;

/**
 * Builds the configurable Unicode progress bar used by {@code /duel stats} and
 * the 3D results screen. The bar has full segments, one optional partial segment
 * and empty segments, so the animation moves in half steps instead of whole cells.
 */
public final class DuelProgressBar {

    private DuelProgressBar() {
    }

    public static Component build(PluginConfig config, double fraction, boolean highlight) {
        int length = clamp(config.getInt("duels.results-screen.progress-bar.length", 10), 1, 40);
        String filledChar = firstGlyph(config.string("duels.results-screen.progress-bar.filled-char", "\u2588"), "\u2588");
        String partialChar = firstGlyph(config.string("duels.results-screen.progress-bar.partial-char", "\u258C"), "\u258C");
        String emptyChar = firstGlyph(config.string("duels.results-screen.progress-bar.empty-char", "\u2591"), "\u2591");
        double clamped = Double.isFinite(fraction) ? Math.max(0.0, Math.min(1.0, fraction)) : 0.0;
        double cells = clamped * length;
        int full = Math.min(length, (int) Math.floor(cells));
        int empty = length - full;
        double remainder = cells - full;
        String partialText = "";
        if (empty > 0 && remainder >= 0.75) {
            full++;
            empty--;
        } else if (empty > 0 && remainder >= 0.25) {
            partialText = partialChar;
            empty--;
        }
        String filledText = filledChar.repeat(full) + partialText;
        String emptyText = emptyChar.repeat(Math.max(0, empty));
        String filledStylePath = highlight
                ? "duels.results-screen.progress-bar.highlight-style"
                : "duels.results-screen.progress-bar.filled-style";
        String filledStyle = config.string(filledStylePath, "<bold>{segments}</bold>");
        String emptyStyle = config.string("duels.results-screen.progress-bar.empty-style", "<dark_gray>{segments}</dark_gray>");
        Component result = Component.empty();
        if (!filledText.isEmpty()) {
            result = result.append(config.componentText(filledStyle, Placeholder.unparsed("segments", filledText)));
        }
        if (!emptyText.isEmpty()) {
            result = result.append(config.componentText(emptyStyle, Placeholder.unparsed("segments", emptyText)));
        }
        return result;
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String firstGlyph(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim();
        int end = trimmed.offsetByCodePoints(0, 1);
        return trimmed.substring(0, end);
    }
}

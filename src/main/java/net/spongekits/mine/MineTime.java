package net.spongekits.mine;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses mine reset durations and formats countdowns and intervals.
 */
public final class MineTime {

    /** How a duration is turned into text. */
    public enum Format {
        /** {@code 04:59} or {@code 1:12:30}. */
        CLOCK,
        /** {@code 4m 59s} or {@code 1h 12m 30s}. */
        UNITS
    }

    /** Longest timer interval in seconds: 10 years. */
    public static final long MAX_INTERVAL_SECONDS = 315_360_000L;

    private static final Pattern PLAIN_SECONDS = Pattern.compile("\\d+");
    private static final Pattern TOKEN = Pattern.compile("(\\d+)([wdhms])");
    private static final int MAX_DIGITS = 10;

    private MineTime() {
    }

    /**
     * Parses durations such as {@code 30s}, {@code 5m}, {@code 1h30m} or {@code 1m30s}.
     * Units are case-insensitive: {@code w} (weeks), {@code d} (days), {@code h} (hours),
     * {@code m} (minutes) and {@code s} (seconds). A plain number is read as seconds.
     *
     * @param input the raw duration text
     * @return the total duration in seconds, always greater than zero
     * @throws NumberFormatException when the text is not a valid positive duration or is too long
     */
    public static long parseSeconds(String input) {
        if (input == null) {
            throw new NumberFormatException("missing");
        }
        String text = input.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            throw new NumberFormatException("empty");
        }
        if (PLAIN_SECONDS.matcher(text).matches()) {
            long seconds = parseNumber(text);
            if (seconds <= 0L) {
                throw new NumberFormatException("zero");
            }
            if (seconds > MAX_INTERVAL_SECONDS) {
                throw new NumberFormatException("too_large");
            }
            return seconds;
        }
        Matcher matcher = TOKEN.matcher(text);
        int position = 0;
        int tokens = 0;
        long total = 0L;
        while (matcher.find()) {
            if (matcher.start() != position) {
                throw new NumberFormatException("invalid");
            }
            position = matcher.end();
            tokens++;
            long value = parseNumber(matcher.group(1));
            long multiplier = switch (matcher.group(2)) {
                case "s" -> 1L;
                case "m" -> 60L;
                case "h" -> 3600L;
                case "d" -> 86_400L;
                case "w" -> 604_800L;
                default -> throw new NumberFormatException("invalid");
            };
            if (value > MAX_INTERVAL_SECONDS / multiplier) {
                throw new NumberFormatException("too_large");
            }
            total += value * multiplier;
            if (total > MAX_INTERVAL_SECONDS) {
                throw new NumberFormatException("too_large");
            }
        }
        if (tokens == 0 || position != text.length()) {
            throw new NumberFormatException("invalid");
        }
        if (total <= 0L) {
            throw new NumberFormatException("zero");
        }
        return total;
    }

    private static long parseNumber(String digits) {
        if (digits.length() > MAX_DIGITS) {
            throw new NumberFormatException("too_large");
        }
        return Long.parseLong(digits);
    }

    /**
     * Formats a duration.
     *
     * @param totalSeconds the duration in seconds (negative values count as zero)
     * @param format {@link Format#CLOCK} or {@link Format#UNITS}
     * @param compact {@code true} for intervals (zero units are left out, so 300 becomes
     *                {@code 5m}); {@code false} for countdowns (all units from the largest down
     *                to seconds are shown, so 4330 becomes {@code 1h 12m 10s})
     * @param daySuffix text after the number of days
     * @param hourSuffix text after the number of hours
     * @param minuteSuffix text after the number of minutes
     * @param secondSuffix text after the number of seconds
     * @return the formatted text
     */
    public static String format(long totalSeconds, Format format, boolean compact,
                                String daySuffix, String hourSuffix, String minuteSuffix, String secondSuffix) {
        long seconds = Math.max(0L, totalSeconds);
        long days = seconds / 86_400L;
        long hours = (seconds % 86_400L) / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        if (format == Format.CLOCK) {
            long totalHours = seconds / 3600L;
            if (totalHours > 0L) {
                return totalHours + ":" + two(minutes) + ":" + two(secs);
            }
            return two(seconds / 60L) + ":" + two(secs);
        }
        StringBuilder out = new StringBuilder();
        if (compact) {
            if (days > 0L) {
                appendUnit(out, days, daySuffix, "d");
            }
            if (hours > 0L) {
                appendUnit(out, hours, hourSuffix, "h");
            }
            if (minutes > 0L) {
                appendUnit(out, minutes, minuteSuffix, "m");
            }
            if (secs > 0L || out.length() == 0) {
                appendUnit(out, secs, secondSuffix, "s");
            }
            return out.toString();
        }
        if (days > 0L) {
            appendUnit(out, days, daySuffix, "d");
        }
        if (days > 0L || hours > 0L) {
            appendUnit(out, hours, hourSuffix, "h");
        }
        if (days > 0L || hours > 0L || minutes > 0L) {
            appendUnit(out, minutes, minuteSuffix, "m");
        }
        appendUnit(out, secs, secondSuffix, "s");
        return out.toString();
    }

    private static void appendUnit(StringBuilder out, long value, String suffix, String fallback) {
        if (out.length() > 0) {
            out.append(' ');
        }
        out.append(value).append(suffix == null ? fallback : suffix);
    }

    private static String two(long value) {
        return value < 10L ? "0" + value : Long.toString(value);
    }
}

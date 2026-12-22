package net.spongekits.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Central number input parsing and display formatting.
 *
 * <p>Input accepts plain whole numbers ({@code 1000}), comma-grouped numbers
 * ({@code 1,000}) and decimal shorthand suffixes, case-insensitive:
 * {@code k} = 1,000, {@code m} = 1,000,000, {@code b} = 1,000,000,000 and
 * {@code t} = 1,000,000,000,000. Fractional coins are truncated toward zero.</p>
 */
public final class NumberUtil {

    private static final Pattern AMOUNT_PATTERN =
            Pattern.compile("^(?:(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?|\\.\\d+)$");
    private static final BigDecimal MAX_LONG = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000L);
    private static final long[] DIVISORS = {
            1_000L,
            1_000_000L,
            1_000_000_000L,
            1_000_000_000_000L
    };
    private static final String[] SUFFIXES = {"K", "M", "B", "T"};

    private NumberUtil() {
    }

    /**
     * Parses an amount from command input.
     *
     * <p>Zero inputs such as {@code 0} or {@code 0k} return {@code 0}; callers decide
     * whether zero is allowed. Negative numbers, NaN, Infinity, inputs that overflow
     * {@code long}, and non-zero inputs that truncate to less than 1 coin are rejected
     * with {@link NumberFormatException}.</p>
     *
     * @param input the raw input text
     * @return the parsed coin amount, zero or positive
     * @throws NumberFormatException when the input is not a valid amount
     */
    public static long parseAmount(String input) {
        if (input == null) {
            throw new NumberFormatException("amount is missing");
        }
        String text = input.trim();
        if (text.isEmpty()) {
            throw new NumberFormatException("amount is empty");
        }

        long multiplier = 1L;
        String numberPart = text;
        char last = text.charAt(text.length() - 1);
        if (Character.isLetter(last)) {
            multiplier = switch (Character.toLowerCase(last)) {
                case 'k' -> 1_000L;
                case 'm' -> 1_000_000L;
                case 'b' -> 1_000_000_000L;
                case 't' -> 1_000_000_000_000L;
                default -> throw new NumberFormatException("unknown suffix");
            };
            numberPart = text.substring(0, text.length() - 1);
        }

        if (!AMOUNT_PATTERN.matcher(numberPart).matches()) {
            throw new NumberFormatException("invalid number");
        }

        BigDecimal number = new BigDecimal(numberPart.replace(",", ""));
        if (number.signum() < 0) {
            throw new NumberFormatException("negative amounts are not allowed");
        }
        BigDecimal scaled = number.multiply(BigDecimal.valueOf(multiplier));
        if (scaled.compareTo(MAX_LONG) > 0) {
            throw new NumberFormatException("amount is too large");
        }
        long value = scaled.setScale(0, RoundingMode.DOWN).longValueExact();
        if (number.signum() == 0) {
            return 0L;
        }
        if (value < 1L) {
            throw new NumberFormatException("amount is less than 1");
        }
        return value;
    }

    /**
     * Formats a number with the configured mode.
     */
    public static String format(long value, NumberFormatMode mode, int shortDecimals) {
        return mode == NumberFormatMode.COMMAS ? formatCommas(value) : formatShort(value, shortDecimals);
    }

    /**
     * Formats playtime in seconds as hours, minutes or seconds.
     * Examples: 2725200 becomes "757h", 2700 becomes "45m" and 42 becomes "42s".
     */
    public static String formatPlaytime(long totalSeconds) {
        long seconds = Math.max(0L, totalSeconds);
        if (seconds >= 3600L) {
            return (seconds / 3600L) + "h";
        }
        if (seconds >= 60L) {
            return (seconds / 60L) + "m";
        }
        return seconds + "s";
    }

    /**
     * Formats a number with thousands separators, for example 1234567 becomes "1,234,567".
     */
    public static String formatCommas(long value) {
        return String.format(Locale.US, "%,d", value);
    }

    /**
     * Formats a number with compact suffixes and up to {@code decimals} decimal places.
     * Trailing zeros and a trailing decimal point are removed. Values under 1,000 stay
     * exact. For example: 540, 1.5K, 250K, 9.96B, 1.2T.
     */
    public static String formatShort(long value, int decimals) {
        if (value > -1_000L && value < 1_000L) {
            return Long.toString(value);
        }
        int places = Math.max(0, Math.min(decimals, 4));
        BigDecimal absolute = BigDecimal.valueOf(value).abs();
        int index = 0;
        while (index < DIVISORS.length - 1
                && absolute.compareTo(BigDecimal.valueOf(DIVISORS[index + 1])) >= 0) {
            index++;
        }
        BigDecimal scaled = absolute.divide(BigDecimal.valueOf(DIVISORS[index]), places, RoundingMode.HALF_UP);
        while (scaled.compareTo(THOUSAND) >= 0 && index < DIVISORS.length - 1) {
            index++;
            scaled = absolute.divide(BigDecimal.valueOf(DIVISORS[index]), places, RoundingMode.HALF_UP);
        }
        String number = scaled.stripTrailingZeros().toPlainString();
        return (value < 0L ? "-" : "") + number + SUFFIXES[index];
    }
}

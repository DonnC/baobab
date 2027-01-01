package com.baobab.core.utils;

import com.baobab.core.exception.BaobabValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Amounts in English words, for invoices, receipts and cheques: {@code words(1234.5)} gives "One thousand two hundred
 * and thirty-four point five", {@code amount(1234.50, "USD")} gives "One thousand two hundred and thirty-four US
 * dollars and fifty cents". Usable from apps and from print templates ({@code ${amountInWords(raw.total, "USD")}}).
 *
 * <pre>{@code
 * BaobabAmountWords.amount(new BigDecimal("1234.50"), "USD");        // ... US dollars and fifty cents
 * BaobabAmountWords.amount(new BigDecimal("80"), "rand", "cents");    // Eighty rand
 * BaobabAmountWords.whole(new BigDecimal("1234"));                    // One thousand two hundred and thirty-four
 * }</pre>
 *
 * Up to 999 trillion; minor units are rounded to two places, half up. Negative amounts start with "Minus".
 */
public final class BaobabAmountWords {

    private static final String[] SMALL = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
    private static final String[] SCALES = {"", "thousand", "million", "billion", "trillion"};
    private static final BigDecimal LIMIT = new BigDecimal("1000000000000000");

    /** Major and minor unit words for common currency codes; any other code or name is used as given. */
    private static final Map<String, String[]> CURRENCIES = Map.ofEntries(
            Map.entry("USD", new String[] {"US dollar", "US dollars", "cent", "cents"}),
            Map.entry("ZWG", new String[] {"ZiG", "ZiG", "cent", "cents"}),
            Map.entry("ZAR", new String[] {"rand", "rand", "cent", "cents"}),
            Map.entry("BWP", new String[] {"pula", "pula", "thebe", "thebe"}),
            Map.entry("ZMW", new String[] {"kwacha", "kwacha", "ngwee", "ngwee"}),
            Map.entry("KES", new String[] {"Kenyan shilling", "Kenyan shillings", "cent", "cents"}),
            Map.entry("NGN", new String[] {"naira", "naira", "kobo", "kobo"}),
            Map.entry("GBP", new String[] {"pound", "pounds", "penny", "pence"}),
            Map.entry("EUR", new String[] {"euro", "euros", "cent", "cents"}),
            Map.entry("INR", new String[] {"rupee", "rupees", "paisa", "paise"}),
            Map.entry("CNY", new String[] {"yuan", "yuan", "fen", "fen"}));

    private BaobabAmountWords() {
    }

    /** The whole part in words, ignoring any fraction: 1234.99 gives "One thousand two hundred and thirty-four". */
    public static String whole(BigDecimal value) {
        BigDecimal checked = checked(value);
        String words = integer(checked.abs().setScale(0, RoundingMode.DOWN).longValueExact());
        return capital((checked.signum() < 0 ? "minus " : "") + words);
    }

    /** A number in words, its fraction digit by digit: 12.05 gives "Twelve point zero five". */
    public static String words(BigDecimal value) {
        BigDecimal checked = checked(value).stripTrailingZeros();
        String text = whole(checked);
        if (checked.scale() <= 0) return text;
        StringBuilder out = new StringBuilder(text).append(" point");
        String digits = checked.abs().toPlainString();
        for (char digit : digits.substring(digits.indexOf('.') + 1).toCharArray()) out.append(' ').append(SMALL[digit - '0']);
        return out.toString();
    }

    /** An amount with its currency: a code such as "USD" or "ZWG", or a plain name used for both units ("rand"). */
    public static String amount(BigDecimal value, String currency) {
        String code = currency == null ? "" : currency.strip();
        String[] units = CURRENCIES.get(code.toUpperCase(Locale.ROOT));
        if (units != null) return amount(value, units[0], units[1], units[2], units[3]);
        return amount(value, code, code, "cent", "cents");
    }

    /** An amount with its major and minor unit names, the same for one and many: {@code amount(v, "rand", "cents")}. */
    public static String amount(BigDecimal value, String major, String minor) {
        return amount(value, major, major, minor, minor);
    }

    /** An amount with each unit's singular and plural: {@code amount(v, "pound", "pounds", "penny", "pence")}. */
    public static String amount(BigDecimal value, String major, String majors, String minor, String minors) {
        BigDecimal rounded = checked(value).setScale(2, RoundingMode.HALF_UP);
        BigDecimal size = rounded.abs();
        long units = size.setScale(0, RoundingMode.DOWN).longValueExact();
        int cents = size.subtract(BigDecimal.valueOf(units)).movePointRight(2).intValueExact();
        StringBuilder out = new StringBuilder(rounded.signum() < 0 ? "minus " : "");
        if (units > 0 || cents == 0) out.append(integer(units)).append(unit(units, major, majors));
        if (cents > 0) {
            if (units > 0) out.append(" and ");
            out.append(integer(cents)).append(unit(cents, minor, minors));
        }
        return capital(out.toString());
    }

    private static String unit(long count, String one, String many) {
        String name = count == 1 ? one : many;
        return name == null || name.isBlank() ? "" : " " + name.strip();
    }

    private static BigDecimal checked(BigDecimal value) {
        if (value == null) throw new BaobabValidationException("There is no amount to write in words.");
        if (value.abs().compareTo(LIMIT) >= 0) throw new BaobabValidationException("Amounts in words go up to 999 trillion.");
        return value;
    }

    /** "one thousand two hundred and thirty-four", "one thousand and five", "two million three hundred thousand". */
    private static String integer(long number) {
        if (number == 0) return SMALL[0];
        List<String> parts = new ArrayList<>();
        long rest = number;
        for (int scale = 0; rest > 0; scale++, rest /= 1000) {
            int group = (int) (rest % 1000);
            if (group == 0) continue;
            String words = hundreds(group);
            if (scale == 0 && group < 100 && number >= 1000) words = "and " + words;
            parts.add(0, SCALES[scale].isEmpty() ? words : words + " " + SCALES[scale]);
        }
        return String.join(" ", parts);
    }

    /** Below a thousand: "five", "forty-two", "three hundred and seven". */
    private static String hundreds(int number) {
        int hundred = number / 100;
        int rest = number % 100;
        String tail = rest == 0 ? "" : rest < 20 ? SMALL[rest] : TENS[rest / 10] + (rest % 10 == 0 ? "" : "-" + SMALL[rest % 10]);
        if (hundred == 0) return tail;
        return SMALL[hundred] + " hundred" + (tail.isEmpty() ? "" : " and " + tail);
    }

    private static String capital(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}

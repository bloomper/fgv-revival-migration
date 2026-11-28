package nu.fgv.revival.migration;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Escapes text from Word so that CommonMark reads it literally, as Nyuppsättning's former import did.
 */
final class Markdown {

    private static final Pattern INLINE_SPECIAL = Pattern.compile("[\\\\`*_\\[\\]#<>!]");
    private static final Pattern LINE_START = Pattern.compile("(?m)^(\\s*)([-+>]|\\d+[.)])(?=\\s|$)");

    private Markdown() {
    }

    /** Inline control characters, and line starts that would become a list, a heading or a quote. */
    static String escape(final String text) {
        final String inline = INLINE_SPECIAL.matcher(text).replaceAll(match -> Matcher.quoteReplacement("\\" + match.group()));

        return LINE_START.matcher(inline).replaceAll(match -> {
            final String marker = match.group(2);
            final String escaped = Character.isDigit(marker.charAt(0))
                    ? marker.substring(0, marker.length() - 1) + "\\" + marker.charAt(marker.length() - 1)
                    : "\\" + marker;

            return Matcher.quoteReplacement(match.group(1) + escaped);
        });
    }
}

package com.jobfinder.scrape;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns vendor-supplied HTML job descriptions into plain text — no extra dependency for what is, in effect,
 *  tag stripping plus a handful of entities. Good enough for hashing and keyword extraction, not a renderer.
 *  Public: also reused by {@link com.jobfinder.job.JobUrlImportService} for a user-pasted job posting URL. */
public final class HtmlText {

    private HtmlText() {
    }

    // Numeric character references (&#160; / &#xa0;) aren't covered by the named-entity replacements below —
    // vendors commonly emit them for a plain non-breaking space, and left undecoded they glue two words
    // together (e.g. "5 years of&#xa0;experience"), silently breaking any later word-boundary matching
    // (taxonomy skill lookup, the minimum-years-of-experience regex) that assumes real whitespace.
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#x?[0-9a-fA-F]+;", Pattern.CASE_INSENSITIVE);

    public static String toPlainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String text = html
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p>", "\n")
                .replaceAll("(?i)</div>", "\n")
                .replaceAll("(?i)<li[^>]*>", "\n- ")
                .replaceAll("(?s)<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&#39;", "'")
                .replace("&quot;", "\"");
        text = decodeNumericEntities(text);
        return text.replaceAll("[ \\t]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    /** Decodes every remaining {@code &#NNN;} / {@code &#xHHH;} reference to its character — a non-breaking
     *  space (160 / 0xa0) becomes a real space so word-boundary matching works; anything else decodes as-is. */
    private static String decodeNumericEntities(String text) {
        Matcher matcher = NUMERIC_ENTITY.matcher(text);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String body = matcher.group().substring(2, matcher.group().length() - 1);
            int codePoint;
            try {
                codePoint = body.startsWith("x") || body.startsWith("X")
                        ? Integer.parseInt(body.substring(1), 16)
                        : Integer.parseInt(body);
            } catch (NumberFormatException e) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group()));
                continue;
            }
            String replacement = codePoint == 0xA0 ? " " : new String(Character.toChars(codePoint));
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }
}

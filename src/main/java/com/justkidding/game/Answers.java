package com.justkidding.game;

import java.text.Normalizer;
import java.util.Locale;

final class Answers {
    static final int MAX_LENGTH = 100;

    private Answers() {}

    /** Without characters that can't be seen or that turn the text around. Empty if nothing is left to see. */
    static String clean(String text) {
        if (text == null) return "";
        // Emoji are joined with U+200D, and flags of regions use U+E0020 to U+E007F.
        String cleaned = text.replaceAll("\\s+", " ")
            .replaceAll("[\\p{Cc}\\p{Cf}&&[^\\x{200D}\\x{E0020}-\\x{E007F}]]", "").strip();
        return cleaned.matches("[\\p{Z}\\p{C}\\p{M}]*") ? "" : cleaned;
    }

    /** Makes all answers look alike, so that style doesn't give the real one away. */
    static String tidy(String text) {
        String tidied = clean(text).replaceAll("(?<!\\.)\\.$", "");
        if (tidied.isEmpty()) return tidied;
        int first = tidied.offsetByCodePoints(0, 1);
        return tidied.substring(0, first).toUpperCase(Locale.ROOT) + tidied.substring(first);
    }

    /** Answers with the same key count as the same answer. */
    static String key(String text) {
        String lower = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String key = lower.replaceFirst("^[^\\p{L}\\p{N}]*(a|an|the)\\s+", "")
            // Other punctuation doesn't matter, but C++ is not C# and -1.5 is not 15.
            .replaceAll("(?<=\\p{N})\\.(?=\\p{N})", "\u00B7")
            .replaceAll("(?<![\\p{L}\\p{N}])-(?=\\p{N})", "\u2212")
            .replaceAll("[^\\p{L}\\p{M}\\p{N}+#%$\u20AC\u00B7\u2212]", "");
        return key.isEmpty() ? lower : key;    // only emoji, for example
    }
}

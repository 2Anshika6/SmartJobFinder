package com.jobfinder.portal;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Spellings a company is likely to use as its ATS board slug, most likely first. Derived only from the name. */
public final class SlugCandidates {

    /** Words companies commonly drop from their slug. */
    private static final Set<String> NOISE = Set.of("inc", "ltd", "llc", "limited", "pvt", "private", "corp",
            "corporation", "co", "company", "technologies", "technology", "tech", "labs", "software", "systems",
            "solutions", "group", "the", "and");

    private SlugCandidates() {
    }

    public static List<String> of(String companyName, int max) {
        String ascii = Normalizer.normalize(companyName, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        List<String> words = List.of(ascii.toLowerCase(Locale.ROOT).replace("&", " and ")
                .replaceAll("[^a-z0-9]+", " ").strip().split(" "));
        List<String> meaningful = words.stream().filter(w -> !w.isBlank() && !NOISE.contains(w)).toList();

        Set<String> slugs = new LinkedHashSet<>();
        if (!meaningful.isEmpty()) {
            slugs.add(String.join("", meaningful));   // "sarvamai"
            if (meaningful.get(0).length() >= 4) {
                slugs.add(meaningful.get(0));         // "sarvam"
            }
            slugs.add(String.join("-", meaningful));  // "sarvam-ai"
        }
        slugs.add(String.join("", words).replaceAll("[^a-z0-9]", "")); // everything, noise included
        slugs.removeIf(s -> s.length() < 2);
        return slugs.stream().limit(max).toList();
    }

    /** Lowercase letters and digits only, for comparing a vendor-reported name with ours. */
    public static String comparable(String name) {
        return name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    public static boolean sameCompany(String ours, String theirs) {
        String a = comparable(ours);
        String b = comparable(theirs);
        return a.length() >= 3 && b.length() >= 3 && (a.contains(b) || b.contains(a));
    }
}

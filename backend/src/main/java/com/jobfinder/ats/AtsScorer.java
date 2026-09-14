package com.jobfinder.ats;

import com.jobfinder.job.Job;
import com.jobfinder.job.JobTech;
import com.jobfinder.job.RequirementLevel;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Phase 8b. Answers a different question from {@link com.jobfinder.match.FitScorer}: not "should I apply" but
 * "will an ATS parse and rank this specific resume *document* well against this JD". Same rule as the fit
 * scorer (D1): deterministic code, never an LLM, versioned so re-running the same input always reproduces the
 * same score — that's what makes the before/after tailoring delta (Phase 10) mean anything.
 */
@Component
public class AtsScorer {

    public static final String VERSION = "v1";

    private static final double W_HARD_SKILLS = 35;
    private static final double W_PREFERRED_SKILLS = 10;
    private static final double W_TITLE = 10;
    private static final double W_EXPERIENCE = 10;
    private static final double W_PARSEABILITY = 15;
    private static final double W_SECTIONS = 10;
    private static final double W_FORMATTING = 10;

    private static final List<String> CANONICAL_SECTIONS =
            List.of("Contact", "Summary", "Skills", "Experience", "Education");
    private static final Set<String> TITLE_STOPWORDS =
            Set.of("a", "an", "the", "and", "or", "of", "for", "i", "ii", "iii", "sr", "jr");
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9+#.]+");

    public record Input(
            String resumeRawText,
            Map<String, String> resumeSections,
            List<String> resumeBullets,
            List<String> resumeSkillNames,
            Integer resumeEstimatedYoe,
            Job job,
            List<JobTech> jobSkills) {
    }

    public record Result(BigDecimal totalScore, Map<String, Object> subscores, List<String> missingKeywords,
                         List<String> warnings) {
    }

    public Result score(Input in) {
        Set<String> resumeSkillsLower = in.resumeSkillNames().stream()
                .map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        List<JobTech> required = in.jobSkills().stream()
                .filter(s -> s.getRequirement() == RequirementLevel.REQUIRED).toList();
        List<JobTech> preferred = in.jobSkills().stream()
                .filter(s -> s.getRequirement() == RequirementLevel.PREFERRED).toList();

        double hardSkillScore = skillCoverage(required, resumeSkillsLower);
        double preferredSkillScore = skillCoverage(preferred, resumeSkillsLower);
        double titleScore = titleAlignment(in.job().getTitle(), in.resumeRawText());
        double experienceScore = experienceMatch(in.job().getMinYoe(), in.resumeEstimatedYoe());

        List<String> warnings = new ArrayList<>();
        double parseabilityScore = parseability(in, warnings);
        double sectionScore = sectionCompleteness(in.resumeSections());
        double formattingScore = formattingHygiene(in, warnings);

        double total = hardSkillScore * W_HARD_SKILLS + preferredSkillScore * W_PREFERRED_SKILLS
                + titleScore * W_TITLE + experienceScore * W_EXPERIENCE + parseabilityScore * W_PARSEABILITY
                + sectionScore * W_SECTIONS + formattingScore * W_FORMATTING;
        BigDecimal totalScore = BigDecimal.valueOf(total / 100.0).setScale(2, RoundingMode.HALF_UP);

        Map<String, Object> subscores = new LinkedHashMap<>();
        subscores.put("hardSkillCoverage", round(hardSkillScore));
        subscores.put("preferredSkillCoverage", round(preferredSkillScore));
        subscores.put("titleAlignment", round(titleScore));
        subscores.put("experienceMatch", round(experienceScore));
        subscores.put("parseability", round(parseabilityScore));
        subscores.put("sectionCompleteness", round(sectionScore));
        subscores.put("formattingHygiene", round(formattingScore));

        Set<String> missing = new TreeSet<>();
        for (JobTech skill : in.jobSkills()) {
            if (!resumeSkillsLower.contains(skill.getSkill().toLowerCase(Locale.ROOT))) {
                missing.add(skill.getSkill());
            }
        }

        return new Result(totalScore, subscores, List.copyOf(missing), warnings);
    }

    /** 100 when the JD states none at this level — nothing to fall short of. Otherwise the plain fraction
     *  found: unlike the fit scorer, an ATS keyword match doesn't care about proficiency, only presence. */
    private static double skillCoverage(List<JobTech> skills, Set<String> resumeSkillsLower) {
        if (skills.isEmpty()) {
            return 100.0;
        }
        long found = skills.stream().filter(s -> resumeSkillsLower.contains(s.getSkill().toLowerCase(Locale.ROOT)))
                .count();
        return (found * 100.0) / skills.size();
    }

    /** Fraction of the JD title's significant words that appear literally in the resume text — the same
     *  literal-keyword-matching an ATS does, not semantic similarity. */
    private static double titleAlignment(String jobTitle, String resumeText) {
        if (jobTitle == null || jobTitle.isBlank()) {
            return 100.0;
        }
        List<String> titleWords = tokenize(jobTitle).stream()
                .filter(w -> w.length() >= 3 && !TITLE_STOPWORDS.contains(w))
                .distinct().toList();
        if (titleWords.isEmpty()) {
            return 100.0;
        }
        Set<String> resumeWords = Set.copyOf(tokenize(resumeText));
        long found = titleWords.stream().filter(resumeWords::contains).count();
        return (found * 100.0) / titleWords.size();
    }

    private static double experienceMatch(Short minYoe, Integer resumeYoe) {
        if (minYoe == null || resumeYoe == null) {
            return 100.0;
        }
        double gap = minYoe - resumeYoe;
        return gap <= 0 ? 100.0 : Math.max(0.0, 100.0 - gap * 25.0);
    }

    private static double parseability(Input in, List<String> warnings) {
        double score = 100.0;
        String text = in.resumeRawText() == null ? "" : in.resumeRawText();
        if (text.strip().length() < 200) {
            score -= 50;
            warnings.add("Extracted resume text is very short; the file may not have parsed correctly");
        }
        if (in.resumeBullets().isEmpty()) {
            score -= 20;
            warnings.add("No bullet points detected");
        }
        if (in.resumeSections().size() < 2) {
            score -= 30;
            warnings.add("Few section headings detected; a multi-column or image-based layout confuses ATS parsers");
        }
        return Math.max(0.0, score);
    }

    private static double sectionCompleteness(Map<String, String> sections) {
        long present = CANONICAL_SECTIONS.stream().filter(sections::containsKey).count();
        return (present * 100.0) / CANONICAL_SECTIONS.size();
    }

    private static double formattingHygiene(Input in, List<String> warnings) {
        double score = 100.0;
        if (in.resumeBullets().isEmpty()) {
            score -= 30;
            warnings.add("Use standard bullet characters (•, -, *) consistently for each role's responsibilities");
        }
        if (!in.resumeSections().containsKey("Contact")) {
            score -= 30;
            warnings.add("No contact email detected");
        }
        boolean hasLongUnbrokenLine = in.resumeRawText() != null
                && in.resumeRawText().lines().anyMatch(line -> line.length() > 300 && !line.contains(" "));
        if (hasLongUnbrokenLine) {
            score -= 20;
            warnings.add("Very long unbroken text runs detected; may indicate a table or multi-column layout");
        }
        return Math.max(0.0, score);
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        var m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            tokens.add(m.group());
        }
        return tokens;
    }

    private static double round(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}

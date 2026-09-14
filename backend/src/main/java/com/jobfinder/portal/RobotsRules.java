package com.jobfinder.portal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Minimal robots.txt evaluation: the group for our agent token if present, else {@code *}; the longest matching
 * Allow/Disallow prefix wins; {@code *} wildcards and a trailing {@code $} are honoured. A missing or unreadable
 * robots.txt allows everything, as the standard specifies.
 */
final class RobotsRules {

    private record Rule(String pattern, boolean allow) {
    }

    static final RobotsRules ALLOW_ALL = new RobotsRules(List.of());

    private final List<Rule> rules;

    private RobotsRules(List<Rule> rules) {
        this.rules = rules;
    }

    static RobotsRules parse(String robotsTxt, String agentToken) {
        String agent = agentToken.toLowerCase(Locale.ROOT);
        List<Rule> specific = new ArrayList<>();
        List<Rule> wildcard = new ArrayList<>();
        List<String> groupAgents = new ArrayList<>();
        boolean lastWasAgent = false;

        for (String rawLine : robotsTxt.split("\\R")) {
            String line = rawLine.replaceFirst("#.*", "").strip();
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String field = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).strip();
            switch (field) {
                case "user-agent" -> {
                    if (!lastWasAgent) {
                        groupAgents.clear();
                    }
                    groupAgents.add(value.toLowerCase(Locale.ROOT));
                    lastWasAgent = true;
                }
                case "allow", "disallow" -> {
                    lastWasAgent = false;
                    if (value.isEmpty()) {
                        continue; // "Disallow:" with no path allows everything
                    }
                    Rule rule = new Rule(value, field.equals("allow"));
                    if (groupAgents.stream().anyMatch(a -> !a.equals("*") && agent.contains(a))) {
                        specific.add(rule);
                    } else if (groupAgents.contains("*")) {
                        wildcard.add(rule);
                    }
                }
                default -> lastWasAgent = false;
            }
        }
        return new RobotsRules(specific.isEmpty() ? wildcard : specific);
    }

    boolean allows(String pathAndQuery) {
        Rule best = null;
        for (Rule rule : rules) {
            if (matches(rule.pattern(), pathAndQuery)
                    && (best == null || rule.pattern().length() > best.pattern().length()
                    || (rule.pattern().length() == best.pattern().length() && rule.allow()))) {
                best = rule;
            }
        }
        return best == null || best.allow();
    }

    private static boolean matches(String pattern, String path) {
        boolean anchored = pattern.endsWith("$");
        String body = anchored ? pattern.substring(0, pattern.length() - 1) : pattern;
        StringBuilder regex = new StringBuilder("^");
        for (String part : body.split("\\*", -1)) {
            if (regex.length() > 1) {
                regex.append(".*");
            }
            regex.append(java.util.regex.Pattern.quote(part));
        }
        regex.append(anchored ? "$" : ".*");
        return path.matches(regex.toString());
    }
}

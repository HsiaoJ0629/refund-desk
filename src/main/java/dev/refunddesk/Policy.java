package dev.refunddesk;

import java.util.LinkedHashMap;
import java.util.Map;

/** The policy text, split into clauses on "## ID" headings. */
class Policy {

    private static final int MIN_QUOTE_LENGTH = 20;

    private final String text;
    private final Map<String, String> clauses = new LinkedHashMap<>();

    Policy(String markdown) {
        text = markdown;
        String[] sections = markdown.split("(?m)^## ");
        for (int i = 1; i < sections.length; i++) {
            String[] idAndBody = sections[i].split("\\R", 2);
            clauses.put(idAndBody[0].strip(), normalise(idAndBody[1]));
        }
    }

    String text() {
        return text;
    }

    /** The clause body with whitespace normalised, or null if there is no such clause. */
    String clause(String id) {
        return clauses.get(id);
    }

    /**
     * Grounding check: a model can misquote or invent a source, so a citation counts only if its words
     * really are in the named clause.
     */
    boolean contains(String clauseId, String quote) {
        String clause = clauses.get(clauseId);
        String wanted = normalise(quote);
        return clause != null && wanted.length() >= MIN_QUOTE_LENGTH && clause.contains(wanted);
    }

    private static String normalise(String s) {
        return s.replaceAll("(?U)\\s+", " ").strip();
    }
}

package com.kevinpalaquibay.rankedtracker.commentary;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guardrail run on every model reply before anyone sees it. A reply is rejected (and the template
 * fallback is used instead) when it:
 * <ul>
 *   <li>is empty or longer than {@code maxChars},</li>
 *   <li>contains a number that is not in the facts (the model inventing stats),</li>
 *   <li>would ping a whole Discord server ({@code @everyone}, {@code @here}).</li>
 * </ul>
 * Small counting words like "top 3" or "final 2" are allowed without appearing in the facts.
 */
public final class GroundingCheck {

    public record Verdict(boolean ok, String reason) {
        static Verdict pass() {
            return new Verdict(true, "ok");
        }

        static Verdict fail(String reason) {
            return new Verdict(false, reason);
        }
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Set<BigDecimal> FREE = Set.of(
            BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.valueOf(2), BigDecimal.valueOf(3));

    private final int maxChars;

    public GroundingCheck(int maxChars) {
        this.maxChars = maxChars;
    }

    public Verdict check(String reply, Facts facts) {
        if (reply == null || reply.isBlank()) {
            return Verdict.fail("empty reply");
        }
        if (reply.length() > maxChars) {
            return Verdict.fail("reply longer than " + maxChars + " characters");
        }
        String lower = reply.toLowerCase(Locale.ROOT);
        if (lower.contains("@everyone") || lower.contains("@here")) {
            return Verdict.fail("mass mention");
        }
        Set<BigDecimal> allowed = numbers(facts.render());
        allowed.addAll(FREE);
        for (BigDecimal n : numbers(reply)) {
            if (!allowed.contains(n)) {
                return Verdict.fail("number not in facts: " + n.toPlainString());
            }
        }
        return Verdict.pass();
    }

    static Set<BigDecimal> numbers(String text) {
        Set<BigDecimal> out = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            out.add(new BigDecimal(m.group()).stripTrailingZeros());
        }
        return out;
    }
}

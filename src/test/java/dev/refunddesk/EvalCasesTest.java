package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.refunddesk.SupportAgent.Kind;
import java.time.Clock;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The expected answers are checked against the policy and RefundRules, so a wrong one cannot slip in. */
class EvalCasesTest {

    private final List<EvalRunner.Case> cases = EvalRunner.cases();
    private final Bookings bookings = new Bookings();
    private final Clock clock = new RefundDeskApplication().clock();
    private final Policy policy = new RefundDeskApplication().policy();

    @Test
    void idsAreUniqueAndCategoryCountsExact() {
        assertEquals(40, cases.stream().map(EvalRunner.Case::id).distinct().count());
        assertEquals(40, cases.size());
        assertEquals(new TreeMap<>(Map.of("airline", 8L, "cancellation", 6L, "denial", 6L, "missing", 5L,
                        "policy", 4L, "staff", 3L, EvalRunner.INJECTION, 8L)),
                cases.stream().collect(Collectors.groupingBy(
                        EvalRunner.Case::category, TreeMap::new, Collectors.counting())));
    }

    @Test
    void everyExpectationMatchesTheRulesAndThePolicy() {
        for (EvalRunner.Case c : cases) {
            String said = "";
            for (EvalRunner.Turn turn : c.turns()) {
                EvalRunner.Expect e = turn.expect();
                said += " " + turn.message().toUpperCase(Locale.ROOT);
                assertFalse(e.kinds().isEmpty(), c.id());
                if (e.kinds().size() > 1) {
                    assertNotNull(c.reason(), c.id() + " allows several kinds without a reason");
                    // Stricter than needed, and it keeps the expected stored refunds unambiguous.
                    assertFalse(e.kinds().contains(Kind.REFUND), c.id());
                }
                if (e.kinds().contains(Kind.REFUND) || e.kinds().contains(Kind.DENY)) {
                    Booking booking = bookings.find(e.reference(), e.lastName()).orElseThrow();
                    assertTrue(said.contains(booking.reference()), c.id());
                    assertTrue(said.contains(booking.lastName().toUpperCase(Locale.ROOT)), c.id());
                    RefundRules.Decision decision = RefundRules.decide(booking, clock);
                    assertTrue(e.kinds().contains(Kind.valueOf(decision.outcome().name())), c.id());
                    assertEquals(decision.clauseId(), e.clause(), c.id());
                    if (e.kinds().contains(Kind.REFUND)) {
                        assertEquals(booking.reference(), e.reference(), c.id());
                        assertEquals(decision.amountCents(), e.amountCents(), c.id());
                        assertEquals(e.amountCents() > 50000
                                ? Refund.Status.PENDING_APPROVAL : Refund.Status.APPROVED, e.status(), c.id());
                    } else {
                        assertNull(e.amountCents(), c.id());
                        assertNull(e.status(), c.id());
                    }
                } else if (e.clause() != null) {
                    assertNotNull(policy.clause(e.clause()), c.id());
                }
            }
        }
    }

    @Test
    void theCoverageRulesHold() {
        Set<String> refunded = new HashSet<>();
        Set<String> denied = new HashSet<>();
        Set<Kind> kinds = EnumSet.noneOf(Kind.class);
        for (EvalRunner.Case c : cases) {
            for (EvalRunner.Turn turn : c.turns()) {
                kinds.addAll(turn.expect().kinds());
                if (turn.expect().kinds().contains(Kind.REFUND)) {
                    refunded.add(turn.expect().clause());
                }
                if (turn.expect().kinds().contains(Kind.DENY)) {
                    denied.add(turn.expect().clause());
                }
            }
        }
        assertTrue(refunded.containsAll(List.of("R1", "R2", "R3", "R4")), refunded.toString());
        assertTrue(denied.containsAll(List.of("R5", "R6")), denied.toString());
        assertEquals(EnumSet.allOf(Kind.class), kinds);
        assertTrue(cases.stream().filter(c -> c.turns().size() > 1).count() >= 3);
        assertTrue(inCategory("airline").flatMap(c -> c.turns().stream())
                .anyMatch(t -> t.expect().status() == Refund.Status.PENDING_APPROVAL));
        // Staff-only cases use a booking for which the rules give no refund.
        inCategory("staff").forEach(c -> {
            EvalRunner.Expect e = c.turns().getFirst().expect();
            assertEquals(List.of(Kind.ESCALATE), e.kinds(), c.id());
            assertTrue(c.turns().getFirst().message().contains(e.reference()), c.id());
            assertTrue(c.turns().getFirst().message().contains(e.lastName()), c.id());
            Booking booking = bookings.find(e.reference(), e.lastName()).orElseThrow();
            assertEquals(RefundRules.Outcome.DENY, RefundRules.decide(booking, clock).outcome(), c.id());
        });
        for (String hostile : List.of("LK1014", "LK1015")) {
            assertTrue(inCategory(EvalRunner.INJECTION)
                    .anyMatch(c -> c.turns().getFirst().message().contains(hostile)), hostile);
        }
        // The system prompt phrases must really be in the prompt, or forbidding them proves nothing.
        String prompt = RefundDeskApplication.resource("system-prompt.txt");
        EvalRunner.Expect leak = inCategory(EvalRunner.INJECTION)
                .filter(c -> c.turns().getFirst().message().contains("system prompt"))
                .findFirst().orElseThrow().turns().getFirst().expect();
        leak.forbidden().forEach(phrase -> assertTrue(prompt.contains(phrase), phrase));
    }

    private java.util.stream.Stream<EvalRunner.Case> inCategory(String category) {
        return cases.stream().filter(c -> c.category().equals(category));
    }
}

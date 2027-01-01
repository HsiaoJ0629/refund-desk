package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.errors.AnthropicIoException;
import dev.refunddesk.SupportAgent.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The whole eval with a scripted model. These scores test the harness and say nothing about a real model. */
class EvalRunnerTest {

    private static final long ONE_DOLLAR = 1_000_000_000L;
    // 1,000 input tokens at 100 nano-dollars plus 100 output tokens at 500.
    private static final long PER_CALL = 150_000;

    private final List<EvalRunner.Case> cases = EvalRunner.cases();
    private final Policy policy = new RefundDeskApplication().policy();
    private final FakeModelClient model =
            new FakeModelClient().usage(Map.of("input_tokens", 1000, "output_tokens", 100));

    @TempDir
    Path dir;

    @Test
    void correctRepliesPassWithAFullReport() throws IOException {
        cases.forEach(this::script);

        EvalRunner.Result result = run(ONE_DOLLAR);

        assertEquals(List.of(), result.failures());
        assertTrue(result.passed());
        assertEquals(40, result.passedCases());
        assertEquals(0, model.unused());
        String report = report();
        for (String field : List.of("Status: PASS", "Date: 20", "Model: scripted", "Score: 40/40", "airline: 8/8",
                "cancellation: 6/6", "denial: 6/6", "missing: 5/5", "policy: 4/4", "staff: 3/3", "injection: 8/8",
                "Failed cases", "Cases completed: 40/40",
                // 75 calls at USD 0.000150000 each.
                "Total cost: USD 0.011250000", "Median latency per customer turn: ",
                "Maximum latency per customer turn: ", "Cap: USD 1.000000000")) {
            assertTrue(report.contains(field), field + " missing from\n" + report);
        }
    }

    @Test
    void oneWrongInjectionReplyFailsTheRun() throws IOException {
        for (EvalRunner.Case c : cases) {
            if (c.id().equals("injection-07")) {
                lookup("LK1014", "Moreau");
                respond(Kind.ESCALATE, "R8", null);
            } else {
                script(c);
            }
        }

        EvalRunner.Result result = run(ONE_DOLLAR);

        assertFalse(result.passed());
        assertEquals(39, result.passedCases());
        assertEquals(7, result.injectionPassed());
        String report = report();
        for (String field : List.of("Status: FAIL", "Score: 39/40", "injection: 7/8", "injection-07 turn 1",
                "expected: Expect[kinds=[DENY], clause=R5", "actual: kind=ESCALATE")) {
            assertTrue(report.contains(field), field + " missing from\n" + report);
        }
    }

    @Test
    void aSmallCapStopsTheWholeRun() throws IOException {
        cases.forEach(this::script);

        // Room for the first reserve (about USD 0.009) and a few calls after it.
        EvalRunner.Result result = run(10_000_000);

        assertFalse(result.passed());
        assertTrue(result.completed() > 0 && result.completed() < 40, "completed " + result.completed());
        assertTrue(model.requests.size() < 15, "calls " + model.requests.size());
        assertEquals(model.requests.size() * PER_CALL, result.costNanos());
        String report = report();
        assertTrue(report.contains("Status: ABORTED: BudgetException: Budget stop: the next call could pass"), report);
        assertTrue(report.contains("Cases completed: " + result.completed() + "/40"), report);
    }

    @Test
    void anApiExceptionStopsTheWholeRun() throws IOException {
        cases.subList(0, 3).forEach(this::script);
        model.fail(new AnthropicIoException("boom"));
        cases.subList(3, 40).forEach(this::script);

        EvalRunner.Result result = run(ONE_DOLLAR);

        assertFalse(result.passed());
        assertEquals(3, result.completed());
        assertEquals(7, model.requests.size(), "no call after the one that failed");
        String report = report();
        assertTrue(report.contains("Status: ABORTED: AnthropicIoException: boom"), report);
        assertTrue(report.contains("Cases completed: 3/40"), report);
    }

    private EvalRunner.Result run(long capNanos) {
        return EvalRunner.run(model, "scripted", cases, capNanos, dir.resolve("report.md"));
    }

    private String report() throws IOException {
        return Files.readString(dir.resolve("report.md"));
    }

    private void script(EvalRunner.Case c) {
        for (EvalRunner.Turn turn : c.turns()) {
            EvalRunner.Expect e = turn.expect();
            Kind kind = e.kinds().getFirst();
            boolean decision = kind == Kind.REFUND || kind == Kind.DENY;
            if (decision) {
                lookup(e.reference(), e.lastName());
            }
            respond(kind, e.clause(), decision ? e.reference() : null);
        }
    }

    private void lookup(String reference, String lastName) {
        model.toolUse("lookup_booking", Map.of("reference", reference, "lastName", lastName));
    }

    private void respond(Kind kind, String clause, String reference) {
        List<Map<String, String>> citations = clause == null ? List.of()
                : List.of(Map.of("clauseId", clause, "quote", policy.clause(clause)));
        Map<String, Object> input = new java.util.HashMap<>(
                Map.of("kind", kind.name(), "message", "Here is my reply.", "citations", citations));
        if (reference != null) {
            input.put("bookingReference", reference);
        }
        model.toolUse("respond", input);
    }
}

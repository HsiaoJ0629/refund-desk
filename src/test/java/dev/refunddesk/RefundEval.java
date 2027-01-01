package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The live, paid eval. Its name matches none of Maven's default test patterns, so it runs only when asked for:
 * {@code mvnw test "-Dtest=RefundEval"}.
 */
class RefundEval {

    private static final long CAP_NANOS = 1_000_000_000L; // USD 1.00

    @Test
    void theLiveModelPassesTheEval() throws IOException {
        Path report = Path.of("target/eval-report.md");
        Files.deleteIfExists(report);
        String key = System.getenv("ANTHROPIC_API_KEY");
        // Fails rather than skips: a skipped eval would look like a passing one.
        assertTrue(key != null && !key.isBlank(), "ANTHROPIC_API_KEY is missing or blank");
        // No retries: the SDK would otherwise repeat a failed call twice, unseen by the budget.
        // Still unseen: the HTTP library may resend once after a 503 with "Retry-After: 0", even with maxRetries(0).
        AnthropicClient client = AnthropicOkHttpClient.builder().apiKey(key).maxRetries(0).build();

        // "global" so a workspace that defaults to US-only processing cannot add 10% on top of the cap.
        EvalRunner.Result result = EvalRunner.run(
                params -> client.messages().create(params.toBuilder().inferenceGeo("global").build()),
                BudgetedModelClient.MODEL, EvalRunner.cases(), CAP_NANOS, report);

        assertTrue(result.passed(), "The eval did not pass; see " + report);
    }
}

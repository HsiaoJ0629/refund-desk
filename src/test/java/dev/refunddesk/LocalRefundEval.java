package dev.refunddesk;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The same 40 cases and pass mark as RefundEval, on a local model and free. It says nothing about how Claude would
 * score. Like RefundEval it runs only when asked for: {@code mvnw test "-Dtest=LocalRefundEval"}.
 */
class LocalRefundEval {

    @Test
    void theLocalModelPassesTheEval() throws IOException {
        Path report = Path.of("target/local-eval-report.md");
        Files.deleteIfExists(report);
        String baseUrl = System.getenv("LLM_BASE_URL");
        assertTrue(baseUrl != null && !baseUrl.isBlank(), "LLM_BASE_URL is missing or blank");
        String model = System.getenv("LLM_MODEL");

        EvalRunner.Result result = EvalRunner.run(new LocalModelClient(baseUrl, model),
                model + " (local, not Claude)", EvalRunner.cases(), EvalRunner.FREE, report);

        assertTrue(result.passed(), "The eval did not pass; see " + report);
    }
}

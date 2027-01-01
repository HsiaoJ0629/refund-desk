package dev.refunddesk;

import static com.anthropic.core.ObjectMappers.jsonMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.anthropic.errors.AnthropicIoException;
import com.anthropic.models.messages.MessageCreateParams;
import dev.refunddesk.BudgetedModelClient.BudgetException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BudgetedModelClientTest {

    private static final long PLENTY = 1_000_000_000L;

    private final FakeModelClient model = new FakeModelClient().usage(usage(1000, 100));

    @Test
    void aReserveExactlyAtTheCapIsSent() throws Exception {
        MessageCreateParams params = params("hello", 16_000);
        model.text("ok");

        new BudgetedModelClient(model, reserve(params)).create(params);

        assertEquals(1, model.requests.size());
    }

    @Test
    void oneNanoDollarOverNeverReachesTheModelAndNothingSmallerFollows() throws Exception {
        MessageCreateParams params = params("hello", 16_000);
        BudgetedModelClient budget = new BudgetedModelClient(model, reserve(params) - 1);

        assertThrows(BudgetException.class, () -> budget.create(params));
        assertThrows(BudgetException.class, () -> budget.create(params("hi", 1)));

        assertEquals(0, model.requests.size());
        assertEquals(0, budget.spentNanos());
    }

    @Test
    void aThrowingCallKeepsTheFullReserve() throws Exception {
        MessageCreateParams params = params("hello", 16_000);
        model.fail(new AnthropicIoException("boom"));
        BudgetedModelClient budget = new BudgetedModelClient(model, PLENTY);

        assertThrows(AnthropicIoException.class, () -> budget.create(params));

        assertEquals(reserve(params), budget.spentNanos());
    }

    @Test
    void missingOrUnreadableUsageKeepsTheFullReserveAndStops() throws Exception {
        MessageCreateParams params = params("hello", 16_000);
        for (Map<String, Object> usage : java.util.Arrays.asList(null,
                Map.<String, Object>of("input_tokens", "lots", "output_tokens", 1),
                Map.<String, Object>of("input_tokens", 1))) {
            FakeModelClient fake = new FakeModelClient().usage(usage).text("ok").text("ok");
            BudgetedModelClient budget = new BudgetedModelClient(fake, PLENTY);

            assertThrows(BudgetException.class, () -> budget.create(params));
            assertThrows(BudgetException.class, () -> budget.create(params));

            assertEquals(reserve(params), budget.spentNanos());
            assertEquals(1, fake.requests.size());
        }
    }

    @Test
    void theReserveCountsBytesNotCharactersAndFollowsMaxTokens() {
        // Four two-byte letters are four bytes, at 100 nano-dollars each, more than four ASCII ones.
        assertEquals(400, reserved(params("\u00e9\u00e9\u00e9\u00e9", 16_000)) - reserved(params("eeee", 16_000)));
        // 1,000 fewer output tokens at 500 each; the number has the same width, so the body is the same size.
        assertEquals(500_000, reserved(params("hi", 16_000)) - reserved(params("hi", 15_000)));
    }

    @Test
    void theReserveIsReplacedByTheActualCost() {
        model.text("ok");
        BudgetedModelClient budget = new BudgetedModelClient(model, PLENTY);

        budget.create(params("hello", 16_000));

        assertEquals(1000 * 100 + 100 * 500, budget.spentNanos());
    }

    @Test
    void cacheTokensAreCharged() {
        model.usage(Map.of("input_tokens", 1000, "output_tokens", 100, "cache_creation_input_tokens", 300,
                "cache_read_input_tokens", 400, "cache_creation",
                Map.of("ephemeral_5m_input_tokens", 100, "ephemeral_1h_input_tokens", 200))).text("ok");
        model.usage(Map.of("input_tokens", 1000, "output_tokens", 100, "cache_creation_input_tokens", 300)).text("ok");
        BudgetedModelClient budget = new BudgetedModelClient(model, PLENTY);

        budget.create(params("hello", 16_000));
        assertEquals(150_000 + 400 * 10 + 100 * 125 + 200 * 200, budget.spentNanos());

        budget.create(params("hello", 16_000));
        assertEquals(206_500 + 150_000 + 300 * 200, budget.spentNanos());
    }

    @Test
    void cacheWritesMissingFromTheBreakdownAreChargedAtTheOneHourPrice() {
        // 300 written, of which the breakdown accounts for only 150.
        model.usage(Map.of("input_tokens", 1000, "output_tokens", 100, "cache_creation_input_tokens", 300,
                "cache_creation", Map.of("ephemeral_5m_input_tokens", 100, "ephemeral_1h_input_tokens", 50)))
                .text("ok");
        BudgetedModelClient budget = new BudgetedModelClient(model, PLENTY);

        budget.create(params("hello", 16_000));

        assertEquals(150_000 + 100 * 125 + 200 * 200, budget.spentNanos());
    }

    @Test
    void anotherModelAndAnOverLimitPromptAreRefused() {
        assertThrows(BudgetException.class, () -> new BudgetedModelClient(model, PLENTY)
                .create(params("hello", 16_000).toBuilder().model("claude-sonnet-5-6").build()));
        // The longest text still allowed leaves exactly 2,000 tokens of the 100,000 for what the API adds.
        int longest = 98_000 - (int) bytes(params("a", 16_000)) + 1;
        assertThrows(BudgetException.class, () -> new BudgetedModelClient(model, PLENTY)
                .create(params("a".repeat(longest + 1), 16_000)));
        assertEquals(0, model.requests.size());

        model.text("ok");
        new BudgetedModelClient(model, PLENTY).create(params("a".repeat(longest), 16_000));
        assertEquals(1, model.requests.size());
    }

    @Test
    void anActualCostAboveTheReserveIsRecordedAndStopsTheRun() {
        model.usage(usage(1000, 20_000)).text("ok").text("ok");
        BudgetedModelClient budget = new BudgetedModelClient(model, PLENTY);

        assertThrows(BudgetException.class, () -> budget.create(params("hello", 16_000)));
        assertThrows(BudgetException.class, () -> budget.create(params("hello", 16_000)));

        assertEquals(1000 * 100 + 20_000 * 500, budget.spentNanos());
        assertEquals(1, model.requests.size());
    }

    /** What is held for a call, read from a call that fails and so keeps it. */
    private static long reserved(MessageCreateParams params) {
        BudgetedModelClient budget = new BudgetedModelClient(
                new FakeModelClient().fail(new AnthropicIoException("boom")), PLENTY);
        assertThrows(AnthropicIoException.class, () -> budget.create(params));
        return budget.spentNanos();
    }

    private static long reserve(MessageCreateParams params) {
        return (bytes(params) + 2_000) * 100 + params.maxTokens() * 500;
    }

    private static long bytes(MessageCreateParams params) {
        try {
            return jsonMapper().writeValueAsString(params._body()).getBytes(StandardCharsets.UTF_8).length;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static MessageCreateParams params(String text, long maxTokens) {
        return MessageCreateParams.builder()
                .model("claude-haiku-5-5").maxTokens(maxTokens).addUserMessage(text).build();
    }

    private static Map<String, Object> usage(long input, long output) {
        return Map.of("input_tokens", input, "output_tokens", output);
    }
}

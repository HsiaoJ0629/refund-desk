package dev.refunddesk;

import static com.anthropic.core.ObjectMappers.jsonMapper;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.Usage;
import java.nio.charset.StandardCharsets;

/**
 * A spending cap around any model client. A call's cost is only known after it is paid for, so the worst case is
 * reserved first and the call is not made unless that still fits; the reserve is then replaced by the real cost.
 * Money here is integer nano-dollars (a thousand millionth of a US dollar).
 */
final class BudgetedModelClient implements ModelClient {

    static final String MODEL = "claude-haiku-5-5";
    static final String PRICE_SOURCE = "https://platform.claude.com/docs/en/about-claude/pricing";
    static final String PRICE_DATE = "2027-01-01";
    // Nano-dollars per token (USD per million tokens times 1,000), for prompts up to PROMPT_LIMIT tokens.
    static final long INPUT = 100;
    static final long OUTPUT = 500;
    static final long CACHE_WRITE_5M = 125;
    static final long CACHE_WRITE_1H = 200;
    static final long CACHE_READ = 10;
    // Longer prompts cost five times as much at every one of these prices.
    static final long PROMPT_LIMIT = 100_000;
    static final long LONG_PROMPT_FACTOR = 5;
    // Tokens the API adds to the request itself, such as its tool-use system prompt.
    static final long ADDED_TOKENS = 2_000;

    static final class BudgetException extends RuntimeException {
        BudgetException(String message) {
            super(message);
        }
    }

    private final ModelClient delegate;
    private final long capNanos;
    private long spentNanos;
    private String stopped;

    BudgetedModelClient(ModelClient delegate, long capNanos) {
        this.delegate = delegate;
        this.capNanos = capNanos;
    }

    long spentNanos() {
        return spentNanos;
    }

    @Override
    public synchronized Message create(MessageCreateParams params) {
        if (stopped != null) {
            throw new BudgetException("No further calls: " + stopped);
        }
        if (!MODEL.equals(params.model().asString())) {
            throw stop("no price is known for model " + params.model().asString());
        }
        // A token is at least one byte of text, so the byte count is an upper bound on the request's tokens.
        long inputTokens = bytes(params) + ADDED_TOKENS;
        if (inputTokens > PROMPT_LIMIT) {
            throw stop("the prompt may exceed " + PROMPT_LIMIT + " tokens, where prices rise");
        }
        // max_tokens is the most output the API can produce, and so the most it can charge for.
        long reserve = Math.addExact(inputTokens * INPUT, Math.multiplyExact(params.maxTokens(), OUTPUT));
        if (reserve > capNanos - spentNanos) {
            throw stop("the next call could pass the cap");
        }
        // Counted as spent before the call: if it throws, it may still have been billed.
        spentNanos += reserve;
        Message response = delegate.create(params);
        long cost;
        try {
            cost = cost(response.usage());
        } catch (RuntimeException e) {
            throw stop("usage is missing or unreadable (" + e.getMessage() + ")");
        }
        spentNanos = Math.addExact(spentNanos - reserve, cost);
        if (cost > reserve) {
            throw stop("a call cost more than was reserved for it");
        }
        return response;
    }

    private BudgetException stop(String reason) {
        stopped = reason;
        return new BudgetException("Budget stop: " + reason);
    }

    private static long cost(Usage usage) {
        long input = count(usage.inputTokens());
        long output = count(usage.outputTokens());
        long written = count(usage.cacheCreationInputTokens().orElse(0L));
        long read = count(usage.cacheReadInputTokens().orElse(0L));
        // Without a breakdown by lifetime, cache writes are charged at the dearer one-hour price.
        long oneHour = usage.cacheCreation().map(c -> count(c.ephemeral1hInputTokens())).orElse(written);
        long fiveMinutes = usage.cacheCreation().map(c -> count(c.ephemeral5mInputTokens())).orElse(0L);
        // If the breakdown does not cover the total, charge the rest at the dearer price too.
        oneHour = Math.max(oneHour, written - fiveMinutes);
        long inputCost = Math.addExact(Math.multiplyExact(input, INPUT), Math.multiplyExact(read, CACHE_READ));
        inputCost = Math.addExact(inputCost, Math.multiplyExact(fiveMinutes, CACHE_WRITE_5M));
        inputCost = Math.addExact(inputCost, Math.multiplyExact(oneHour, CACHE_WRITE_1H));
        long cost = Math.addExact(inputCost, Math.multiplyExact(output, OUTPUT));
        return input + written + read > PROMPT_LIMIT ? Math.multiplyExact(cost, LONG_PROMPT_FACTOR) : cost;
    }

    private static long count(long tokens) {
        if (tokens < 0) {
            throw new IllegalStateException("negative token count");
        }
        return tokens;
    }

    private static long bytes(MessageCreateParams params) {
        try {
            return jsonMapper().writeValueAsString(params._body()).getBytes(StandardCharsets.UTF_8).length;
        } catch (Exception e) {
            throw new IllegalStateException("cannot serialise the request", e);
        }
    }
}

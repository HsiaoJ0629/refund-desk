package dev.refunddesk;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.ThinkingConfigDisabled;

/**
 * Sends the same requests to another server that speaks Anthropic's Messages API, such as Ollama. Every check in
 * SupportAgent still applies, so a weaker model can fail to answer but cannot decide or approve a refund.
 */
class LocalModelClient implements ModelClient {

    private final AnthropicClient client;
    private final String model;

    LocalModelClient(String baseUrl, String model) {
        if (model == null || model.isBlank()) {
            throw new IllegalStateException("LLM_BASE_URL is set, so LLM_MODEL must be too, for example qwen3:8b");
        }
        this.model = model;
        // The SDK insists on a key. A fixed placeholder keeps a real Anthropic key from reaching this server.
        client = AnthropicOkHttpClient.builder().baseUrl(baseUrl).apiKey("not-needed").build();
    }

    @Override
    public Message create(MessageCreateParams params) {
        // Thinking is off because a small model on a home computer can spend minutes on it.
        return client.messages().create(params.toBuilder()
                .model(model)
                .thinking(ThinkingConfigDisabled.builder().build())
                .build());
    }
}

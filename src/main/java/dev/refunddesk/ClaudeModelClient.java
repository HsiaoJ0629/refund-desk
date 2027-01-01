package dev.refunddesk;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;

class ClaudeModelClient implements ModelClient {

    static class MissingKeyException extends RuntimeException {
        MissingKeyException() {
            super("Chat is unavailable: set the ANTHROPIC_API_KEY environment variable and restart.");
        }
    }

    private final AnthropicClient client;

    ClaudeModelClient(String apiKey) {
        // builder() plus an explicit key, not fromEnv(): fromEnv() can also pick up other sign-ins.
        client = apiKey == null || apiKey.isBlank() ? null : AnthropicOkHttpClient.builder().apiKey(apiKey).build();
    }

    @Override
    public Message create(MessageCreateParams params) {
        if (client == null) {
            throw new MissingKeyException();
        }
        return client.messages().create(params);
    }
}

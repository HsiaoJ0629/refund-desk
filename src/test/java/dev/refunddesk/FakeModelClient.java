package dev.refunddesk;

import static com.anthropic.core.ObjectMappers.jsonMapper;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Plays back scripted model replies and records every request. No key, no network. */
class FakeModelClient implements ModelClient {

    final List<MessageCreateParams> requests = new ArrayList<>();
    private final Deque<Supplier<Message>> script = new ArrayDeque<>();
    private int nextId;
    private Map<String, ?> usage;

    @Override
    public Message create(MessageCreateParams params) {
        requests.add(params);
        if (script.isEmpty()) {
            throw new AssertionError("The fake model was called more often than scripted");
        }
        return script.poll().get();
    }

    /** Token usage reported by replies scripted after this call; by default they report none. */
    FakeModelClient usage(Map<String, ?> usage) {
        this.usage = usage;
        return this;
    }

    int unused() {
        return script.size();
    }

    FakeModelClient toolUse(String name, Object input) {
        return reply("tool_use", Map.of(
                "type", "tool_use", "id", "toolu_" + (++nextId), "name", name, "input", input));
    }

    FakeModelClient text(String text) {
        return reply("end_turn", Map.of("type", "text", "text", text));
    }

    FakeModelClient reply(String stopReason, Map<String, ?>... blocks) {
        Map<String, Object> message = new HashMap<>(Map.of(
                "id", "msg_" + (++nextId), "type", "message", "role", "assistant", "model", "fake",
                "stop_reason", stopReason, "content", List.of(blocks)));
        if (usage != null) {
            message.put("usage", usage);
        }
        Message parsed = jsonMapper().convertValue(message, Message.class);
        script.add(() -> parsed);
        return this;
    }

    FakeModelClient fail(RuntimeException e) {
        script.add(() -> {
            throw e;
        });
        return this;
    }
}

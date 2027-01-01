package dev.refunddesk;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;

/** One model call, in the SDK's own types. An interface so tests can script the model. */
public interface ModelClient {

    Message create(MessageCreateParams params);
}

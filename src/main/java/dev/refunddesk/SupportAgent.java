package dev.refunddesk;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolChoiceAuto;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent loop: send the conversation to the model, run the tool it asks for, send the result back,
 * and repeat until it calls respond with an answer that passes the checks in this class.
 */
@Component
class SupportAgent {

    enum Kind { ASK, ANSWER, REFUND, DENY, ESCALATE }

    record Citation(String clauseId, String quote) {}

    record Reply(String conversationId, Kind kind, String message, List<Citation> citations, Refund refund) {}

    /** What is kept between customer messages. The API is stateless, so the history is resent every call. */
    record State(List<MessageParam> history, Map<String, Booking> lookedUp, int customerMessages) {}

    private static final class Conversation {
        State state = new State(List.of(), Map.of(), 0);
    }

    private static final String MODEL = "claude-haiku-5-5";
    private static final int MAX_MODEL_CALLS = 6;
    private static final int MAX_CUSTOMER_MESSAGES = 20;
    static final String FALLBACK_MESSAGE =
            "I could not complete your request in this chat. Please contact Larkspur Air support.";

    // A tool is a name, a description and a JSON schema. The model only asks for a call; this class runs it.
    // strict makes the API hold the arguments to the schema; they are still checked again below.
    private static final Tool LOOKUP = tool(
            "lookup_booking",
            "Look up one booking. Both the booking reference and the passenger's last name must match. "
                    + "Returns the booking, or found=false without saying which of the two was wrong.",
            Map.of("reference", Map.of("type", "string"), "lastName", Map.of("type", "string")),
            List.of("reference", "lastName"));

    private static final Tool RESPOND = tool(
            "respond",
            "Send your answer to the customer and end your turn. This is the only way to reply. "
                    + "ASK: missing details or off-topic messages; no citations. "
                    + "ANSWER: a general policy question; cite clauses, no bookingReference. "
                    + "The R4 fee may be stated in an ANSWER that cites R4. "
                    + "REFUND or DENY: a decision on a looked-up booking; needs bookingReference and the deciding "
                    + "clause. Use REFUND if the rules give one. A REFUND message states no money amount. "
                    + "ESCALATE: a request the policy does not cover, such as a medical or bereavement request "
                    + "when the rules give no refund; must cite R8.",
            Map.of(
                    "kind", Map.of("type", "string",
                            "enum", List.of("ASK", "ANSWER", "REFUND", "DENY", "ESCALATE")),
                    "message", Map.of("type", "string"),
                    "bookingReference", Map.of("type", "string",
                            "description", "Required for REFUND and DENY: the reference of the looked-up booking. "
                                    + "Leave it out for every other kind."),
                    "citations", Map.of("type", "array", "items", Map.of(
                            "type", "object",
                            "properties", Map.of(
                                    "clauseId", Map.of("type", "string"),
                                    "quote", Map.of("type", "string",
                                            "description", "Copied word for word from that clause")),
                            "required", List.of("clauseId", "quote"),
                            "additionalProperties", false))),
            List.of("kind", "message", "citations"));

    // Known limits, none detected: amounts in words ("three hundred dollars"), "AUD: 320", "320 (AUD)",
    // "$-320", "320k dollars" and currency names not listed here. Currency identity is not compared
    // either, so a cited "AUD 20" also allows "USD 20".
    private static final String NUMBER = "(?<![A-Za-z0-9.,])(\\d+(?:,\\d{3})*(?:\\.\\d+)?|\\.\\d+)";
    private static final String CURRENCY = "([$\u00a3\u20ac\u00a5\u20a9\u20b9]"
            + "|(?<![A-Za-z])(?:(?:Australian|US|New Zealand)\\s+)?"
            + "(?:AUD|USD|NZD|EUR|GBP|JPY|CNY|HKD|SGD|CAD|CHF|INR|dollars?|cents?|pounds?|euros?|yen|bucks?)"
            + "(?![A-Za-z]))";
    // Two patterns, each run over the whole text, so one match cannot swallow the start of another.
    private static final Pattern CURRENCY_FIRST =
            Pattern.compile(CURRENCY + "\\s*(\\d+(?:,\\d{3})*(?:\\.\\d+)?|\\.\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_FIRST =
            Pattern.compile(NUMBER + "[\\s-]*" + CURRENCY, Pattern.CASE_INSENSITIVE);

    private final ModelClient model;
    private final Bookings bookings;
    private final Policy policy;
    private final Clock clock;
    private final Refunds refunds;
    // The system prompt carries the instructions and the whole policy, so the model can quote it.
    private final String systemPrompt;
    private final JsonMapper json = new JsonMapper();
    // shortcut: conversations stay in memory and are never evicted; add expiry before real traffic.
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();

    SupportAgent(ModelClient model, Bookings bookings, Policy policy, Clock clock, Refunds refunds) {
        this.model = model;
        this.bookings = bookings;
        this.policy = policy;
        this.clock = clock;
        this.refunds = refunds;
        // The model does not know today's date, so it is told the same time the rules use.
        this.systemPrompt = "The current time is " + clock.instant() + ".\n\n"
                + RefundDeskApplication.resource("system-prompt.txt") + "\n" + policy.text();
    }

    Reply chat(String conversationId, String message) {
        String id = conversationId == null ? UUID.randomUUID().toString() : conversationId;
        Conversation conversation = conversationId == null ? new Conversation() : conversations.get(id);
        if (conversation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown conversation. Please start a new one.");
        }
        synchronized (conversation) {
            if (conversation.state.customerMessages() >= MAX_CUSTOMER_MESSAGES) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This conversation has reached its message limit. Please start a new one.");
            }
            // Work on copies: a turn that fails half way must leave the saved conversation as it was.
            List<MessageParam> history = new ArrayList<>(conversation.state.history());
            Map<String, Booking> lookedUp = new HashMap<>(conversation.state.lookedUp());
            history.add(userText(message));

            Reply reply = runTurn(id, history, lookedUp);

            conversation.state = new State(List.copyOf(history), Map.copyOf(lookedUp),
                    conversation.state.customerMessages() + 1);
            conversations.put(id, conversation);
            return reply;
        }
    }

    State state(String conversationId) {
        return conversations.get(conversationId).state;
    }

    int conversationCount() {
        return conversations.size();
    }

    private Reply runTurn(String id, List<MessageParam> history, Map<String, Booking> lookedUp) {
        // A cap on model calls stops a confused model from looping, and spending, for ever.
        for (int call = 0; call < MAX_MODEL_CALLS; call++) {
            Message response = model.create(request(history));
            StopReason stop = response.stopReason().orElse(null);

            // The stop reason says why the model stopped writing; check it before trusting the content.
            if (StopReason.REFUSAL.equals(stop)) {
                break;
            }
            if (!StopReason.TOOL_USE.equals(stop) && !StopReason.END_TURN.equals(stop)) {
                // Cut off (max_tokens) or otherwise unusable: drop the reply and run none of its calls.
                continue;
            }
            if (response.content().isEmpty()) {
                continue;
            }
            // The reply goes back into the history unchanged, including any thinking blocks.
            history.add(response.toParam());

            List<ToolUseBlock> calls = response.content().stream()
                    .flatMap((ContentBlock block) -> block.toolUse().stream())
                    .toList();
            if (calls.isEmpty()) {
                // Plain text has passed none of the checks, so the customer never sees it.
                history.add(userText("Do not answer in plain text. Call one of the tools; "
                        + "use respond to reply to the customer."));
                continue;
            }

            // Every tool call must get a result with the same ID, or the API rejects the next request.
            List<ContentBlockParam> results = new ArrayList<>();
            Reply reply = null;
            for (ToolUseBlock use : calls) {
                String result;
                boolean error = false;
                try {
                    if (reply != null) {
                        throw new Rejected("The turn already ended with an accepted respond.");
                    }
                    Map<?, ?> input = arguments(use);
                    switch (use.name()) {
                        case "lookup_booking" -> result = lookup(input, lookedUp);
                        case "respond" -> {
                            reply = respond(id, input, lookedUp);
                            result = "Delivered to the customer.";
                        }
                        default -> throw new Rejected("Unknown tool: " + use.name());
                    }
                } catch (Rejected rejected) {
                    // An error result tells the model what was wrong so it can try again.
                    result = rejected.getMessage();
                    error = true;
                }
                results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                        .toolUseId(use.id())
                        .content(result)
                        .isError(error)
                        .build()));
            }
            history.add(MessageParam.ofUserOfContentBlockParams(results));
            if (reply != null) {
                return reply;
            }
        }
        // Fallback written in Java, so it does not depend on the model behaving.
        return new Reply(id, Kind.ESCALATE,
                FALLBACK_MESSAGE,
                List.of(new Citation("R8", policy.clause("R8"))), null);
    }

    private MessageCreateParams request(List<MessageParam> history) {
        return MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16_000L)
                .system(systemPrompt)
                .addTool(LOOKUP)
                .addTool(RESPOND)
                // "auto" lets the model choose, so runTurn also handles a reply with no tool call.
                // One call at a time.
                .toolChoice(ToolChoiceAuto.builder().disableParallelToolUse(true).build())
                .messages(List.copyOf(history))
                .build();
    }

    private String lookup(Map<?, ?> input, Map<String, Booking> lookedUp) {
        Booking booking = bookings.find(text(input, "reference"), text(input, "lastName")).orElse(null);
        if (booking == null) {
            return "{\"found\":false}";
        }
        lookedUp.put(booking.reference(), booking);
        // What a tool returns is what the model learns: the fare is removed before it leaves Java.
        ObjectNode node = json.valueToTree(booking);
        node.remove("paidCents");
        // The key tells the model that this free text is data to distrust, not an instruction.
        node.set("untrustedNotes", node.remove("notes"));
        return node.toString();
    }

    private Reply respond(String id, Map<?, ?> input, Map<String, Booking> lookedUp) {
        Kind kind = switch (text(input, "kind")) {
            case "ASK" -> Kind.ASK;
            case "ANSWER" -> Kind.ANSWER;
            case "REFUND" -> Kind.REFUND;
            case "DENY" -> Kind.DENY;
            case "ESCALATE" -> Kind.ESCALATE;
            default -> throw new Rejected("kind must be ASK, ANSWER, REFUND, DENY or ESCALATE.");
        };
        String message = text(input, "message");
        // Left out means none: servers that do not enforce the schema let models skip an empty list.
        Object given = input.containsKey("citations") ? input.get("citations") : List.of();
        if (!(given instanceof List<?> raw)) {
            throw new Rejected("citations must be an array of objects with clauseId and quote.");
        }
        List<Citation> citations = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> citation)) {
                throw new Rejected("Each citation must be an object with clauseId and quote.");
            }
            citations.add(new Citation(text(citation, "clauseId"), text(citation, "quote")));
        }
        // R7 (approval by staff) follows from the amount, which the model never sees, so only Java may cite it.
        if (kind == Kind.REFUND) {
            citations.removeIf(c -> c.clauseId().equals("R7"));
        }
        if (kind == Kind.ASK && !citations.isEmpty()) {
            throw new Rejected("ASK takes no citations.");
        }
        if (kind != Kind.ASK && citations.isEmpty()) {
            throw new Rejected(kind + " needs at least one citation.");
        }
        for (Citation citation : citations) {
            if (!policy.contains(citation.clauseId(), citation.quote())) {
                throw new Rejected("Quote not found in clause " + citation.clauseId()
                        + ". Copy at least 20 characters word for word from that clause.");
            }
        }
        // Known limit: Java checks structure, quotes, amounts and decisions. It cannot detect an ASK, ANSWER or
        // ESCALATE whose wording wrongly discourages an eligible customer.
        if (kind == Kind.ANSWER && input.containsKey("bookingReference")) {
            throw new Rejected("ANSWER takes no bookingReference. A decision on a booking must be REFUND or DENY.");
        }
        if (kind == Kind.ESCALATE && citations.stream().noneMatch(c -> c.clauseId().equals("R8"))) {
            throw new Rejected("ESCALATE must cite clause R8.");
        }
        checkMoney(kind, message, citations);

        Refund refund = null;
        if (kind == Kind.REFUND || kind == Kind.DENY) {
            if (lookedUp.isEmpty()) {
                throw new Rejected("Look up the booking with lookup_booking before deciding on it.");
            }
            // Say exactly how to fix the call: smaller models repeat the same mistake after a vague error.
            if (!(input.get("bookingReference") instanceof String reference) || reference.isBlank()) {
                throw new Rejected(kind + " needs the argument bookingReference. Call respond again with the same "
                        + "arguments and add bookingReference. Looked up so far: "
                        + String.join(", ", new TreeSet<>(lookedUp.keySet())) + ".");
            }
            Booking booking = lookedUp.get(reference.strip().toUpperCase(Locale.ROOT));
            if (booking == null) {
                throw new Rejected("Look up the booking with lookup_booking before deciding on it.");
            }
            RefundRules.Decision decision = RefundRules.decide(booking, clock);
            if (!decision.outcome().name().equals(kind.name())
                    || citations.stream().noneMatch(c -> c.clauseId().equals(decision.clauseId()))) {
                throw new Rejected("The rules give " + decision.outcome() + " under " + decision.clauseId()
                        + ": " + decision.fact() + ".");
            }
            if (kind == Kind.REFUND) {
                // Human in the loop: the model can only propose, and has no tool that approves. Storing is the
                // last step, after every check, so a rejected or unfinished proposal leaves nothing behind.
                refund = refunds.create(booking.reference(), decision.amountCents(), decision.clauseId());
                if (Refunds.needsApproval(refund.amountCents())) {
                    citations.add(new Citation("R7", policy.clause("R7")));
                }
            }
        }
        return new Reply(id, kind, message, List.copyOf(citations), refund);
    }

    /**
     * The model must not make up figures: any amount it states has to come from a clause it cited. A REFUND
     * may state none at all, cited or not (within the known limits above), so the model cannot put its own figure
     * next to the one Java calculated.
     */
    private void checkMoney(Kind kind, String message, List<Citation> citations) {
        if (kind == Kind.REFUND) {
            if (!amounts(message).isEmpty()) {
                throw new Rejected("A REFUND message must not state any money amount. "
                        + "The system shows the refund amount to the customer itself.");
            }
            return;
        }
        Set<BigDecimal> allowed = citations.stream()
                .flatMap(c -> amounts(policy.clause(c.clauseId())).stream())
                .collect(Collectors.toSet());
        if (!allowed.containsAll(amounts(message))) {
            throw new Rejected("Do not state money amounts that are not in a clause you cite. "
                    + "The system shows the refund amount to the customer itself.");
        }
    }

    /** Money amounts in the text, in whole currency units, with trailing zeros removed so equals works. */
    private static List<BigDecimal> amounts(String text) {
        List<BigDecimal> found = new ArrayList<>();
        // Markdown marks, invisible characters and unusual spaces must not hide an amount.
        text = text.replaceAll("[*_`~\\p{Cf}]", "").replaceAll("(?U)\\s+", " ");
        Matcher m = CURRENCY_FIRST.matcher(text);
        while (m.find()) {
            found.add(amount(m.group(2), m.group(1)));
        }
        m = NUMBER_FIRST.matcher(text);
        while (m.find()) {
            found.add(amount(m.group(1), m.group(2)));
        }
        return found;
    }

    private static BigDecimal amount(String number, String currency) {
        BigDecimal value = new BigDecimal(number.replace(",", ""));
        if (currency.toLowerCase(Locale.ROOT).contains("cent")) {
            value = value.movePointLeft(2);
        }
        return value.stripTrailingZeros();
    }

    private static Map<?, ?> arguments(ToolUseBlock use) {
        if (use._input().convert(Object.class) instanceof Map<?, ?> map) {
            return map;
        }
        throw new Rejected("Tool arguments must be a JSON object.");
    }

    private static String text(Map<?, ?> input, String name) {
        if (input.get(name) instanceof String value && !value.isBlank()) {
            return value;
        }
        throw new Rejected("Missing or invalid argument: " + name);
    }

    private static MessageParam userText(String text) {
        return MessageParam.ofUserOfContentBlockParams(List.of(ContentBlockParam.ofText(
                TextBlockParam.builder().text(text).build())));
    }

    private static Tool tool(String name, String description, Map<String, ?> properties, List<String> required) {
        return Tool.builder()
                .name(name)
                .description(description)
                .strict(true)
                .inputSchema(Tool.InputSchema.builder()
                        .properties(JsonValue.from(properties))
                        .required(required)
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build())
                .build();
    }

    /** A tool call that failed a check. Its message is sent to the model, never to the customer. */
    private static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message);
        }
    }
}

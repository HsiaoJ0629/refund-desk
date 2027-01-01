package dev.refunddesk;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * At most one refund per booking, across all conversations. Every method is synchronized, and none calls
 * out to the agent or the model, so this lock can safely be taken while a conversation is locked.
 */
@Component
class Refunds {

    private static final long AUTO_APPROVE_LIMIT_CENTS = 50_000;

    // shortcut: kept in memory, so a restart loses every refund and decision; use a database before real use.
    private final Map<String, Refund> byBooking = new LinkedHashMap<>();

    static boolean needsApproval(long amountCents) {
        return amountCents > AUTO_APPROVE_LIMIT_CENTS;
    }

    /** A booking that already has a refund keeps it unchanged, even a rejected one. */
    synchronized Refund create(String bookingReference, long amountCents, String clauseId) {
        return byBooking.computeIfAbsent(bookingReference, reference -> new Refund(
                UUID.randomUUID().toString(), reference, amountCents, clauseId,
                needsApproval(amountCents) ? Refund.Status.PENDING_APPROVAL : Refund.Status.APPROVED));
    }

    /** In creation order. */
    synchronized List<Refund> all() {
        return List.copyOf(byBooking.values());
    }

    synchronized Refund decide(String id, boolean approve) {
        Refund refund = byBooking.values().stream()
                .filter(r -> r.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown refund."));
        if (refund.status() != Refund.Status.PENDING_APPROVAL) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This refund does not need a decision.");
        }
        Refund decided = new Refund(refund.id(), refund.bookingReference(), refund.amountCents(), refund.clauseId(),
                approve ? Refund.Status.APPROVED : Refund.Status.REJECTED);
        byBooking.put(decided.bookingReference(), decided);
        return decided;
    }
}

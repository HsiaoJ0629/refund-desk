package dev.refunddesk;

record Refund(String id, String bookingReference, long amountCents, String clauseId, Status status) {

    enum Status { APPROVED, PENDING_APPROVAL, REJECTED }
}

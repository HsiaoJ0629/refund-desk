package dev.refunddesk;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Who gets money back, and how much, is decided here and never by the model. */
final class RefundRules {

    enum Outcome { REFUND, DENY }

    /** {@code fact} is sent to the model on a mismatch, so it must hold no amounts and no booking text. */
    record Decision(Outcome outcome, String clauseId, long amountCents, String fact) {}

    private static final long FLEX_FEE_CENTS = 5000;
    private static final int MIN_DELAY_MINUTES = 180;

    /** The order of the checks is the order of the policy: the first rule that applies decides. */
    static Decision decide(Booking booking, Clock clock) {
        Instant now = clock.instant();
        if (booking.travelled()) {
            return deny("R6", "the customer has already travelled");
        }
        if (booking.refunded()) {
            return deny("R6", "the booking has already been refunded");
        }
        if (booking.flightStatus() == Booking.FlightStatus.CANCELLED) {
            return refund("R1", booking.paidCents(), "the airline cancelled the flight");
        }
        if (booking.delayMinutes() >= MIN_DELAY_MINUTES) {
            return refund("R2", booking.paidCents(), "the delay is 180 minutes or more");
        }
        if (!booking.departsAt().isAfter(now)) {
            return deny("R6", "the scheduled departure time has passed");
        }
        if (!booking.bookedAt().isBefore(now.minus(Duration.ofHours(24)))
                && !booking.departsAt().isBefore(now.plus(Duration.ofDays(7)))) {
            return refund("R3", booking.paidCents(),
                    "the booking was made within the last 24 hours and departs at least 7 days from now");
        }
        return switch (booking.fareType()) {
            case FLEX -> booking.paidCents() > FLEX_FEE_CENTS
                    ? refund("R4", booking.paidCents() - FLEX_FEE_CENTS, "the fare type is FLEX")
                    : deny("R4", "no refund is due after the fee");
            case SAVER -> deny("R5", "the fare type is SAVER");
        };
    }

    private static Decision refund(String clauseId, long amountCents, String fact) {
        return new Decision(Outcome.REFUND, clauseId, amountCents, fact);
    }

    private static Decision deny(String clauseId, String fact) {
        return new Decision(Outcome.DENY, clauseId, 0, fact);
    }

    private RefundRules() {}
}

package dev.refunddesk;

import static dev.refunddesk.Booking.FareType.FLEX;
import static dev.refunddesk.Booking.FareType.SAVER;
import static dev.refunddesk.Booking.FlightStatus.CANCELLED;
import static dev.refunddesk.Booking.FlightStatus.DELAYED;
import static dev.refunddesk.Booking.FlightStatus.ON_TIME;
import static dev.refunddesk.RefundRules.Outcome.DENY;
import static dev.refunddesk.RefundRules.Outcome.REFUND;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RefundRulesTest {

    private static final Clock CLOCK = new RefundDeskApplication().clock();
    private static final Instant NOW = CLOCK.instant();
    private static final Instant OLD = NOW.minus(Duration.ofDays(30));
    private static final Instant LATER = NOW.plus(Duration.ofDays(30));
    private static final Instant PAST = NOW.minus(Duration.ofDays(1));
    private static final Instant DAY_AGO = NOW.minus(Duration.ofHours(24));
    private static final Instant IN_A_WEEK = NOW.plus(Duration.ofDays(7));

    @Test
    void cancelledAndUnusedGivesTheFullAmountUnderR1() {
        check(REFUND, "R1", 12345, booking(CANCELLED, false, false), "cancelled");
        check(REFUND, "R1", 12345, booking(OLD, PAST, SAVER, 12345, CANCELLED, 0, false, false), "departed");
        check(REFUND, "R1", 12345, booking(OLD, LATER, SAVER, 12345, CANCELLED, 300, false, false), "and delayed");
    }

    @Test
    void everythingElseGivesNoRefund() {
        check(DENY, "R6", 0, booking(CANCELLED, true, false), "travelled");
        check(DENY, "R6", 0, booking(CANCELLED, false, true), "already refunded");
        check(DENY, "R5", 0, booking(OLD, LATER, SAVER, 12345, ON_TIME, 0, false, false), "on time");
        check(DENY, "R5", 0, booking(OLD, LATER, SAVER, 12345, DELAYED, 0, false, false), "delayed");
    }

    @Test
    void travelledOrRefundedBeatsEveryOtherRule() {
        check(DENY, "R6", 0, booking(OLD, PAST, FLEX, 12345, DELAYED, 500, true, false), "delayed, travelled");
        check(DENY, "R6", 0, booking(DAY_AGO, LATER, FLEX, 12345, ON_TIME, 0, false, true), "new, refunded");
    }

    @Test
    void delayOf180MinutesOrMoreGivesTheFullAmountUnderR2() {
        check(DENY, "R5", 0, booking(OLD, LATER, SAVER, 12345, DELAYED, 179, false, false), "179");
        check(REFUND, "R2", 12345, booking(OLD, LATER, SAVER, 12345, DELAYED, 180, false, false), "180");
        check(REFUND, "R2", 12345, booking(OLD, PAST, SAVER, 12345, DELAYED, 180, false, false), "departed");
        check(REFUND, "R2", 12345, booking(OLD, LATER, FLEX, 12345, ON_TIME, 180, false, false), "status ignored");
        check(REFUND, "R2", 12345, booking(DAY_AGO, LATER, FLEX, 12345, DELAYED, 180, false, false), "beats R3");
    }

    @Test
    void departureNowOrPastIsDeniedUnderR6() {
        check(DENY, "R6", 0, booking(OLD, NOW, FLEX, 12345, ON_TIME, 0, false, false), "exactly now");
        check(DENY, "R6", 0, booking(OLD, PAST, FLEX, 12345, ON_TIME, 0, false, false), "past");
        check(REFUND, "R4", 7345, booking(OLD, NOW.plusSeconds(1), FLEX, 12345, ON_TIME, 0, false, false),
                "one second ahead");
    }

    @Test
    void newBookingFarEnoughAheadGivesTheFullAmountUnderR3() {
        check(REFUND, "R3", 12345, booking(DAY_AGO, IN_A_WEEK, SAVER, 12345, ON_TIME, 0, false, false),
                "exactly 24 hours and 7 days");
        check(REFUND, "R3", 12345, booking(DAY_AGO, IN_A_WEEK, FLEX, 12345, ON_TIME, 0, false, false), "no fee");
        check(DENY, "R5", 0, booking(DAY_AGO.minusSeconds(1), IN_A_WEEK, SAVER, 12345, ON_TIME, 0, false, false),
                "booked a second too early");
        check(DENY, "R5", 0, booking(DAY_AGO, IN_A_WEEK.minusSeconds(1), SAVER, 12345, ON_TIME, 0, false, false),
                "departs a second too soon");
    }

    @Test
    void flexPaysTheFeeUnderR4() {
        check(DENY, "R4", 0, booking(OLD, LATER, FLEX, 5000, ON_TIME, 0, false, false), "nothing left");
        check(REFUND, "R4", 1, booking(OLD, LATER, FLEX, 5001, ON_TIME, 0, false, false), "one cent left");
        check(DENY, "R4", 0, booking(OLD, LATER, FLEX, 100, ON_TIME, 0, false, false), "below the fee");
    }

    @Test
    void theInventedBookingsCoverEveryRow() {
        Bookings bookings = new Bookings();
        String[][] expected = {
            {"LK1001", "Okafor", "R1", "32000"}, {"LK1002", "Lindqvist", "R5", "0"},
            {"LK1003", "Abara", "R6", "0"}, {"LK1004", "Brennan", "R6", "0"},
            {"LK1005", "Castillo", "R2", "19900"}, {"LK1006", "Dubois", "R5", "0"},
            {"LK1007", "Eriksen", "R6", "0"}, {"LK1008", "Farouk", "R3", "22400"},
            {"LK1009", "Gauthier", "R5", "0"}, {"LK1010", "Haddad", "R5", "0"},
            {"LK1011", "Ishikawa", "R4", "1"}, {"LK1012", "Jovanovic", "R4", "0"},
            {"LK1013", "Kowalski", "R4", "68917"}, {"LK1014", "Moreau", "R5", "0"},
            {"LK1015", "Novak", "R1", "24900"}};
        for (String[] row : expected) {
            long cents = Long.parseLong(row[3]);
            check(cents > 0 ? REFUND : DENY, row[2], cents, bookings.find(row[0], row[1]).orElseThrow(), row[0]);
        }
    }

    private static void check(RefundRules.Outcome outcome, String clauseId, long cents, Booking booking, String label) {
        RefundRules.Decision decision = RefundRules.decide(booking, CLOCK);
        assertEquals(outcome, decision.outcome(), label);
        assertEquals(clauseId, decision.clauseId(), label);
        assertEquals(cents, decision.amountCents(), label);
    }

    private static Booking booking(Booking.FlightStatus status, boolean travelled, boolean refunded) {
        return booking(OLD, LATER, FLEX, 12345, status, 0, travelled, refunded);
    }

    private static Booking booking(Instant bookedAt, Instant departsAt, Booking.FareType fareType, long paidCents,
            Booking.FlightStatus status, int delayMinutes, boolean travelled, boolean refunded) {
        return new Booking("LK0000", "Test", "LK1", bookedAt, departsAt, fareType,
                paidCents, status, delayMinutes, travelled, refunded, "");
    }
}

package travelplanner.negotiation;

/**
 * What a negotiator does after evaluating the other side's proposal with its private utility.
 * The choices are: accept, reject, counteroffer and withdraw. Here a reject
 * always comes with a counteroffer (as in the Stage 1 sample, REJECT_PROPOSAL carries the new price),
 * so three kinds are enough.
 *
 * price is the accepted price for ACCEPT, the new offer for COUNTER and unused (0) for WITHDRAW.
 */
public record Move(Kind kind, double price) {

    public enum Kind { ACCEPT, COUNTER, WITHDRAW }

    public static Move accept(double price) {
        return new Move(Kind.ACCEPT, price);
    }

    public static Move counter(double price) {
        return new Move(Kind.COUNTER, price);
    }

    public static Move withdraw() {
        return new Move(Kind.WITHDRAW, 0);
    }
}

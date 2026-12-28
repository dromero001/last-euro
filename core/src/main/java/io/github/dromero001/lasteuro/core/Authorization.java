package io.github.dromero001.lasteuro.core;

import io.github.dromero001.lasteuro.core.RefusedException.Reason;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * A shop's question, "can this card pay this?", and everything that followed from the answer.
 *
 * @param held     what is still set aside for the shop
 * @param charged  what the shop has taken so far
 * @param refunded what the shop has given back
 */
public record Authorization(UUID id, UUID cardId, UUID accountId, Money amount, Money held, Money charged, Money refunded,
                            Status status, DeclineReason declineReason, Instant expiresAt) {

    public static final Duration HOLD = Duration.ofDays(7);

    public enum Status {
        /** The money is set aside and the shop may charge. */
        APPROVED,
        DECLINED,
        /** The shop has said it will charge no more. */
        FINISHED,
        /** The shop gave up what was left. */
        REVERSED,
        /** Seven days after the approval, what was not charged goes back to the customer. The shop may still turn up. */
        EXPIRED
    }

    /** What happened, and how the account is left. */
    public record Change(Authorization authorization, Account account) {
    }

    /** Answers the shop. The caller must keep anybody else from touching the account meanwhile. */
    public static Change decide(UUID id, Card card, Account account, Money amount, Money spentToday, Instant now) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A purchase must be for something");
        }
        DeclineReason no = card.frozen() ? DeclineReason.CARD_FROZEN
                : amount.isMoreThan(card.dailyLimit().minus(spentToday)) ? DeclineReason.DAILY_LIMIT
                : amount.isMoreThan(account.available()) ? DeclineReason.NOT_ENOUGH_MONEY
                : null;
        if (no != null) {
            return new Change(declined(id, card, amount, no), account);
        }
        return new Change(new Authorization(id, card.id(), account.id(), amount, amount, Money.ZERO, Money.ZERO,
                Status.APPROVED, null, now.plus(HOLD)), account.hold(amount));
    }

    public static Authorization declined(UUID id, Card card, Money amount, DeclineReason reason) {
        return new Authorization(id, card.id(), card.accountId(), amount, Money.ZERO, Money.ZERO, Money.ZERO, Status.DECLINED, reason, null);
    }

    /**
     * The shop takes its money, all at once or in parts. If the hold had expired it is still owed: the bank said yes and the
     * customer has the goods. The account pays even if that leaves it below zero.
     *
     * @param last the shop will charge no more, so what is left goes back to the customer
     */
    public Change charge(Account account, Money part, boolean last) {
        if (!part.isPositive()) {
            throw new IllegalArgumentException("A charge must be for something");
        }
        requireChargeable();
        if (charged.plus(part).isMoreThan(amount)) {
            throw new RefusedException(Reason.MORE_THAN_AUTHORIZED);
        }
        Money chargedNow = charged.plus(part);
        boolean finished = last || chargedNow.equals(amount);
        Money heldNow = status == Status.EXPIRED || finished ? Money.ZERO : held.minus(part);
        return new Change(with(heldNow, chargedNow, refunded, finished ? Status.FINISHED : status),
                account.release(held.minus(heldNow)).charge(part));
    }

    /** The shop will not charge what is left. What it has already taken stays taken. */
    public Change reverse(Account account) {
        if (status == Status.REVERSED) {
            return new Change(this, account);
        }
        requireChargeable();
        return new Change(with(Money.ZERO, charged, refunded, Status.REVERSED), account.release(held));
    }

    /** Gives the money back to the customer if the shop is out of time; otherwise changes nothing. */
    public Change expire(Account account, Instant now) {
        if (status != Status.APPROVED || now.isBefore(expiresAt)) {
            return new Change(this, account);
        }
        return new Change(with(Money.ZERO, charged, refunded, Status.EXPIRED), account.release(held));
    }

    public Change refund(Account account, Money part) {
        if (!part.isPositive()) {
            throw new IllegalArgumentException("A refund must be for something");
        }
        if (refunded.plus(part).isMoreThan(charged)) {
            throw new RefusedException(Reason.MORE_THAN_CHARGED);
        }
        return new Change(with(held, charged, refunded.plus(part), status), account.credit(part));
    }

    private void requireChargeable() {
        switch (status) {
            case DECLINED -> throw new RefusedException(Reason.NOT_APPROVED);
            case REVERSED -> throw new RefusedException(Reason.ALREADY_REVERSED);
            case FINISHED -> throw new RefusedException(Reason.ALREADY_FINISHED);
            case APPROVED, EXPIRED -> { }
        }
    }

    private Authorization with(Money held, Money charged, Money refunded, Status status) {
        return new Authorization(id, cardId, accountId, amount, held, charged, refunded, status, declineReason, expiresAt);
    }
}

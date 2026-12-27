package io.github.dromero001.lasteuro.core;

import java.util.UUID;

/**
 * @param balance what the customer has, by the ledger
 * @param held    the part of it promised to shops that have not charged yet
 */
public record Account(UUID id, Money balance, Money held) {

    public Account {
        if (held.cents() < 0) {
            throw new IllegalArgumentException("Account " + id + " would hold less than nothing");
        }
    }

    public Money available() {
        return balance.minus(held);
    }

    Account hold(Money amount) {
        return new Account(id, balance, held.plus(amount));
    }

    Account release(Money amount) {
        return new Account(id, balance, held.minus(amount));
    }

    Account charge(Money amount) {
        return new Account(id, balance.minus(amount), held);
    }

    Account credit(Money amount) {
        return new Account(id, balance.plus(amount), held);
    }
}

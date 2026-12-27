package io.github.dromero001.lasteuro.service;

import io.github.dromero001.lasteuro.core.Account;
import io.github.dromero001.lasteuro.core.Authorization;
import io.github.dromero001.lasteuro.core.Authorization.Change;
import io.github.dromero001.lasteuro.core.Card;
import io.github.dromero001.lasteuro.core.Money;
import io.github.dromero001.lasteuro.service.Books.Kind;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Everything that moves money. Each operation is one transaction that locks the account before reading anything it will decide
 * on, so two purchases on the same account happen one after the other. Every operation can be repeated: the second time
 * it changes nothing.
 */
@Service
public class CardPayments {

    private final Books books;
    private final TransactionTemplate transaction;
    private final Clock clock;

    CardPayments(Books books, TransactionTemplate transaction, Clock clock) {
        this.books = books;
        this.transaction = transaction;
        this.clock = clock;
    }

    public Authorization authorize(Purchase purchase) {
        return once(() -> {
            Account account = books.lock(books.card(purchase.cardId()).accountId());
            var before = books.authorization(purchase.id());
            if (before.isPresent()) {
                if (!books.isTheSame(purchase)) {
                    throw new ConflictException(purchase.id());
                }
                return before.get();
            }
            // read again now that the account is locked: the card may have been frozen while we queued
            Card card = books.card(purchase.cardId());
            Change change = Authorization.decide(purchase.id(), card, account, purchase.amount(),
                    books.spentToday(card.id()), clock.instant());
            books.add(change.authorization(), purchase.shop());
            books.save(change.account());
            return change.authorization();
        });
    }

    public Authorization charge(UUID chargeId, UUID authorizationId, Money amount, boolean last) {
        return movement(chargeId, authorizationId, Kind.CHARGE, Money.ZERO.minus(amount),
                (authorization, account) -> authorization.charge(account, amount, last));
    }

    public Authorization refund(UUID refundId, UUID authorizationId, Money amount) {
        return movement(refundId, authorizationId, Kind.REFUND, amount,
                (authorization, account) -> authorization.refund(account, amount));
    }

    public Authorization reverse(UUID authorizationId) {
        return change(authorizationId, Authorization::reverse);
    }

    Authorization expire(UUID authorizationId) {
        return change(authorizationId, (authorization, account) -> authorization.expire(account, clock.instant()));
    }

    public Authorization authorization(UUID id) {
        return books.authorization(id).orElseThrow(() -> new NotFoundException("authorization", id));
    }

    /** Once this returns, no purchase with the card is approved. */
    public void freeze(UUID cardId, boolean frozen) {
        transaction.executeWithoutResult(t -> {
            books.lock(books.card(cardId).accountId());
            books.freeze(cardId, frozen);
        });
    }

    public void open(String owner, Card card) {
        transaction.executeWithoutResult(t -> {
            books.open(card.accountId(), owner);
            books.add(card);
        });
    }

    void openIfMissing(String owner, Card card) {
        once(() -> {
            if (books.account(card.accountId()).isEmpty()) {
                books.open(card.accountId(), owner);
                books.add(card);
            }
            return card;
        });
    }

    Account account(UUID id) {
        return books.account(id).orElseThrow(() -> new NotFoundException("account", id));
    }

    public void deposit(UUID depositId, UUID accountId, Money amount) {
        once(() -> {
            Account account = books.lock(accountId);
            if (books.isNew(depositId, accountId, null, Kind.DEPOSIT, amount)) {
                books.book(depositId, accountId, null, Kind.DEPOSIT, amount);
                books.save(new Account(accountId, account.balance().plus(amount), account.held()));
            }
            return account;
        });
    }

    private interface Rule {
        Change apply(Authorization authorization, Account account);
    }

    private Authorization change(UUID authorizationId, Rule rule) {
        return transaction.execute(t -> {
            Account account = books.lock(authorization(authorizationId).accountId());
            return apply(rule, authorization(authorizationId), account);
        });
    }

    private Authorization movement(UUID id, UUID authorizationId, Kind kind, Money signed, Rule rule) {
        return once(() -> {
            Account account = books.lock(authorization(authorizationId).accountId());
            Authorization authorization = authorization(authorizationId);
            if (!books.isNew(id, account.id(), authorizationId, kind, signed)) {
                return authorization;
            }
            Authorization after = apply(rule, authorization, account);
            books.book(id, account.id(), authorizationId, kind, signed);
            return after;
        });
    }

    private Authorization apply(Rule rule, Authorization authorization, Account account) {
        Change change = rule.apply(authorization, account);
        books.save(change.authorization());
        books.save(change.account());
        return change.authorization();
    }

    /**
     * Two requests with one id normally meet at the account's lock. If they are for different accounts they do not, and the
     * database refuses the second. Trying again finds the first one in the books, and the answer is a conflict.
     */
    private <T> T once(Supplier<T> work) {
        try {
            return transaction.execute(t -> work.get());
        } catch (DuplicateKeyException e) {
            return transaction.execute(t -> work.get());
        }
    }
}

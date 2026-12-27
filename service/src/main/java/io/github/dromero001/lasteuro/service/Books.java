package io.github.dromero001.lasteuro.service;

import static io.github.dromero001.lasteuro.service.db.Tables.ACCOUNT;
import static io.github.dromero001.lasteuro.service.db.Tables.CARD;
import static io.github.dromero001.lasteuro.service.db.Tables.CARD_AUTHORIZATION;
import static io.github.dromero001.lasteuro.service.db.Tables.LEDGER_ENTRY;
import static org.jooq.impl.DSL.sum;

import io.github.dromero001.lasteuro.core.Account;
import io.github.dromero001.lasteuro.core.Authorization;
import io.github.dromero001.lasteuro.core.Card;
import io.github.dromero001.lasteuro.core.DeclineReason;
import io.github.dromero001.lasteuro.core.Money;
import io.github.dromero001.lasteuro.service.db.tables.records.AccountRecord;
import io.github.dromero001.lasteuro.service.db.tables.records.CardAuthorizationRecord;
import io.github.dromero001.lasteuro.service.db.tables.records.LedgerEntryRecord;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Reads and writes the books. Whoever changes an account must have locked it first, in the same transaction. */
@Repository
class Books {

    enum Kind { DEPOSIT, CHARGE, REFUND }

    private final DSLContext sql;
    private final Clock clock;

    Books(DSLContext sql, Clock clock) {
        this.sql = sql;
        this.clock = clock;
    }

    /** From here to the end of the transaction, nobody else can touch this account. Everybody else queues. */
    Account lock(UUID accountId) {
        return sql.selectFrom(ACCOUNT).where(ACCOUNT.ID.eq(accountId)).forUpdate().fetchOptional(Books::read)
                .orElseThrow(() -> new NotFoundException("account", accountId));
    }

    /** To look at, not to decide on: it may change right after. */
    Optional<Account> account(UUID accountId) {
        return sql.selectFrom(ACCOUNT).where(ACCOUNT.ID.eq(accountId)).fetchOptional(Books::read);
    }

    void save(Account account) {
        sql.update(ACCOUNT)
                .set(ACCOUNT.BALANCE, account.balance().cents())
                .set(ACCOUNT.HELD, account.held().cents())
                .where(ACCOUNT.ID.eq(account.id())).execute();
    }

    void open(UUID accountId, String owner) {
        sql.insertInto(ACCOUNT).set(ACCOUNT.ID, accountId).set(ACCOUNT.OWNER, owner)
                .set(ACCOUNT.BALANCE, 0L).set(ACCOUNT.HELD, 0L).execute();
    }

    Card card(UUID cardId) {
        return sql.selectFrom(CARD).where(CARD.ID.eq(cardId))
                .fetchOptional(r -> new Card(r.getId(), r.getAccountId(), r.getFrozen(), Money.ofCents(r.getDailyLimit())))
                .orElseThrow(() -> new NotFoundException("card", cardId));
    }

    void add(Card card) {
        sql.insertInto(CARD).set(CARD.ID, card.id()).set(CARD.ACCOUNT_ID, card.accountId())
                .set(CARD.FROZEN, card.frozen()).set(CARD.DAILY_LIMIT, card.dailyLimit().cents()).execute();
    }

    void freeze(UUID cardId, boolean frozen) {
        sql.update(CARD).set(CARD.FROZEN, frozen).where(CARD.ID.eq(cardId)).execute();
    }

    /** What the card has spent or promised today. Money that went back to the customer does not count. */
    Money spentToday(UUID cardId) {
        BigDecimal cents = sql.select(sum(CARD_AUTHORIZATION.HELD.plus(CARD_AUTHORIZATION.CHARGED))).from(CARD_AUTHORIZATION)
                .where(CARD_AUTHORIZATION.CARD_ID.eq(cardId)).and(CARD_AUTHORIZATION.DECIDED_ON.eq(LocalDate.now(clock)))
                .fetchSingle().value1();
        return cents == null ? Money.ZERO : Money.ofCents(cents.longValueExact());
    }

    Optional<Authorization> authorization(UUID id) {
        return sql.selectFrom(CARD_AUTHORIZATION).where(CARD_AUTHORIZATION.ID.eq(id)).fetchOptional(Books::read);
    }

    boolean isTheSame(Purchase purchase) {
        return sql.fetchExists(CARD_AUTHORIZATION, CARD_AUTHORIZATION.ID.eq(purchase.id())
                .and(CARD_AUTHORIZATION.CARD_ID.eq(purchase.cardId()))
                .and(CARD_AUTHORIZATION.AMOUNT.eq(purchase.amount().cents()))
                .and(CARD_AUTHORIZATION.SHOP.eq(purchase.shop())));
    }

    void add(Authorization a, String shop) {
        CardAuthorizationRecord r = sql.newRecord(CARD_AUTHORIZATION);
        r.setId(a.id());
        r.setCardId(a.cardId());
        r.setAccountId(a.accountId());
        r.setShop(shop);
        r.setAmount(a.amount().cents());
        r.setHeld(a.held().cents());
        r.setCharged(a.charged().cents());
        r.setRefunded(a.refunded().cents());
        r.setStatus(a.status().name());
        r.setDeclineReason(a.declineReason() == null ? null : a.declineReason().name());
        r.setDecidedAt(clock.instant().atOffset(ZoneOffset.UTC));
        r.setDecidedOn(LocalDate.now(clock));
        r.setExpiresAt(a.expiresAt() == null ? null : a.expiresAt().atOffset(ZoneOffset.UTC));
        r.insert();
    }

    void save(Authorization a) {
        sql.update(CARD_AUTHORIZATION)
                .set(CARD_AUTHORIZATION.HELD, a.held().cents())
                .set(CARD_AUTHORIZATION.CHARGED, a.charged().cents())
                .set(CARD_AUTHORIZATION.REFUNDED, a.refunded().cents())
                .set(CARD_AUTHORIZATION.STATUS, a.status().name())
                .where(CARD_AUTHORIZATION.ID.eq(a.id())).execute();
    }

    List<UUID> dueToExpire(Instant now, int atMost) {
        return sql.select(CARD_AUTHORIZATION.ID).from(CARD_AUTHORIZATION)
                .where(CARD_AUTHORIZATION.STATUS.eq(Authorization.Status.APPROVED.name()))
                .and(CARD_AUTHORIZATION.EXPIRES_AT.le(now.atOffset(ZoneOffset.UTC)))
                .orderBy(CARD_AUTHORIZATION.EXPIRES_AT).limit(atMost).fetch(CARD_AUTHORIZATION.ID);
    }

    /** False if this very movement is already in the books. */
    boolean isNew(UUID id, UUID accountId, UUID authorizationId, Kind kind, Money amount) {
        LedgerEntryRecord booked = sql.fetchOne(LEDGER_ENTRY, LEDGER_ENTRY.ID.eq(id));
        if (booked == null) {
            return true;
        }
        if (!booked.getAccountId().equals(accountId) || !Objects.equals(booked.getAuthorizationId(), authorizationId)
                || !booked.getKind().equals(kind.name()) || booked.getAmount() != amount.cents()) {
            throw new ConflictException(id);
        }
        return false;
    }

    void book(UUID id, UUID accountId, UUID authorizationId, Kind kind, Money amount) {
        sql.insertInto(LEDGER_ENTRY).set(LEDGER_ENTRY.ID, id).set(LEDGER_ENTRY.ACCOUNT_ID, accountId)
                .set(LEDGER_ENTRY.AUTHORIZATION_ID, authorizationId).set(LEDGER_ENTRY.KIND, kind.name())
                .set(LEDGER_ENTRY.AMOUNT, amount.cents())
                .set(LEDGER_ENTRY.BOOKED_AT, clock.instant().atOffset(ZoneOffset.UTC)).execute();
    }

    private static Account read(AccountRecord r) {
        return new Account(r.getId(), Money.ofCents(r.getBalance()), Money.ofCents(r.getHeld()));
    }

    private static Authorization read(CardAuthorizationRecord r) {
        return new Authorization(r.getId(), r.getCardId(), r.getAccountId(), Money.ofCents(r.getAmount()), Money.ofCents(r.getHeld()),
                Money.ofCents(r.getCharged()), Money.ofCents(r.getRefunded()), Authorization.Status.valueOf(r.getStatus()),
                r.getDeclineReason() == null ? null : DeclineReason.valueOf(r.getDeclineReason()),
                r.getExpiresAt() == null ? null : r.getExpiresAt().toInstant());
    }
}

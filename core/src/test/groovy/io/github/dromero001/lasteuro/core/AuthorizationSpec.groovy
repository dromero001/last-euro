package io.github.dromero001.lasteuro.core

import static io.github.dromero001.lasteuro.core.Authorization.Status.*
import static io.github.dromero001.lasteuro.core.DeclineReason.*
import static io.github.dromero001.lasteuro.core.RefusedException.Reason.*

import java.time.Duration
import java.time.Instant
import spock.lang.Specification

class AuthorizationSpec extends Specification {

    static final NOW = Instant.parse('2026-12-27T10:00:00Z')

    def "a purchase the customer can pay is approved and its money set aside"() {
        when:
        def change = decide(account(100_00), 30_00)

        then:
        change.authorization().status() == APPROVED
        change.account().balance() == eur(100_00)
        change.account().held() == eur(30_00)
        change.account().available() == eur(70_00)
    }

    def "with the last euro, the second purchase is declined"() {
        given:
        def first = decide(account(1_00), 1_00)

        when:
        def second = decide(first.account(), 1)

        then:
        first.authorization().status() == APPROVED
        second.authorization().status() == DECLINED
        second.authorization().declineReason() == NOT_ENOUGH_MONEY
        second.account() == first.account()
    }

    def "declined for #reason when frozen=#frozen, spent today=#spent, amount=#amount"() {
        when:
        def change = Authorization.decide(UUID.randomUUID(), card(frozen, 500_00), account(1_000_00), eur(amount), eur(spent), NOW)

        then:
        change.authorization().declineReason() == reason

        where:
        frozen | spent  | amount || reason
        true   | 0      | 1      || CARD_FROZEN
        false  | 0      | 500_01 || DAILY_LIMIT
        false  | 499_99 | 2      || DAILY_LIMIT
        false  | 499_99 | 1      || null
    }

    def "charging everything takes the money and leaves nothing held"() {
        given:
        def approved = decide(account(100_00), 30_00)

        when:
        def change = approved.authorization().charge(approved.account(), eur(30_00), false)

        then:
        change.authorization().status() == FINISHED
        change.account() == new Account(change.account().id(), eur(70_00), eur(0))
    }

    def "a shop that ships in two parcels charges twice, and the rest stays held in between"() {
        given:
        def approved = decide(account(100_00), 30_00)

        when:
        def one = approved.authorization().charge(approved.account(), eur(10_00), false)

        then:
        one.authorization().status() == APPROVED
        one.account().balance() == eur(90_00)
        one.account().held() == eur(20_00)

        when:
        def two = one.authorization().charge(one.account(), eur(15_00), true)

        then: 'the five euros it will not charge go back'
        two.authorization().status() == FINISHED
        two.account().balance() == eur(75_00)
        two.account().held() == eur(0)
    }

    def "a shop cannot charge more than was authorized, not even in parts"() {
        given:
        def approved = decide(account(100_00), 30_00)
        def one = approved.authorization().charge(approved.account(), eur(20_00), false)

        when:
        one.authorization().charge(one.account(), eur(10_01), false)

        then:
        def refused = thrown(RefusedException)
        refused.reason() == MORE_THAN_AUTHORIZED
    }

    def "a hold expires exactly when it is due, not before"() {
        given:
        def approved = decide(account(100_00), 30_00)

        expect: 'seven days, as we tell shops'
        approved.authorization().expiresAt() == Instant.parse('2027-01-03T10:00:00Z')
        approved.authorization().expire(approved.account(), NOW + Authorization.HOLD - Duration.ofNanos(1)).authorization().status() == APPROVED
        with(approved.authorization().expire(approved.account(), NOW + Authorization.HOLD)) {
            it.authorization().status() == EXPIRED
            it.account().held() == eur(0)
        }
    }

    def "the hold expires, the customer spends the money and then the shop charges: the account goes below zero"() {
        given:
        def approved = decide(account(30_00), 30_00)
        def expired = approved.authorization().expire(approved.account(), NOW + Authorization.HOLD)
        def spent = decide(expired.account(), 25_00)

        when:
        def late = expired.authorization().charge(spent.account(), eur(30_00), true)

        then:
        late.authorization().status() == FINISHED
        late.account().balance() == eur(0)
        late.account().held() == eur(25_00)
        late.account().available() == eur(-25_00)
    }

    def "a late charge in parts never touches what other purchases hold"() {
        given:
        def approved = decide(account(100_00), 30_00)
        def expired = approved.authorization().expire(approved.account(), NOW + Authorization.HOLD)
        def other = decide(expired.account(), 40_00)

        when:
        def part = expired.authorization().charge(other.account(), eur(10_00), false)

        then:
        part.authorization().status() == EXPIRED
        part.account().held() == eur(40_00)
        part.account().balance() == eur(90_00)
    }

    def "reversing gives back what is left, and doing it twice gives it back once"() {
        given:
        def approved = decide(account(100_00), 30_00)
        def part = approved.authorization().charge(approved.account(), eur(10_00), false)

        when:
        def once = part.authorization().reverse(part.account())
        def twice = once.authorization().reverse(once.account())

        then:
        once.account().balance() == eur(90_00)
        once.account().held() == eur(0)
        twice == once
    }

    def "nobody can charge an authorization that is #status"() {
        given:
        def authorization = new Authorization(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), eur(10), eur(0), eur(0), eur(0),
                status, null, NOW)

        when:
        authorization.charge(account(100), eur(1), false)

        then:
        def refused = thrown(RefusedException)
        refused.reason() == reason

        where:
        status   || reason
        DECLINED || NOT_APPROVED
        REVERSED || ALREADY_REVERSED
        FINISHED || ALREADY_FINISHED
    }

    def "a refund returns what was charged and no more"() {
        given:
        def approved = decide(account(100_00), 30_00)
        def charged = approved.authorization().charge(approved.account(), eur(30_00), true)

        when:
        def refund = charged.authorization().refund(charged.account(), eur(20_00))

        then:
        refund.account().balance() == eur(90_00)

        when:
        refund.authorization().refund(refund.account(), eur(10_01))

        then:
        def refused = thrown(RefusedException)
        refused.reason() == MORE_THAN_CHARGED
    }

    private static decide(Account account, long cents) {
        Authorization.decide(UUID.randomUUID(), card(false, 10_000_00), account, eur(cents), Money.ZERO, NOW)
    }

    private static Card card(boolean frozen, long limit) {
        new Card(UUID.randomUUID(), UUID.randomUUID(), frozen, eur(limit))
    }

    private static Account account(long cents) {
        new Account(UUID.randomUUID(), eur(cents), Money.ZERO)
    }

    private static Money eur(long cents) {
        Money.ofCents(cents)
    }
}

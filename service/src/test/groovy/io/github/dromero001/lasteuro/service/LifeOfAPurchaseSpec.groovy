package io.github.dromero001.lasteuro.service

import static io.github.dromero001.lasteuro.core.Authorization.Status.*
import static io.github.dromero001.lasteuro.core.DeclineReason.*

import java.time.Duration
import org.springframework.beans.factory.annotation.Autowired

class LifeOfAPurchaseSpec extends IntegrationSpec {

    @Autowired Expiry expiry

    def "the hold expires, the customer spends the money and then the shop charges"() {
        given:
        def card = customerWith(30_00)
        def hotel = payments.authorize(purchase(card, 30_00))

        when: 'nobody charges in a week'
        clock.advance(Duration.ofDays(7))
        expiry.run()

        then: 'the customer can spend it on something else'
        payments.authorization(hotel.id()).status() == EXPIRED
        payments.authorize(purchase(card, 25_00)).status() == APPROVED

        when: 'the hotel turns up'
        def late = payments.charge(UUID.randomUUID(), hotel.id(), eur(30_00), true)

        then: 'it is paid, and the account owes money'
        late.status() == FINISHED
        account(card) == [balance: 0L, held: 25_00L]
        theBooksBalance()

        and: 'and no other purchase goes through until it is settled'
        payments.authorize(purchase(card, 1)).declineReason() == NOT_ENOUGH_MONEY
    }

    def "the daily limit starts again at midnight in Madrid, not in Greenwich"() {
        given: 'it is 23:59 in Madrid'
        clock.now = java.time.Instant.parse('2027-01-10T22:59:00Z')
        def card = customerWith(1_000_00, 100_00)

        expect:
        payments.authorize(purchase(card, 100_00)).status() == APPROVED
        payments.authorize(purchase(card, 1)).declineReason() == DAILY_LIMIT

        when:
        clock.advance(Duration.ofMinutes(1))

        then:
        payments.authorize(purchase(card, 100_00)).status() == APPROVED
    }

    def "money that comes back does not count for the daily limit"() {
        given:
        def card = customerWith(1_000_00, 100_00)
        def first = payments.authorize(purchase(card, 100_00))

        when:
        payments.reverse(first.id())

        then:
        payments.authorize(purchase(card, 100_00)).status() == APPROVED
    }

    def "a frozen card buys nothing, but what it had already bought is still paid"() {
        given:
        def card = customerWith(100_00)
        def before = payments.authorize(purchase(card, 10_00))

        when:
        payments.freeze(card.id(), true)

        then:
        payments.authorize(purchase(card, 10_00)).declineReason() == CARD_FROZEN
        payments.charge(UUID.randomUUID(), before.id(), eur(10_00), true).status() == FINISHED
    }

    def "a declined purchase stays declined when the shop repeats it, even if there is money by then"() {
        given:
        def card = customerWith(1_00)
        def ask = purchase(card, 5_00)
        payments.authorize(ask)

        when:
        payments.deposit(UUID.randomUUID(), card.accountId(), eur(100_00))

        then:
        payments.authorize(ask).status() == DECLINED
    }

    def "an id cannot be used again for something else: #what"() {
        given:
        def card = customerWith(100_00)
        def ask = purchase(card, 5_00)
        def id = payments.authorize(ask).id()
        def charge = UUID.randomUUID()
        payments.charge(charge, id, eur(1_00), false)

        when:
        again(payments, card, id, charge)

        then:
        thrown(ConflictException)

        where:
        what                    | again
        'another amount'        | { p, c, i, ch -> p.authorize(purchase(c, 6_00, i)) }
        'a charge of other sum' | { p, c, i, ch -> p.charge(ch, i, eur(2_00), false) }
        'a refund'              | { p, c, i, ch -> p.refund(ch, i, eur(1_00)) }
    }
}

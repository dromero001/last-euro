package io.github.dromero001.lasteuro.service

import static io.github.dromero001.lasteuro.core.Authorization.Status.APPROVED

import io.github.dromero001.lasteuro.core.Card
import io.github.dromero001.lasteuro.core.RefusedException
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.beans.factory.annotation.Autowired
import spock.lang.Shared

/** Against three copies of the bank, as in Kubernetes: each has its own queue, and only the database is common to all. */
class ConcurrencySpec extends IntegrationSpec {

    @Autowired Books books
    @Shared turn = new AtomicInteger()

    private List copies

    def setup() { copies = (1..3).collect { new CardPayments(books, transaction, new AccountQueue(), clock) } }

    private CardPayments getBank() { copies[turn.incrementAndGet() % 3] }

    def "two hundred purchases of the last euro: one is approved"() {
        given:
        def card = customerWith(1_00)

        when:
        def answers = together((1..200).collect { def one = purchase(card, 1_00); { -> insist { bank.authorize(one) } } })

        then:
        answers.count { it.status() == APPROVED } == 1
        account(card) == [balance: 1_00L, held: 1_00L]
        theBooksBalance()
    }

    def "the same purchase sent fifty times at once is one purchase"() {
        given:
        def card = customerWith(100_00)
        def id = UUID.randomUUID()

        when:
        def answers = together((1..50).collect { { -> insist { bank.authorize(purchase(card, 10_00, id)) } } })

        then:
        answers.every { it.id() == id && it.status() == APPROVED }
        account(card).held == 10_00L
    }

    def "one id used at once for two customers: one gets it and the other a conflict"() {
        given:
        def cards = [customerWith(100_00), customerWith(100_00)]
        def id = UUID.randomUUID()

        when:
        def answers = together(cards.collect { card -> { ->
            try {
                bank.authorize(purchase(card, 10_00, id)).status().name()
            } catch (ConflictException ignored) {
                'CONFLICT'
            }
        } })

        then:
        answers.sort() == ['APPROVED', 'CONFLICT']
        cards.sum { account(it).held } == 10_00L
    }

    def "the same charge sent fifty times at once charges once"() {
        given:
        def card = customerWith(100_00)
        def id = bank.authorize(purchase(card, 30_00)).id()
        def chargeId = UUID.randomUUID()

        when:
        together((1..50).collect { { -> insist { bank.charge(chargeId, id, eur(10_00), false) } } })

        then:
        account(card) == [balance: 90_00L, held: 20_00L]
        theBooksBalance()
    }

    def "twenty cards of one account cannot spend more than there is"() {
        given:
        def first = customerWith(50_00)
        def cards = [first] + (1..19).collect {
            def card = new Card(UUID.randomUUID(), first.accountId(), false, eur(1_000_00))
            sql.execute('insert into card (id, account_id, frozen, daily_limit) values (?, ?, false, 100000)', card.id(), card.accountId())
            card
        }

        when:
        def answers = together((0..<200).collect { n -> def one = purchase(cards[n % 20], 1_00); { -> insist { bank.authorize(one) } } })

        then:
        answers.count { it.status() == APPROVED } == 50
        account(first).held == 50_00L
    }

    def "a storm of everything at once leaves the books balanced"() {
        given:
        def cards = (1..5).collect { customerWith(200_00) }

        when:
        together((1..600).collect { { ->
            def random = ThreadLocalRandom.current()
            def one = purchase(cards[random.nextInt(5)], random.nextLong(1, 20_00))
            def id = insist { bank.authorize(one) }.id()
            3.times {
                try {
                    int what = random.nextInt(4)
                    if (what == 0) {
                        insist { bank.reverse(id) }
                    } else if (what == 1) {
                        def refund = UUID.randomUUID()
                        def cents = random.nextLong(1, 5_00)
                        insist { bank.refund(refund, id, eur(cents)) }
                    } else {
                        def charge = UUID.randomUUID()
                        def cents = random.nextLong(1, 10_00)
                        def last = random.nextBoolean()
                        insist { bank.charge(charge, id, eur(cents), last) }
                    }
                } catch (RefusedException ignored) {
                    // a shop asking for what it may not have is part of the storm
                }
            }
        } })

        then:
        theBooksBalance()
        cards.every { account(it).balance >= account(it).held }
    }
}

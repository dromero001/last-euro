package io.github.dromero001.lasteuro.service

import static io.github.dromero001.lasteuro.core.Authorization.Status.*

import io.github.dromero001.lasteuro.core.Card
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import org.springframework.beans.factory.annotation.Autowired

/** Found by three independent reviews of the project (28/12/2026). */
class WhenThingsGoWrongSpec extends HttpIntegrationSpec {

    @Autowired Expiry expiry
    @Autowired Books books

    def "an account nobody can get into does not leave the others without service"() {
        given: 'a hundred shops insisting on one account that is locked'
        def stuck = customerWith(100_00)
        def others = (1..20).collect { customerWith(100_00) }
        buy(others[0]) // the first request of all is slow whatever happens
        def holding = holdTheAccountOf(stuck)
        def insisting = (1..100).collect { Thread.startVirtualThread { try { buy(stuck) } catch (Exception ignored) { } } }
        Thread.sleep(300)

        when:
        def answers = others.collect { card ->
            def start = System.nanoTime()
            def status = buy(card).status
            [status, (System.nanoTime() - start) / 1e9 < 1]
        }

        then:
        answers.every { it == [200, true] }

        cleanup:
        holding.release()
        insisting*.join()
    }

    def "whoever waits too long for an account is told to ask again, and then gets one answer"() {
        given:
        def card = customerWith(100_00)
        def ask = [id: UUID.randomUUID(), card: card.id(), cents: 10_00, shop: 'x']
        def holding = holdTheAccountOf(card)

        when:
        def start = System.nanoTime()
        def busy = post('/authorizations', ask)
        def seconds = (System.nanoTime() - start) / 1e9

        then:
        busy.status == 503
        busy.headers['retry-after'] == ['1']
        seconds < 4

        when:
        holding.release()

        then:
        post('/authorizations', ask).body.status == 'APPROVED'
        account(card).held == 10_00L

        cleanup:
        holding.release()
    }

    def "if PostgreSQL drops the connection in the middle, the shop is told to ask again"() {
        given:
        def card = customerWith(100_00)
        def holding = holdTheAccountOf(card)
        def answer = null
        def asking = Thread.startVirtualThread { answer = buy(card) }
        Thread.sleep(300)

        when: 'as when it stops'
        sql.fetch("select pg_terminate_backend(pid) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()")
        asking.join()

        then:
        answer.status == 503

        cleanup:
        holding.release()
    }

    def "a hold that cannot be given back today does not stop the others"() {
        given: 'the oldest one belongs to an account somebody has locked'
        def stuck = customerWith(30_00)
        payments.authorize(purchase(stuck, 30_00))
        clock.advance(Duration.ofSeconds(1))
        def others = (1..3).collect { customerWith(30_00) }
        others.each { payments.authorize(purchase(it, 30_00)) }
        clock.advance(Duration.ofDays(7))
        def holding = holdTheAccountOf(stuck)

        when:
        try { expiry.run() } catch (Exception ignored) { }

        then:
        others.every { account(it).held == 0L }

        when:
        holding.release()
        expiry.run()

        then:
        account(stuck).held == 0L

        cleanup:
        holding.release()
    }

    def "a shop that gives up before getting an answer can cancel, whichever arrives first"() {
        given:
        def card = customerWith(100_00)
        def id = UUID.randomUUID()

        when: 'the cancellation overtakes the purchase'
        def cancelled = post("/authorizations/$id/reversal", [:])
        def late = post('/authorizations', [id: id, card: card.id(), cents: 10_00, shop: 'x'])

        then:
        cancelled.status == 200
        cancelled.body.status == 'REVERSED'
        late.body.status == 'DECLINED'
        late.body.reason == 'REVERSED'
        account(card).held == 0L
    }

    def "a cancellation that arrives when the purchase is about to be saved waits for it"() {
        given: 'a bank that has decided to approve and has not finished: somebody asks it for the time just then'
        def card = customerWith(100_00)
        def one = purchase(card, 10_00)
        def deciding = new CountDownLatch(1)
        def goOn = new CountDownLatch(1)
        def slowClock = new Clock() {
            Instant instant() { deciding.countDown(); goOn.await(); clock.instant() }
            ZoneId getZone() { clock.zone }
            Clock withZone(ZoneId zone) { this }
        }
        def slowBank = new CardPayments(books, transaction, new AccountQueue(), slowClock)
        def buying = Thread.startVirtualThread { slowBank.authorize(one) }
        deciding.await()

        when:
        def cancelling = Thread.startVirtualThread { insist { payments.reverse(one.id()) } }
        Thread.sleep(300)
        goOn.countDown()
        [buying, cancelling]*.join()

        then:
        account(card).held == 0L
        theBooksBalance()
    }

    def "purchases and their cancellations, all at once, never leave money held"() {
        given:
        def card = customerWith(1_000_00)

        when:
        together((1..60).collectMany {
            def one = purchase(card, 1_00)
            [{ -> insist { payments.authorize(one) } }, { -> insist { payments.reverse(one.id()) } }]
        })

        then:
        account(card).held == 0L
        theBooksBalance()
    }

    def "repeating one purchase does not use up the card's attempts"() {
        given:
        def card = customerWith(100_00)
        def ask = [id: UUID.randomUUID(), card: card.id(), cents: 1_00, shop: 'x']

        expect:
        (1..40).every { post('/authorizations', ask).status == 200 }
        buy(card).status == 200
    }

    def "ten euros with ninety-nine are not ten cents"() {
        expect:
        post('/authorizations', [id: UUID.randomUUID(), card: customerWith(100_00).id(), cents: 10.99, shop: 'x']).status == 400
    }

    def "refunded money does not count for the daily limit"() {
        given:
        def card = customerWith(1_000_00, 100_00)
        def id = payments.authorize(purchase(card, 100_00)).id()
        payments.charge(UUID.randomUUID(), id, eur(100_00), true)

        when:
        payments.refund(UUID.randomUUID(), id, eur(100_00))

        then:
        payments.authorize(purchase(card, 100_00)).status() == APPROVED
    }

    def "the same charge cannot be the last one and not be it"() {
        given:
        def id = payments.authorize(purchase(customerWith(100_00), 30_00)).id()
        def charge = UUID.randomUUID()
        payments.charge(charge, id, eur(10_00), false)

        when:
        payments.charge(charge, id, eur(10_00), true)

        then:
        thrown(ConflictException)
    }

    private Map buy(Card card) { post('/authorizations', [id: UUID.randomUUID(), card: card.id(), cents: 1_00, shop: 'x']) }
}

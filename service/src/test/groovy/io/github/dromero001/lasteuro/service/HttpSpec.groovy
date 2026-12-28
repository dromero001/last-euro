package io.github.dromero001.lasteuro.service

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
class HttpSpec extends HttpIntegrationSpec {

    @Autowired MeterRegistry metrics

    def "a purchase, its charge and a refund"() {
        given:
        def card = customerWith(100_00)
        def id = UUID.randomUUID()

        when:
        def approved = post('/authorizations', [id: id, card: card.id(), cents: 30_00, shop: 'Bakery'])

        then:
        approved.status == 200
        approved.body == [id: id as String, status: 'APPROVED', reason: null, cents: 30_00, held: 30_00, charged: 0, refunded: 0]

        when:
        def charged = post("/authorizations/$id/charges", [id: UUID.randomUUID(), cents: 20_00, last: true])
        def refunded = post("/authorizations/$id/refunds", [id: UUID.randomUUID(), cents: 5_00])

        then:
        charged.body.status == 'FINISHED'
        refunded.body.refunded == 5_00
        account(card) == [balance: 85_00L, held: 0L]
    }

    def "#problem is answered with #status"() {
        given:
        def card = customerWith(100_00)
        def id = UUID.randomUUID()
        post('/authorizations', [id: id, card: card.id(), cents: 10_00, shop: 'Bakery'])

        expect:
        post(path(id), body(card, id)).status == status

        where:
        problem              | path                              | body                                                                       || status
        'no such card'       | { '/authorizations' }             | { c, i -> [id: UUID.randomUUID(), card: UUID.randomUUID(), cents: 1, shop: 'x'] } || 404
        'an amount of zero'  | { '/authorizations' }             | { c, i -> [id: UUID.randomUUID(), card: c.id(), cents: 0, shop: 'x'] }     || 400
        'no shop'            | { '/authorizations' }             | { c, i -> [id: UUID.randomUUID(), card: c.id(), cents: 1] }                || 400
        'an id used before'  | { '/authorizations' }             | { c, i -> [id: i, card: c.id(), cents: 99, shop: 'Bakery'] }               || 409
        'charging too much'  | { "/authorizations/$it/charges" } | { c, i -> [id: UUID.randomUUID(), cents: 10_01, last: true] }              || 422
    }

    def "the twenty-first attempt in a minute with one card is told to wait, and other cards are not"() {
        given:
        def card = customerWith(100_00)
        def other = customerWith(100_00)

        when:
        def answers = (1..21).collect { post('/authorizations', [id: UUID.randomUUID(), card: card.id(), cents: 1, shop: 'x']).status }

        then:
        answers == [200] * 20 + [429]
        post('/authorizations', [id: UUID.randomUUID(), card: other.id(), cents: 1, shop: 'x']).status == 200
    }

    def "without Redis the bank still answers, and quickly"() {
        given:
        def card = customerWith(100_00)
        def before = metrics.counter('attempts.not.counted').count()
        REDIS.dockerClient.pauseContainerCmd(REDIS.containerId).exec()

        when:
        def start = System.nanoTime()
        def answer = post('/authorizations', [id: UUID.randomUUID(), card: card.id(), cents: 1_00, shop: 'x'])
        def millis = (System.nanoTime() - start) / 1_000_000

        then:
        answer.body.status == 'APPROVED'
        millis < 1_000
        metrics.counter('attempts.not.counted').count() > before

        cleanup:
        REDIS.dockerClient.unpauseContainerCmd(REDIS.containerId).exec()
        Thread.sleep(1_100) // until the bank asks Redis again
    }
}

package io.github.dromero001.lasteuro.service

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.springframework.boot.test.web.server.LocalServerPort

class HttpSpec extends IntegrationSpec {

    @LocalServerPort int port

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
        REDIS.dockerClient.pauseContainerCmd(REDIS.containerId).exec()

        when:
        def start = System.nanoTime()
        def answer = post('/authorizations', [id: UUID.randomUUID(), card: card.id(), cents: 1_00, shop: 'x'])
        def millis = (System.nanoTime() - start) / 1_000_000

        then:
        answer.body.status == 'APPROVED'
        millis < 1_000

        cleanup:
        REDIS.dockerClient.unpauseContainerCmd(REDIS.containerId).exec()
    }

    private Map post(String path, Map body) {
        def request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header('Content-Type', 'application/json')
                .POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(body))).build()
        def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        [status: response.statusCode(), body: response.body() ? new JsonSlurper().parseText(response.body()) : null]
    }
}

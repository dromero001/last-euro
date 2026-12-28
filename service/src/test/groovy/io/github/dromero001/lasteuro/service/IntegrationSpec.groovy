package io.github.dromero001.lasteuro.service

import io.github.dromero001.lasteuro.core.Card
import io.github.dromero001.lasteuro.core.Money
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.jooq.DSLContext
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.dao.TransientDataAccessException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.CannotCreateTransactionException
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.containers.GenericContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import spock.lang.Specification

/** The whole service, on a real PostgreSQL and a real Redis. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
        'last-euro.expiry-every=1h',
        // a slow machine must not look like a Redis that is down
        'spring.data.redis.timeout=500ms'])
@Import(Time)
abstract class IntegrationSpec extends Specification {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer('postgres:19-alpine')
    static final GenericContainer REDIS = new GenericContainer('redis:8-alpine').withExposedPorts(6379)

    static {
        POSTGRES.start()
        REDIS.start()
    }

    /** A clock that only moves when told. */
    static class TestClock extends Clock {
        volatile Instant now = Instant.parse('2026-12-27T10:00:00Z')
        ZoneId zone = ZoneId.of('Europe/Madrid')
        Instant instant() { now }
        Clock withZone(ZoneId zone) { new TestClock(now: now, zone: zone) }
        void advance(Duration time) { now = now + time }
    }

    @TestConfiguration
    static class Time {
        @Bean
        @Primary
        TestClock testClock() { new TestClock() }
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add('spring.datasource.url') { POSTGRES.jdbcUrl }
        registry.add('spring.datasource.username') { POSTGRES.username }
        registry.add('spring.datasource.password') { POSTGRES.password }
        registry.add('spring.data.redis.host') { REDIS.host }
        registry.add('spring.data.redis.port') { REDIS.firstMappedPort }
    }

    @Autowired CardPayments payments
    @Autowired DSLContext sql
    @Autowired TransactionTemplate transaction
    @Autowired TestClock clock

    protected Card customerWith(long cents, long dailyLimit = 1_000_000_00) {
        def card = new Card(UUID.randomUUID(), UUID.randomUUID(), false, eur(dailyLimit))
        payments.open('Invented Customer', card)
        payments.deposit(UUID.randomUUID(), card.accountId(), eur(cents))
        card
    }

    protected static Purchase purchase(Card card, long cents, UUID id = UUID.randomUUID()) {
        new Purchase(id, card.id(), eur(cents), 'The Corner Shop')
    }

    protected static Money eur(long cents) { Money.ofCents(cents) }

    protected Map account(Card card) {
        def row = sql.fetchSingle('select balance, held from account where id = ?', card.accountId())
        [balance: row.get(0, Long), held: row.get(1, Long)]
    }

    /** Runs all of them at once, really at once: nobody starts until everybody is ready. */
    protected static List together(List<Closure> tasks) {
        def start = new CountDownLatch(1)
        def threads = Executors.newVirtualThreadPerTaskExecutor()
        try {
            def futures = tasks.collect { task -> threads.submit({ start.await(); task.call() } as Callable) }
            start.countDown()
            return futures.collect { it.get() }
        } finally {
            threads.close()
        }
    }

    /** Has the account of a customer locked, as another operation would, until it is told to let go. */
    protected Map holdTheAccountOf(Card card) {
        def held = new CountDownLatch(1)
        def letGo = new CountDownLatch(1)
        def done = Thread.startVirtualThread {
            transaction.executeWithoutResult {
                sql.fetch('select * from account where id = ? for update', card.accountId())
                held.countDown()
                letGo.await()
            }
        }
        held.await()
        [release: { -> letGo.countDown(); done.join() }]
    }

    /** What a shop does when told "too busy": asks again, with the same id. */
    protected static <T> T insist(Closure<T> ask) {
        for (int n = 0; n < 30; n++) {
            try {
                return ask.call()
            } catch (CannotCreateTransactionException | TransientDataAccessException ignored) {
                Thread.sleep(100)
            }
        }
        throw new AssertionError('Still too busy' as Object)
    }

    /** What must be true at any moment, whatever has happened. */
    protected void theBooksBalance() {
        assert sql.fetch('''
            select a.id from account a
            where a.balance <> (select coalesce(sum(e.amount), 0) from ledger_entry e where e.account_id = a.id)
               or a.held <> (select coalesce(sum(c.held), 0) from card_authorization c where c.account_id = a.id)''').isEmpty()
        assert sql.fetch('''
            select c.id from card_authorization c
            where c.charged <> (select coalesce(-sum(e.amount), 0) from ledger_entry e where e.authorization_id = c.id and e.kind = 'CHARGE')
               or c.refunded <> (select coalesce(sum(e.amount), 0) from ledger_entry e where e.authorization_id = c.id and e.kind = 'REFUND')''').isEmpty()
    }
}

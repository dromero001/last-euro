package io.github.dromero001.lasteuro.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Gives customers back the money no shop came for. Several copies can run at once: each hold is checked again once locked. */
@Component
class Expiry {

    private static final Logger LOG = LoggerFactory.getLogger(Expiry.class);
    private static final int BATCH = 200;

    private final Books books;
    private final CardPayments payments;
    private final Clock clock;
    private final Counter notExpired;

    Expiry(Books books, CardPayments payments, Clock clock, MeterRegistry metrics) {
        this.books = books;
        this.payments = payments;
        this.clock = clock;
        this.notExpired = metrics.counter("holds.not.expired");
    }

    @Scheduled(fixedDelayString = "${last-euro.expiry-every}", initialDelayString = "${last-euro.expiry-every}")
    void run() {
        List<UUID> due;
        int failed = 0;
        do {
            due = books.dueToExpire(clock.instant(), failed, BATCH);
            int before = failed;
            for (UUID id : due) {
                try {
                    payments.expire(id);
                } catch (RuntimeException e) { // one that cannot be done now must not keep the others waiting: it is tried again next time
                    failed++;
                    notExpired.increment();
                    LOG.warn("Hold {} has not been given back yet", id, e);
                }
            }
            if (due.size() > failed - before) {
                LOG.info("{} holds expired", due.size() - (failed - before));
            }
        } while (due.size() == BATCH);
    }
}

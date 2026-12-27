package io.github.dromero001.lasteuro.service;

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

    Expiry(Books books, CardPayments payments, Clock clock) {
        this.books = books;
        this.payments = payments;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${last-euro.expiry-every}", initialDelayString = "${last-euro.expiry-every}")
    void run() {
        List<UUID> due;
        do {
            due = books.dueToExpire(clock.instant(), BATCH);
            due.forEach(payments::expire);
            if (!due.isEmpty()) {
                LOG.info("{} holds expired", due.size());
            }
        } while (due.size() == BATCH);
    }
}

package io.github.dromero001.lasteuro.service;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Slows down whoever tries a card many times in a row, before they reach the database. It protects the service, not the money:
 * if Redis does not answer, the purchase goes on.
 */
@Component
class Attempts {

    private static final Logger LOG = LoggerFactory.getLogger(Attempts.class);

    /** Counting and setting the deadline go together, or a crash in between would leave a card blocked for ever. */
    private static final RedisScript<Long> COUNT = RedisScript.of("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;
    private final int perMinute;
    private final Counter notCounted;

    Attempts(StringRedisTemplate redis, Settings settings, MeterRegistry metrics) {
        this.redis = redis;
        this.perMinute = settings.attemptsPerMinute();
        this.notCounted = metrics.counter("attempts.not.counted");
    }

    boolean tooMany(UUID cardId) {
        try {
            Long attempts = redis.execute(COUNT, List.of("attempts:" + cardId), "60000");
            return attempts != null && attempts > perMinute;
        } catch (DataAccessException e) {
            notCounted.increment();
            LOG.debug("Attempts are not being counted", e);
            return false;
        }
    }

    @Configuration
    static class FailFast {

        /** By default commands wait for Redis to come back. A shop cannot. */
        @Bean
        LettuceClientOptionsBuilderCustomizer rejectWhenDisconnected() {
            return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
        }
    }
}

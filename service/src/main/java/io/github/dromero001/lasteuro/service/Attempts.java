package io.github.dromero001.lasteuro.service;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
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

    /**
     * Answers 1 if there have been too many. What it counts are purchases: the same one asked again is what we tell shops to do when they get no
     * answer. Counting and setting the deadline go together, or a crash in between would leave a card blocked for ever.
     */
    private static final RedisScript<Long> COUNT = RedisScript.of("""
            if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then return 0 end
            local n = redis.call('SCARD', KEYS[1])
            if n >= tonumber(ARGV[2]) then return 1 end
            redis.call('SADD', KEYS[1], ARGV[1])
            if n == 0 then redis.call('PEXPIRE', KEYS[1], ARGV[3]) end
            return 0
            """, Long.class);

    /** After a failure we do not ask Redis for a while: connecting to a machine that is not there is slow, and they would do it one by one. */
    private static final long REST_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final StringRedisTemplate redis;
    private final int perMinute;
    private final Counter notCounted;
    private final AtomicLong failedAt = new AtomicLong(System.nanoTime() - REST_NANOS);

    Attempts(StringRedisTemplate redis, Settings settings, MeterRegistry metrics) {
        this.redis = redis;
        this.perMinute = settings.attemptsPerMinute();
        this.notCounted = metrics.counter("attempts.not.counted");
    }

    boolean tooMany(UUID cardId, UUID purchaseId) {
        if (System.nanoTime() - failedAt.get() < REST_NANOS) {
            notCounted.increment();
            return false;
        }
        try {
            Long tooMany = redis.execute(COUNT, List.of("attempts:" + cardId), purchaseId.toString(), String.valueOf(perMinute), "60000");
            return tooMany != null && tooMany == 1;
        } catch (DataAccessException e) {
            failedAt.set(System.nanoTime());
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

package io.github.dromero001.lasteuro.service;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;

/**
 * Those who want the same account wait here, before they take a connection to the database. Otherwise ten shops insisting on one account
 * would take the ten connections there are, and nobody could buy with any other. It is not what protects the money: that is the lock
 * on the row, because there are more copies of this program.
 */
@Component
class AccountQueue {

    private static final long PATIENCE_MILLIS = 1500;

    /** Two accounts may share one, and then they wait for each other a little. No operation takes two. */
    private final ReentrantLock[] turns = IntStream.range(0, 4096).mapToObj(i -> new ReentrantLock(true)).toArray(ReentrantLock[]::new);

    <T> T inTurn(UUID accountId, Supplier<T> work) {
        ReentrantLock turn = turns[Math.floorMod(accountId.hashCode(), turns.length)];
        try {
            if (!turn.tryLock(PATIENCE_MILLIS, TimeUnit.MILLISECONDS)) {
                throw new CannotAcquireLockException("Too many are waiting for the account");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CannotAcquireLockException("Interrupted while waiting for the account", e);
        }
        try {
            return work.get();
        } finally {
            turn.unlock();
        }
    }
}

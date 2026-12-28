package io.github.dromero001.lasteuro.service;

import io.github.dromero001.lasteuro.core.Authorization;
import io.github.dromero001.lasteuro.core.Money;
import io.github.dromero001.lasteuro.core.RefusedException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CardPaymentsController {

    private static final long A_MILLION_EUROS = 100_000_000;

    record Ask(@NotNull UUID id, @NotNull UUID card, @Positive @Max(A_MILLION_EUROS) long cents, @NotBlank @Size(max = 100) String shop) {
    }

    record Charge(@NotNull UUID id, @Positive @Max(A_MILLION_EUROS) long cents, boolean last) {
    }

    record Refund(@NotNull UUID id, @Positive @Max(A_MILLION_EUROS) long cents) {
    }

    record Freeze(@NotNull Boolean frozen) {
    }

    record Answer(UUID id, String status, String reason, long cents, long held, long charged, long refunded) {

        static Answer of(Authorization a) {
            return new Answer(a.id(), a.status().name(), a.declineReason() == null ? null : a.declineReason().name(),
                    a.amount().cents(), a.held().cents(), a.charged().cents(), a.refunded().cents());
        }
    }

    private final CardPayments payments;
    private final Attempts attempts;
    private final MeterRegistry metrics;

    CardPaymentsController(CardPayments payments, Attempts attempts, MeterRegistry metrics) {
        this.payments = payments;
        this.attempts = attempts;
        this.metrics = metrics;
    }

    @PostMapping("/authorizations")
    Answer authorize(@Valid @RequestBody Ask ask) {
        Timer.Sample time = Timer.start(metrics);
        String result = "ERROR";
        try {
            if (attempts.tooMany(ask.card(), ask.id())) {
                result = "TOO_MANY_ATTEMPTS";
                throw new TooManyAttemptsException();
            }
            Authorization a = payments.authorize(new Purchase(ask.id(), ask.card(), Money.ofCents(ask.cents()), ask.shop()));
            result = a.declineReason() == null ? "APPROVED" : a.declineReason().name();
            return Answer.of(a);
        } finally {
            time.stop(metrics.timer("authorizations", "result", result));
        }
    }

    @GetMapping("/authorizations/{id}")
    Answer authorization(@PathVariable UUID id) {
        return Answer.of(payments.authorization(id));
    }

    @PostMapping("/authorizations/{id}/charges")
    Answer charge(@PathVariable UUID id, @Valid @RequestBody Charge charge) {
        return Answer.of(payments.charge(charge.id(), id, Money.ofCents(charge.cents()), charge.last()));
    }

    @PostMapping("/authorizations/{id}/refunds")
    Answer refund(@PathVariable UUID id, @Valid @RequestBody Refund refund) {
        return Answer.of(payments.refund(refund.id(), id, Money.ofCents(refund.cents())));
    }

    @PostMapping("/authorizations/{id}/reversal")
    Answer reverse(@PathVariable UUID id) {
        return payments.reverse(id).map(Answer::of).orElseGet(() -> new Answer(id, "REVERSED", null, 0, 0, 0, 0));
    }

    @PutMapping("/cards/{id}/frozen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void freeze(@PathVariable UUID id, @Valid @RequestBody Freeze freeze) {
        payments.freeze(id, freeze.frozen());
    }

    static final class TooManyAttemptsException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> tooMany(TooManyAttemptsException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "60")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many purchases with this card. Wait a minute"));
    }

    /**
     * Too busy, or the database went away in the middle and not even we know whether it was done. Either way the shop can ask again with the same
     * id: if it was done, it gets that answer.
     */
    @ExceptionHandler({CannotCreateTransactionException.class, TransactionSystemException.class, TransientDataAccessException.class,
            DataAccessResourceFailureException.class, RecoverableDataAccessException.class})
    ResponseEntity<ProblemDetail> tooBusy(Exception e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "1")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Too busy. Ask again with the same id"));
    }

    @ExceptionHandler
    ProblemDetail notFound(NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail conflict(ConflictException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail refused(RefusedException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "The authorization does not allow it");
        problem.setProperty("reason", e.reason().name());
        return problem;
    }
}

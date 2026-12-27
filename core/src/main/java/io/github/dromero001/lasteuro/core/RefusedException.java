package io.github.dromero001.lasteuro.core;

/** A shop asked for something its authorization does not allow. Nothing has changed. */
public final class RefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Reason {
        NOT_APPROVED,
        ALREADY_REVERSED,
        ALREADY_FINISHED,
        MORE_THAN_AUTHORIZED,
        MORE_THAN_CHARGED
    }

    private final Reason reason;

    public RefusedException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

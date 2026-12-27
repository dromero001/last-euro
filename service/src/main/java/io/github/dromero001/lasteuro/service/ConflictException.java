package io.github.dromero001.lasteuro.service;

import java.util.UUID;

/** An id that was already used for something else. */
public final class ConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ConflictException(UUID id) {
        super(id + " was already used for something different");
    }
}

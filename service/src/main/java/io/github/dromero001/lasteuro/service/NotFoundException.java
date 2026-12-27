package io.github.dromero001.lasteuro.service;

import java.util.UUID;

public final class NotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    NotFoundException(String what, UUID id) {
        super("There is no " + what + " " + id);
    }
}

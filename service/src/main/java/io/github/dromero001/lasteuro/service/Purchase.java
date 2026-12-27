package io.github.dromero001.lasteuro.service;

import io.github.dromero001.lasteuro.core.Money;
import java.util.UUID;

/** What a shop asks. The id is the shop's: asking again with the same one is the same purchase. */
public record Purchase(UUID id, UUID cardId, Money amount, String shop) {
}

package io.github.dromero001.lasteuro.core;

import java.util.UUID;

public record Card(UUID id, UUID accountId, boolean frozen, Money dailyLimit) {
}

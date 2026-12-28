package io.github.dromero001.lasteuro.core;

public enum DeclineReason {
    CARD_FROZEN,
    DAILY_LIMIT,
    NOT_ENOUGH_MONEY,
    /** The shop had cancelled it before it arrived. */
    REVERSED
}

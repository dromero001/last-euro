package io.github.dromero001.lasteuro.service;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param attemptsPerMinute how many times a minute one card may ask before it is told to wait */
@ConfigurationProperties("last-euro")
public record Settings(int attemptsPerMinute, ZoneId timeZone, Duration expiryEvery) {
}

package io.github.dromero001.lasteuro.service;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LastEuroApplication {

    public static void main(String[] args) {
        SpringApplication.run(LastEuroApplication.class, args);
    }

    @Bean
    Clock clock(Settings settings) {
        return Clock.system(settings.timeZone());
    }
}

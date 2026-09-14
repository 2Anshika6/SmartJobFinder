package com.jobfinder.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Drives the outbox relay. Also provides the TaskScheduler that Kafka retry topics use to delay redelivery. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

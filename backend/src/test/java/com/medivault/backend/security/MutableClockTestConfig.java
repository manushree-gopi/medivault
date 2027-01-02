package com.medivault.backend.security;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Opt-in test configuration providing a mutable UTC Clock bean solely to test classes that @Import it.
 */
@TestConfiguration
public class MutableClockTestConfig {

	@Bean
	@Primary
	public MutableClock testClock() {
		return new MutableClock(Instant.parse("2027-01-01T10:00:00Z"), ZoneOffset.UTC);
	}

	public static final class MutableClock extends Clock {

		private final AtomicReference<Instant> currentInstant;
		private final ZoneId zone;

		MutableClock(Instant initialInstant, ZoneId zone) {
			this.currentInstant = new AtomicReference<>(Objects.requireNonNull(initialInstant));
			this.zone = Objects.requireNonNull(zone);
		}

		@Override
		public ZoneId getZone() {
			return zone;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return new MutableClock(currentInstant.get(), zone);
		}

		@Override
		public Instant instant() {
			return currentInstant.get();
		}

		public void setInstant(Instant instant) {
			currentInstant.set(Objects.requireNonNull(instant));
		}

		public void advance(Duration duration) {
			currentInstant.updateAndGet(now -> now.plus(Objects.requireNonNull(duration)));
		}

	}

}

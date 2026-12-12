package com.themis.engine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.retry.annotation.EnableRetry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

@SpringBootApplication(exclude = { UserDetailsServiceAutoConfiguration.class })
@EnableCaching
@EnableRetry
public class ThemisEngineApplication {

	public static void main(String[] args) {
		SpringApplication.run(ThemisEngineApplication.class, args);
	}

	@Bean
	public RandomGenerator randomGenerator() {
		return new RandomGenerator() {
			@Override
			public long nextLong() {
				return ThreadLocalRandom.current().nextLong();
			}

			@Override
			public int nextInt(int origin, int bound) {
				return ThreadLocalRandom.current().nextInt(origin, bound);
			}
		};
	}
}

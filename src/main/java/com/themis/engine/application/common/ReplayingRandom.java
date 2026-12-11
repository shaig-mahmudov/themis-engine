package com.themis.engine.application.common;

import org.springframework.retry.RetryContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Deterministic {@link RandomGenerator} wrapper that records generated integers
 * in Spring Retry's {@link RetryContext} and replays the same sequence on retry.
 */
public final class ReplayingRandom implements RandomGenerator {

    private final RandomGenerator delegate;
    private final List<Integer> recorded;
    private int index = 0;

    public ReplayingRandom(RandomGenerator delegate, List<Integer> sharedRecorded) {
        this.delegate = Objects.requireNonNull(delegate, "RandomGenerator delegate cannot be null");
        this.recorded = Objects.requireNonNull(sharedRecorded, "Recorded rolls list cannot be null");
    }

    @SuppressWarnings("unchecked")
    public static RandomGenerator forRetryContext(
        RandomGenerator delegate,
        RetryContext context,
        String attributeKey
    ) {
        if (context == null) {
            return delegate;
        }
        List<Integer> recordedRolls = (List<Integer>) context.getAttribute(attributeKey);
        if (recordedRolls == null) {
            recordedRolls = new ArrayList<>();
            context.setAttribute(attributeKey, recordedRolls);
        }
        return new ReplayingRandom(delegate, recordedRolls);
    }

    @Override
    public long nextLong() {
        return delegate.nextLong();
    }

    @Override
    public int nextInt(int origin, int bound) {
        if (index < recorded.size()) {
            return recorded.get(index++);
        }
        int val = delegate.nextInt(origin, bound);
        recorded.add(val);
        index++;
        return val;
    }
}

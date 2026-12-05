package com.kevinpalaquibay.rankedtracker.apex;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Client-side rate limiter. The Apex Legends Status API allows one request every 2 seconds on a
 * new key (5 per second once Discord is linked); going over gets HTTP 429s. A token bucket
 * spaces requests out before they leave, instead of reacting after the API refuses them.
 *
 * <p>Time and sleeping are injected so tests run instantly and deterministically.
 */
public final class TokenBucket {

    /** Blocks the caller; injectable so tests don't really sleep. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration d) throws InterruptedException;
    }

    private final double permitsPerNano;
    private final double capacity;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private double tokens;
    private long last;

    public TokenBucket(double permitsPerSecond, double burst, LongSupplier nanoTime, Sleeper sleeper) {
        if (permitsPerSecond <= 0 || burst < 1) {
            throw new IllegalArgumentException("rate must be > 0 and burst >= 1");
        }
        this.permitsPerNano = permitsPerSecond / 1_000_000_000.0;
        this.capacity = burst;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
        this.tokens = burst;
        this.last = nanoTime.getAsLong();
    }

    public static TokenBucket perSecond(double permitsPerSecond) {
        return new TokenBucket(permitsPerSecond, 1, System::nanoTime, d -> Thread.sleep(d));
    }

    /** Waits until a request may be sent. Returns how long it waited. */
    public synchronized Duration acquire() throws InterruptedException {
        refill();
        Duration waited = Duration.ZERO;
        if (tokens < 1) {
            long waitNanos = (long) Math.ceil((1 - tokens) / permitsPerNano);
            waited = Duration.ofNanos(waitNanos);
            sleeper.sleep(waited);
            refill();
            tokens = Math.max(tokens, 1);
        }
        tokens -= 1;
        return waited;
    }

    private void refill() {
        long now = nanoTime.getAsLong();
        tokens = Math.min(capacity, tokens + (now - last) * permitsPerNano);
        last = now;
    }
}

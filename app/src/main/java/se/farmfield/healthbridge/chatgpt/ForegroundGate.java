package se.farmfield.healthbridge.chatgpt;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Keeps the OAuth code exchange out of Android's background-data restriction. */
final class ForegroundGate {
    private boolean foreground;
    private long readyAt;
    private final long settleNanos;
    ForegroundGate(long settleMillis) { settleNanos = TimeUnit.MILLISECONDS.toNanos(settleMillis); }
    synchronized void setForeground(boolean value) {
        if (value && !foreground) readyAt = System.nanoTime() + settleNanos;
        foreground = value;
        notifyAll();
    }
    synchronized boolean await(BooleanSupplier active, long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (active.getAsBoolean()) {
            long now = System.nanoTime();
            if (foreground && now >= readyAt) return true;
            if (now >= deadline) return false;
            long remaining = foreground ? Math.min(deadline-now, readyAt-now) : deadline-now;
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(250)));
        }
        return false;
    }
}

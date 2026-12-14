// SPDX-License-Identifier: GPL-3.0-or-later
package com.negzero.monogram.xmpp;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Publish every local profile on login. A failed PEP operation must not disable the other profiles. */
final class OmemoPublication implements AutoCloseable {
    interface Publish { void run() throws Exception; }
    static final class Profile {
        final Publish publish;
        final Consumer<Exception> result;
        boolean pending = true;
        Profile(Publish publish, Consumer<Exception> result) {
            this.publish = publish;
            this.result = result;
        }
    }

    private final ScheduledThreadPoolExecutor retries = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "Monogram OMEMO publication");
        thread.setDaemon(true);
        return thread;
    });
    private ScheduledFuture<?> retry;
    private Profile[] profiles = new Profile[0];

    OmemoPublication() { retries.setRemoveOnCancelPolicy(true); }

    synchronized void start(BooleanSupplier current, Profile... profiles) throws InterruptedException {
        if (retries.isShutdown() || !current.getAsBoolean()) return;
        this.profiles = profiles;
        resume(current);
    }

    // A resumed stream keeps its successful publications but gets a fresh connection generation.
    synchronized void resume(BooleanSupplier current) throws InterruptedException {
        if (retries.isShutdown() || !current.getAsBoolean()) return;
        if (retry != null) retry.cancel(false);
        attempt(current, 30);
    }

    private synchronized void attempt(BooleanSupplier current, int delay) throws InterruptedException {
        boolean failed = false;
        for (Profile profile : profiles) {
            if (retries.isShutdown() || !current.getAsBoolean()) return;
            if (!profile.pending) continue;
            try {
                profile.publish.run();
                profile.pending = false;
                profile.result.accept(null);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw stopped;
            } catch (Exception unavailable) {
                profile.result.accept(unavailable);
                failed = true;
            }
        }
        if (failed && !retries.isShutdown() && current.getAsBoolean()) {
            try {
                retry = retries.schedule(() -> {
                    try { attempt(current, Math.min(3600, delay * 2)); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                }, delay, TimeUnit.SECONDS);
            } catch (java.util.concurrent.RejectedExecutionException stopped) {
                if (!retries.isShutdown()) throw stopped;
            }
        }
    }

    // Closing a session must not wait on a network call holding this monitor.
    @Override public void close() { retries.shutdownNow(); }
}

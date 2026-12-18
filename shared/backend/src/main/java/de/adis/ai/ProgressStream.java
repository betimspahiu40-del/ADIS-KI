package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;

/** Keep a streaming response alive during model warmup and isolated builds.
 * Blank lines carry no progress event and are ignored by all three clients. */
final class ProgressStream implements AutoCloseable {
    private static final ScheduledThreadPoolExecutor PULSE = new ScheduledThreadPoolExecutor(2, task -> {
        Thread thread = new Thread(task, "adis-stream-heartbeat");
        thread.setDaemon(true);
        return thread;
    });
    static { PULSE.setRemoveOnCancelPolicy(true); }
    private final OutputStream output;
    private final boolean allowDisconnect;
    private final ScheduledFuture<?> timer;
    private long lastMessage = System.nanoTime();
    private boolean closed;
    private IOException disconnected;

    ProgressStream(OutputStream output, boolean allowDisconnect) {
        this.output = output;
        this.allowDisconnect = allowDisconnect;
        timer = PULSE.scheduleWithFixedDelay(() -> heartbeat(System.nanoTime()), 10, 10, TimeUnit.SECONDS);
    }

    synchronized void heartbeat(long now) {
        long idle = now - lastMessage;
        if (closed || disconnected != null || idle < TimeUnit.SECONDS.toNanos(8)
                || idle >= TimeUnit.MINUTES.toNanos(15)) return;
        try { output.write('\n'); output.flush(); }
        catch (IOException error) { disconnected = error; }
    }

    synchronized void send(Map<String,Object> message) {
        if (closed) return;
        if (disconnected == null) {
            try {
                output.write((Json.write(message) + "\n").getBytes(StandardCharsets.UTF_8));
                output.flush();
                lastMessage = System.nanoTime();
            } catch (IOException error) { disconnected = error; }
        }
        if (!allowDisconnect && disconnected != null) throw new UncheckedIOException(disconnected);
    }

    void error(String description) {
        try { send(Json.obj("error",description)); } catch (UncheckedIOException ignored) { }
    }

    @Override public synchronized void close() {
        closed = true;
        timer.cancel(false);
    }
}

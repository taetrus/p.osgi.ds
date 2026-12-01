package com.kk.pde.ds.webconsole.terminal;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Replaces {@code System.out} and {@code System.err} with streams that write to the original
 * stream and to the {@link OutputHub}. It never writes to the live {@code System.out} or
 * {@code System.err}, so it cannot call itself.
 */
public final class StdCapture {

    // Present for a thread whose output must not go to the hub (runWithoutCapture).
    private static final ThreadLocal<Boolean> PAUSED = new ThreadLocal<Boolean>();

    private final OutputHub hub;
    private final long partialFlushMillis;

    private PrintStream originalOut;
    private PrintStream originalErr;
    private Tee teeOut;
    private Tee teeErr;
    private PrintStream streamOut;
    private PrintStream streamErr;
    private Thread flusher;

    public StdCapture(OutputHub hub, long partialFlushMillis) {
        this.hub = hub;
        this.partialFlushMillis = partialFlushMillis;
    }

    /** Replaces System.out and System.err. */
    public synchronized void install() {
        if (flusher != null) {
            return;
        }
        originalOut = System.out;
        originalErr = System.err;
        AtomicBoolean reported = new AtomicBoolean();
        Charset outCharset = consoleCharset("console.charset", "stdout.encoding", "sun.stdout.encoding");
        Charset errCharset = consoleCharset("console.charset", "stderr.encoding", "sun.stderr.encoding");
        teeOut = new Tee(originalOut, assembler("out", outCharset), originalErr, reported);
        teeErr = new Tee(originalErr, assembler("err", errCharset), originalErr, reported);
        streamOut = printStream(teeOut, outCharset);
        streamErr = printStream(teeErr, errCharset);
        System.setOut(streamOut);
        System.setErr(streamErr);
        flusher = new Thread(this::flushLoop, "terminal-flush");
        flusher.setDaemon(true);
        flusher.start();
    }

    /**
     * Puts the originals back if System.out and System.err are still its own streams. In every
     * case the tee then writes only to the original stream and no longer feeds the hub.
     */
    public synchronized void uninstall() {
        if (flusher == null) {
            return;
        }
        if (System.out == streamOut) {
            System.setOut(originalOut);
        }
        if (System.err == streamErr) {
            System.setErr(originalErr);
        }
        teeOut.detach();
        teeErr.detach();
        flusher.interrupt();
        try {
            flusher.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        flusher = null;
    }

    /** The body of {@link #runWithoutCapture}. */
    interface Body {
        void run() throws IOException;
    }

    /**
     * Runs the body. What this thread prints in the body goes to the original stream only, not to
     * the hub. The other threads are captured as before. The stream of the hub needs this: the
     * HTTP server can log each write on the thread that writes (Jetty at DEBUG level). With the
     * capture, each line that goes to a page would make new lines, with no end.
     */
    static void runWithoutCapture(Body body) throws IOException {
        PAUSED.set(Boolean.TRUE);
        try {
            body.run();
        } finally {
            PAUSED.remove(); // the thread goes back to the pool of the HTTP server
        }
    }

    /** The System.err from before {@link #install()}. */
    public PrintStream originalErr() {
        return originalErr;
    }

    /**
     * The charset of a console stream: the first of the system properties with a known name,
     * else the default charset. {@code stdout.encoding} is for Java 18+ and
     * {@code sun.stdout.encoding} for Java 8 to 17. With these, the tee writes the same bytes as
     * before. {@code console.charset} is for a console charset that Java cannot load at its start.
     */
    static Charset consoleCharset(String... properties) {
        for (String key : properties) {
            String name = System.getProperty(key);
            if (name != null) {
                try {
                    return Charset.forName(name);
                } catch (IllegalArgumentException e) {
                    // Unknown or invalid name: try the next option.
                }
            }
        }
        return Charset.defaultCharset();
    }

    private LineAssembler assembler(final String type, Charset charset) {
        return new LineAssembler(charset,
                text -> hub.append(type, TextSanitizer.colorByLevel(TextSanitizer.clean(text))));
    }

    private static PrintStream printStream(OutputStream out, Charset charset) {
        try {
            return new PrintStream(out, true, charset.name());
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e); // the name comes from a Charset that exists
        }
    }

    // Gives out a partial line (for example a prompt) when no byte came for one interval.
    // Thus a line that comes in two writes (text, then the line end) is not cut.
    private void flushLoop() {
        long lastOut = -1;
        long lastErr = -1;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(partialFlushMillis);
            } catch (InterruptedException e) {
                return;
            }
            lastOut = teeOut.flushIfIdle(lastOut);
            lastErr = teeErr.flushIfIdle(lastErr);
        }
    }

    /**
     * Writes to the original stream first, then to the assembler while it is attached. It is
     * static, so a detached tee that a different stream still wraps keeps no reference to the
     * hub.
     */
    private static final class Tee extends OutputStream {
        private final PrintStream original;
        private final PrintStream reportTo;
        private final AtomicBoolean reported;
        private volatile LineAssembler assembler;
        private volatile long writes;

        Tee(PrintStream original, LineAssembler assembler, PrintStream reportTo, AtomicBoolean reported) {
            this.original = original;
            this.assembler = assembler;
            this.reportTo = reportTo;
            this.reported = reported;
        }

        @Override
        public void write(int b) {
            write(new byte[] { (byte) b }, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            original.write(b, off, len);
            LineAssembler a = assembler;
            if (a == null || PAUSED.get() != null) {
                return;
            }
            writes++;
            try {
                a.write(b, off, len);
            } catch (RuntimeException e) {
                reportOnce(e);
            }
        }

        @Override
        public void flush() {
            original.flush();
        }

        void detach() {
            assembler = null;
        }

        private void reportOnce(RuntimeException e) {
            if (reported.compareAndSet(false, true)) {
                reportTo.println("terminal: the capture of the output failed: " + e);
            }
        }

        // Flushes the partial line if no write came since the previous call. Returns the
        // write count to give to the next call.
        long flushIfIdle(long previousWrites) {
            long now = writes;
            LineAssembler a = assembler;
            if (now == previousWrites && a != null) {
                try {
                    a.flushPartial();
                } catch (RuntimeException e) {
                    reportOnce(e);
                }
            }
            return now;
        }
    }
}

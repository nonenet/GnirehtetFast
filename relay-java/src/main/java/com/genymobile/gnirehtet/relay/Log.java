/*
 * Copyright (C) 2017 Genymobile
 * Copyright (C) 2026 GnirehtetFast contributors
 *
 * Modified for the GnirehtetFast fork.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.genymobile.gnirehtet.relay;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class Log {

    private static final String PROP_LEVEL = "gnirehtet.log.level";
    private static final String ENV_LEVEL = "GNIREHTET_LOG_LEVEL";
    private static final String PROP_FILE = "gnirehtet.log.file";
    private static final String ENV_FILE = "GNIREHTET_LOG_FILE";
    private static final String PROP_CONSOLE_LEVEL = "gnirehtet.log.console.level";
    private static final String ENV_CONSOLE_LEVEL = "GNIREHTET_LOG_CONSOLE_LEVEL";
    private static final int DEFAULT_QUEUE_CAPACITY = 8192;
    private static final long DEFAULT_SHUTDOWN_TIMEOUT_MS = 2000;
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    enum Level {
        VERBOSE("V"),
        DEBUG("D"),
        INFO("I"),
        WARNING("W"),
        ERROR("E"),
        OFF("OFF");

        private final String id;

        Level(String id) {
            this.id = id;
        }

        static Level parse(String rawValue, Level defaultValue) {
            if (rawValue == null || rawValue.trim().isEmpty()) {
                return defaultValue;
            }

            try {
                return Level.valueOf(rawValue.trim().toUpperCase(Locale.US));
            } catch (IllegalArgumentException e) {
                return defaultValue;
            }
        }
    }

    private static final Object LOCK = new Object();
    private static volatile LoggerBackend backend = createBackend(Config.fromEnvironment());

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> shutdownBackend(DEFAULT_SHUTDOWN_TIMEOUT_MS), "gnirehtet-log-shutdown"));
    }

    private Log() {
        // not instantiable
    }

    public static Level getThreshold() {
        return backend.getFileThreshold();
    }

    public static void setThreshold(Level threshold) {
        reconfigure(backend.getConfig().withFileThreshold(threshold));
    }

    public static boolean isEnabled(Level level) {
        return backend.shouldLog(level);
    }

    public static boolean isVerboseEnabled() {
        return isEnabled(Level.VERBOSE);
    }

    public static boolean isDebugEnabled() {
        return isEnabled(Level.DEBUG);
    }

    public static boolean isInfoEnabled() {
        return isEnabled(Level.INFO);
    }

    public static boolean isWarningEnabled() {
        return isEnabled(Level.WARNING);
    }

    public static boolean isErrorEnabled() {
        return isEnabled(Level.ERROR);
    }

    public static void v(String tag, String message, Throwable e) {
        log(Level.VERBOSE, tag, message, e);
    }

    public static void v(String tag, String message) {
        v(tag, message, null);
    }

    public static void d(String tag, String message, Throwable e) {
        log(Level.DEBUG, tag, message, e);
    }

    public static void d(String tag, String message) {
        d(tag, message, null);
    }

    public static void i(String tag, String message, Throwable e) {
        log(Level.INFO, tag, message, e);
    }

    public static void i(String tag, String message) {
        i(tag, message, null);
    }

    public static void w(String tag, String message, Throwable e) {
        log(Level.WARNING, tag, message, e);
    }

    public static void w(String tag, String message) {
        w(tag, message, null);
    }

    public static void e(String tag, String message, Throwable e) {
        log(Level.ERROR, tag, message, e);
    }

    public static void e(String tag, String message) {
        e(tag, message, null);
    }

    static void configureForTests(Level fileThreshold, Level consoleThreshold, String logFilePath, int queueCapacity) {
        reconfigure(new Config(fileThreshold, consoleThreshold, logFilePath, queueCapacity));
    }

    static void restoreConfigurationForTests() {
        reconfigure(Config.fromEnvironment());
    }

    static void flushForTests() throws InterruptedException {
        backend.flush(5000);
    }

    static long getDroppedCountForTests() {
        return backend.getDroppedCount();
    }

    private static void log(Level level, String tag, String message, Throwable throwable) {
        backend.log(level, format(level, tag, message), throwableToString(throwable));
    }

    private static String format(Level level, String tag, String message) {
        return FORMATTER.format(Instant.now()) + " " + level.id + " " + tag + ": " + message;
    }

    private static String throwableToString(Throwable throwable) {
        if (throwable == null) {
            return null;
        }

        StringWriter writer = new StringWriter();
        PrintWriter printWriter = new PrintWriter(writer);
        throwable.printStackTrace(printWriter);
        printWriter.flush();
        return writer.toString();
    }

    private static LoggerBackend createBackend(Config config) {
        return new LoggerBackend(config);
    }

    private static void reconfigure(Config config) {
        synchronized (LOCK) {
            LoggerBackend previous = backend;
            backend = createBackend(config);
            previous.shutdown(DEFAULT_SHUTDOWN_TIMEOUT_MS);
        }
    }

    private static void shutdownBackend(long timeoutMs) {
        synchronized (LOCK) {
            backend.shutdown(timeoutMs);
        }
    }

    static final class Config {
        private final Level fileThreshold;
        private final Level consoleThreshold;
        private final String logFilePath;
        private final int queueCapacity;

        Config(Level fileThreshold, Level consoleThreshold, String logFilePath, int queueCapacity) {
            this.fileThreshold = fileThreshold;
            this.consoleThreshold = consoleThreshold;
            this.logFilePath = logFilePath;
            this.queueCapacity = Math.max(1, queueCapacity);
        }

        static Config fromEnvironment() {
            Level fileThreshold = Level.parse(resolveString(PROP_LEVEL, ENV_LEVEL), Level.INFO);
            Level consoleThreshold = Level.parse(resolveString(PROP_CONSOLE_LEVEL, ENV_CONSOLE_LEVEL), fileThreshold);
            String logFilePath = resolveString(PROP_FILE, ENV_FILE);
            return new Config(fileThreshold, consoleThreshold, emptyToNull(logFilePath), DEFAULT_QUEUE_CAPACITY);
        }

        Config withFileThreshold(Level newFileThreshold) {
            Level nextFileThreshold = newFileThreshold == null ? Level.INFO : newFileThreshold;
            Level nextConsoleThreshold = consoleThreshold == fileThreshold ? nextFileThreshold : consoleThreshold;
            return new Config(nextFileThreshold, nextConsoleThreshold, logFilePath, queueCapacity);
        }

        private static String resolveString(String propertyName, String envName) {
            String value = System.getProperty(propertyName);
            if (value == null || value.trim().isEmpty()) {
                value = System.getenv(envName);
            }
            return value;
        }

        private static String emptyToNull(String value) {
            if (value == null || value.trim().isEmpty()) {
                return null;
            }
            return value;
        }
    }

    private static final class LoggerBackend {
        private static final String TAG = Log.class.getSimpleName();
        private static final String DROPPED_MESSAGE = "Dropped %d log messages because the async log queue was full.";

        private final Config config;
        private final Level fileThreshold;
        private final Level consoleThreshold;
        private final ArrayBlockingQueue<LogEvent> queue;
        private final AtomicLong droppedMessages = new AtomicLong();
        private final Thread worker;
        private final PrintWriter fileWriter;
        private volatile boolean running = true;

        LoggerBackend(Config requestedConfig) {
            PrintWriter createdFileWriter = null;
            Level effectiveConsoleThreshold = requestedConfig.consoleThreshold;
            String fileWarning = null;

            if (requestedConfig.logFilePath != null) {
                try {
                    createdFileWriter = createFileWriter(requestedConfig.logFilePath);
                } catch (IOException e) {
                    fileWarning = "Cannot open log file '" + requestedConfig.logFilePath + "': " + e.getMessage()
                            + ". Falling back to async console logging.";
                    if (effectiveConsoleThreshold == Level.OFF) {
                        effectiveConsoleThreshold = requestedConfig.fileThreshold == Level.OFF ? Level.INFO : requestedConfig.fileThreshold;
                    }
                }
            }

            this.config = new Config(requestedConfig.fileThreshold, effectiveConsoleThreshold, requestedConfig.logFilePath,
                    requestedConfig.queueCapacity);
            this.fileThreshold = this.config.fileThreshold;
            this.consoleThreshold = this.config.consoleThreshold;
            this.queue = new ArrayBlockingQueue<>(this.config.queueCapacity);
            this.fileWriter = createdFileWriter;
            this.worker = new Thread(this::runLoop, "gnirehtet-log");
            this.worker.setDaemon(true);
            this.worker.start();

            if (fileWarning != null) {
                log(Level.WARNING, format(Level.WARNING, TAG, fileWarning), null);
            }
        }

        Config getConfig() {
            return config;
        }

        Level getFileThreshold() {
            return fileThreshold;
        }

        long getDroppedCount() {
            return droppedMessages.get();
        }

        boolean shouldLog(Level level) {
            return isEnabled(level, fileThreshold) || isEnabled(level, consoleThreshold);
        }

        void log(Level level, String line, String throwableText) {
            if (!shouldLog(level)) {
                return;
            }

            if (!running) {
                return;
            }

            LogEvent event = LogEvent.message(level, line, throwableText);
            if (queue.offer(event)) {
                return;
            }

            droppedMessages.incrementAndGet();
            if (isLowPriority(level)) {
                return;
            }

            queue.offer(event);
        }

        void flush(long timeoutMs) throws InterruptedException {
            if (!running) {
                return;
            }

            CountDownLatch latch = new CountDownLatch(1);
            LogEvent barrier = LogEvent.barrier(latch);
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (running && System.currentTimeMillis() < deadline) {
                if (queue.offer(barrier, 50, TimeUnit.MILLISECONDS)) {
                    long remaining = Math.max(0, deadline - System.currentTimeMillis());
                    latch.await(remaining, TimeUnit.MILLISECONDS);
                    return;
                }
            }
        }

        void shutdown(long timeoutMs) {
            if (!running) {
                return;
            }

            running = false;
            queue.offer(LogEvent.shutdown());
            try {
                worker.join(timeoutMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void runLoop() {
            try {
                while (true) {
                    LogEvent event = queue.take();
                    if (event.type == LogEventType.SHUTDOWN) {
                        drainRemaining();
                        break;
                    }
                    handleEvent(event);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                closeQuietly(fileWriter);
            }
        }

        private void drainRemaining() {
            LogEvent event;
            while ((event = queue.poll()) != null) {
                if (event.type == LogEventType.BARRIER) {
                    emitDroppedSummaryIfNeeded();
                    event.signal();
                    continue;
                }
                if (event.type == LogEventType.MESSAGE) {
                    emitDroppedSummaryIfNeeded();
                    writeEvent(event);
                }
            }
            emitDroppedSummaryIfNeeded();
        }

        private void handleEvent(LogEvent event) {
            if (event.type == LogEventType.BARRIER) {
                emitDroppedSummaryIfNeeded();
                event.signal();
                return;
            }

            emitDroppedSummaryIfNeeded();
            writeEvent(event);
        }

        private void emitDroppedSummaryIfNeeded() {
            long dropped = droppedMessages.getAndSet(0);
            if (dropped <= 0) {
                return;
            }

            writeEvent(LogEvent.message(Level.WARNING, format(Level.WARNING, TAG, String.format(Locale.US, DROPPED_MESSAGE, dropped)), null));
        }

        private void writeEvent(LogEvent event) {
            if (fileWriter != null && isEnabled(event.level, fileThreshold)) {
                synchronized (fileWriter) {
                    fileWriter.println(event.line);
                    if (event.throwableText != null) {
                        fileWriter.print(event.throwableText);
                    }
                    fileWriter.flush();
                }
            }

            if (isEnabled(event.level, consoleThreshold)) {
                PrintStream stream = event.level == Level.ERROR ? System.err : System.out;
                synchronized (stream) {
                    stream.println(event.line);
                    if (event.throwableText != null) {
                        stream.print(event.throwableText);
                    }
                    stream.flush();
                }
            }
        }

        private static PrintWriter createFileWriter(String path) throws IOException {
            File file = new File(path).getAbsoluteFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
                throw new IOException("Cannot create log directory: " + parent);
            }
            return new PrintWriter(new OutputStreamWriter(new FileOutputStream(file, false), StandardCharsets.UTF_8));
        }

        private static boolean isEnabled(Level level, Level threshold) {
            return threshold != Level.OFF && level.ordinal() >= threshold.ordinal();
        }

        private static boolean isLowPriority(Level level) {
            return level.ordinal() < Level.WARNING.ordinal();
        }

        private static void closeQuietly(PrintWriter writer) {
            if (writer != null) {
                writer.close();
            }
        }
    }

    private enum LogEventType {
        MESSAGE,
        BARRIER,
        SHUTDOWN
    }

    private static final class LogEvent {
        private final LogEventType type;
        private final Level level;
        private final String line;
        private final String throwableText;
        private final CountDownLatch latch;

        private LogEvent(LogEventType type, Level level, String line, String throwableText, CountDownLatch latch) {
            this.type = type;
            this.level = level;
            this.line = line;
            this.throwableText = throwableText;
            this.latch = latch;
        }

        static LogEvent message(Level level, String line, String throwableText) {
            return new LogEvent(LogEventType.MESSAGE, level, line, throwableText, null);
        }

        static LogEvent barrier(CountDownLatch latch) {
            return new LogEvent(LogEventType.BARRIER, Level.INFO, null, null, latch);
        }

        static LogEvent shutdown() {
            return new LogEvent(LogEventType.SHUTDOWN, Level.INFO, null, null, null);
        }

        void signal() {
            if (latch != null) {
                latch.countDown();
            }
        }
    }
}

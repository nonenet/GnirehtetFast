/*
 * Copyright (C) 2026 GnirehtetFast contributors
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

import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("checkstyle:MagicNumber")
public class LogTest {

    private final PrintStream originalOut = System.out;
    private final PrintStream originalErr = System.err;

    @After
    public void tearDown() {
        System.setOut(originalOut);
        System.setErr(originalErr);
        Log.restoreConfigurationForTests();
    }

    @Test
    public void testLogsAreWrittenToFileWhenConfigured() throws Exception {
        Path tempDir = Files.createTempDirectory("gnirehtet-log-test");
        Path logFile = tempDir.resolve("relay.log");
        ByteArrayOutputStream consoleBytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(consoleBytes, true, "UTF-8"));
        System.setErr(new PrintStream(consoleBytes, true, "UTF-8"));

        Log.configureForTests(Log.Level.INFO, Log.Level.OFF, logFile.toString(), 32);

        Log.i("LogTest", "hello file");
        Log.flushForTests();

        String fileText = new String(Files.readAllBytes(logFile), StandardCharsets.UTF_8);
        Assert.assertTrue(fileText.contains("LogTest: hello file"));
        Assert.assertEquals("", consoleBytes.toString("UTF-8"));
    }

    @Test
    public void testConsoleLevelOffSuppressesConsoleOutput() throws Exception {
        ByteArrayOutputStream consoleBytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(consoleBytes, true, "UTF-8"));
        System.setErr(new PrintStream(consoleBytes, true, "UTF-8"));

        Log.configureForTests(Log.Level.INFO, Log.Level.OFF, null, 32);

        Log.w("LogTest", "console should stay quiet");
        Log.flushForTests();

        Assert.assertEquals("", consoleBytes.toString("UTF-8"));
    }

    @Test
    public void testQueueOverflowDoesNotBlockAndEmitsDropSummary() throws Exception {
        CountDownLatch releaseWrites = new CountDownLatch(1);
        ByteArrayOutputStream consoleBytes = new ByteArrayOutputStream();
        BlockingOutputStream blockingStream = new BlockingOutputStream(consoleBytes, releaseWrites);
        PrintStream printStream = new PrintStream(blockingStream, true, "UTF-8");
        System.setOut(printStream);
        System.setErr(printStream);

        Log.configureForTests(Log.Level.INFO, Log.Level.INFO, null, 1);

        Log.i("LogTest", "first");

        long start = System.nanoTime();
        for (int i = 0; i < 2000; ++i) {
            Log.i("LogTest", "burst-" + i);
        }
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        releaseWrites.countDown();
        Log.flushForTests();

        String consoleText = consoleBytes.toString("UTF-8");
        Assert.assertTrue("logging should stay non-blocking, took " + durationMs + "ms", durationMs < 1000);
        Assert.assertTrue(consoleText.contains("Dropped "));
    }

    @Test
    public void testFileOpenFailureFallsBackToConsole() throws Exception {
        Path tempDir = Files.createTempDirectory("gnirehtet-log-test");
        Path parentFile = tempDir.resolve("not-a-directory.txt");
        Files.write(parentFile, new byte[]{1});
        ByteArrayOutputStream consoleBytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(consoleBytes, true, "UTF-8"));
        System.setErr(new PrintStream(consoleBytes, true, "UTF-8"));

        Log.configureForTests(Log.Level.INFO, Log.Level.OFF, parentFile.resolve("child.log").toString(), 32);

        Log.i("LogTest", "fallback message");
        Log.flushForTests();

        String consoleText = consoleBytes.toString("UTF-8");
        Assert.assertTrue(consoleText.contains("Cannot open log file"));
        Assert.assertTrue(consoleText.contains("LogTest: fallback message"));
    }

    private static final class BlockingOutputStream extends OutputStream {
        private final ByteArrayOutputStream delegate;
        private final CountDownLatch releaseWrites;

        private BlockingOutputStream(ByteArrayOutputStream delegate, CountDownLatch releaseWrites) {
            this.delegate = delegate;
            this.releaseWrites = releaseWrites;
        }

        @Override
        public void write(int b) throws IOException {
            awaitRelease();
            delegate.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            awaitRelease();
            delegate.write(b, off, len);
        }

        private void awaitRelease() throws IOException {
            try {
                if (!releaseWrites.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting to release console writes");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting to release console writes", e);
            }
        }
    }
}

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

package com.genymobile.gnirehtet;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class AdbResolverTest {

    private static String getAdbExecutableName() {
        String osName = System.getProperty("os.name", "");
        return osName.toLowerCase().contains("win") ? "adb.exe" : "adb";
    }

    @Test
    public void testResolveConfiguredAdbPath() {
        String adb = AdbResolver.resolveAdbExecutable("D:\\tools\\adb.exe", "D:\\repo");
        Assert.assertEquals("D:\\tools\\adb.exe", adb);
    }

    @Test
    public void testResolveProjectLocalAdb() throws IOException {
        Path tempDir = Files.createTempDirectory("adb-resolver");
        try {
            Path platformTools = Files.createDirectories(tempDir.resolve("platform-tools"));
            Path adb = Files.createFile(platformTools.resolve(getAdbExecutableName()));

            String resolved = AdbResolver.resolveAdbExecutable(null, tempDir.toString());
            Assert.assertEquals(adb.toAbsolutePath().normalize().toString(), resolved);
        } finally {
            Files.walk(tempDir)
                    .sorted((left, right) -> right.compareTo(left))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // ignored in test cleanup
                        }
                    });
        }
    }

    @Test
    public void testFallbackToPathAdbWhenProjectLocalAdbMissing() throws IOException {
        Path tempDir = Files.createTempDirectory("adb-resolver");
        try {
            String resolved = AdbResolver.resolveAdbExecutable(null, tempDir.toString());
            Assert.assertEquals(getAdbExecutableName(), resolved);
        } finally {
            Files.deleteIfExists(tempDir);
        }
    }
}

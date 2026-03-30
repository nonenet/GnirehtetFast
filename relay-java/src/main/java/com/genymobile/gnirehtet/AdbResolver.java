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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

final class AdbResolver {

    private static final String ADB_ENV = "ADB";
    private static final String PLATFORM_TOOLS_DIR = "platform-tools";

    private AdbResolver() {
        // not instantiable
    }

    static String resolveAdbExecutable() {
        return resolveAdbExecutable(System.getenv(ADB_ENV), System.getProperty("user.dir"));
    }

    static String resolveAdbExecutable(String configuredAdb, String userDir) {
        if (configuredAdb != null && !configuredAdb.trim().isEmpty()) {
            return configuredAdb;
        }

        Path localAdb = Paths.get(userDir, PLATFORM_TOOLS_DIR, getAdbExecutableName()).toAbsolutePath().normalize();
        if (Files.isRegularFile(localAdb)) {
            return localAdb.toString();
        }

        return getAdbExecutableName();
    }

    private static String getAdbExecutableName() {
        String osName = System.getProperty("os.name", "");
        return osName.toLowerCase().contains("win") ? "adb.exe" : "adb";
    }
}

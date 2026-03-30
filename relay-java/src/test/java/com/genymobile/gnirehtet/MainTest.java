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

import com.genymobile.gnirehtet.relay.CommandExecutionException;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MainTest {

    @Test
    public void shouldReplaceExistingClientOnInstallConflict() {
        CommandExecutionException exception = new CommandExecutionException(
                Arrays.asList("adb", "install", "-r", "GnirehtetFast.apk"),
                1,
                "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match newer version]"
        );

        assertTrue(Main.shouldReplaceExistingClient(exception));
    }

    @Test
    public void shouldNotReplaceExistingClientOnUnrelatedInstallFailure() {
        CommandExecutionException exception = new CommandExecutionException(
                Arrays.asList("adb", "install", "-r", "GnirehtetFast.apk"),
                1,
                "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"
        );

        assertFalse(Main.shouldReplaceExistingClient(exception));
    }
}

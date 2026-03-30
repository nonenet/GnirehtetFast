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

import java.util.List;

public class CommandExecutionException extends Exception {

    private List<String> command;
    private int exitCode;
    private String commandOutput;

    public CommandExecutionException(List<String> command, int exitCode) {
        this(command, exitCode, null);
    }

    public CommandExecutionException(List<String> command, int exitCode, String commandOutput) {
        super(createMessage(command, exitCode, commandOutput));
        this.command = command;
        this.exitCode = exitCode;
        this.commandOutput = commandOutput;
    }

    private static String createMessage(List<String> command, int exitCode, String commandOutput) {
        StringBuilder builder = new StringBuilder("Command ").append(command).append(" returned with value ").append(exitCode);
        if (commandOutput != null && !commandOutput.trim().isEmpty()) {
            builder.append(": ").append(commandOutput.trim());
        }
        return builder.toString();
    }

    public int getExitCode() {
        return exitCode;
    }

    public List<String> getCommand() {
        return command;
    }

    public String getCommandOutput() {
        return commandOutput;
    }
}

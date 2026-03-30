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

package com.genymobile.gnirehtet;

import com.genymobile.gnirehtet.relay.CommandExecutionException;
import com.genymobile.gnirehtet.relay.Log;
import com.genymobile.gnirehtet.relay.Relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Main {
    private static final String TAG = "Gnirehtet";
    private static final String NL = System.lineSeparator();
    private static final String APP_PACKAGE = "io.github.nonenet.gnirehtetfast";
    private static final String UPSTREAM_APP_PACKAGE = "com.genymobile.gnirehtet";
    private static final String APP_ACTIVITY = APP_PACKAGE + "/com.genymobile.gnirehtet.GnirehtetActivity";
    private static final String EXTRA_UDP_STATS = "udpStats";
    private static final String REQUIRED_APK_VERSION_CODE = "11";
    private static final Pattern VERSION_CODE_PATTERN = Pattern.compile("^    versionCode=(\\p{Digit}+).*");

    private Main() {
        // not instantiable
    }

    private static String getAdbPath() {
        return AdbResolver.resolveAdbExecutable();
    }

    private static String getApkPath() {
        String apk = System.getenv("GNIREHTET_APK");
        if (apk != null) {
            return apk;
        }
        if (Files.exists(Paths.get("GnirehtetFast.apk"))) {
            return "GnirehtetFast.apk";
        }
        return "gnirehtet.apk";
    }

    enum Command {
        INSTALL("install", CommandLineArguments.PARAM_SERIAL) {
            @Override
            String getDescription() {
                return "Install the client on the Android device and exit.\n"
                        + "If several devices are connected via adb, then serial must be\n"
                        + "specified.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdInstall(args.getSerial());
            }
        },
        UNINSTALL("uninstall", CommandLineArguments.PARAM_SERIAL) {
            @Override
            String getDescription() {
                return "Uninstall the client from the Android device and exit.\n"
                        + "If several devices are connected via adb, then serial must be\n"
                        + "specified.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdUninstall(args.getSerial());
            }
        },
        REINSTALL("reinstall", CommandLineArguments.PARAM_SERIAL) {
            @Override
            String getDescription() {
                return "Uninstall then install.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdReinstall(args.getSerial());
            }
        },
        RUN("run", CommandLineArguments.PARAM_SERIAL | CommandLineArguments.PARAM_DNS_SERVER | CommandLineArguments.PARAM_ROUTES
                | CommandLineArguments.PARAM_PORT | CommandLineArguments.PARAM_UDP_STATS) {
            @Override
            String getDescription() {
                return "Enable reverse tethering for exactly one device:\n"
                        + "  - install the client if necessary;\n"
                        + "  - start the client;\n"
                        + "  - start the relay server;\n"
                        + "  - on Ctrl+C, stop both the relay server and the client.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdRun(args.getSerial(), args.getDnsServers(), args.getRoutes(), args.getPort(), args.isUdpStatsEnabled());
            }
        },
        AUTORUN("autorun", CommandLineArguments.PARAM_DNS_SERVER | CommandLineArguments.PARAM_ROUTES
                | CommandLineArguments.PARAM_PORT | CommandLineArguments.PARAM_UDP_STATS) {
            @Override
            String getDescription() {
                return "Enable reverse tethering for all devices:\n"
                        + "  - monitor devices and start clients (autostart);\n"
                        + "  - start the relay server.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdAutorun(args.getDnsServers(), args.getRoutes(), args.getPort(), args.isUdpStatsEnabled());
            }
        },
        START("start", CommandLineArguments.PARAM_SERIAL | CommandLineArguments.PARAM_DNS_SERVER | CommandLineArguments.PARAM_ROUTES
                | CommandLineArguments.PARAM_PORT | CommandLineArguments.PARAM_UDP_STATS) {
            @Override
            String getDescription() {
                return "Start a client on the Android device and exit.\n"
                        + "If several devices are connected via adb, then serial must be\n"
                        + "specified.\n"
                        + "If -d is given, then make the Android device use the specified\n"
                        + "DNS server(s). Otherwise, use 8.8.8.8 (Google public DNS).\n"
                        + "If -r is given, then only reverse tether the specified routes.\n"
                        + "If -p is given, then make the relay server listen on the specified\n"
                        + "port. Otherwise, use port 31416.\n"
                        + "Otherwise, use 0.0.0.0/0 (redirect the whole traffic).\n"
                        + "If the client is already started, then do nothing, and ignore\n"
                        + "the other parameters.\n"
                        + "10.0.2.2 is mapped to the host 'localhost'.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdStart(args.getSerial(), args.getDnsServers(), args.getRoutes(), args.getPort(), args.isUdpStatsEnabled());
            }
        },
        AUTOSTART("autostart", CommandLineArguments.PARAM_DNS_SERVER | CommandLineArguments.PARAM_ROUTES | CommandLineArguments.PARAM_PORT
                | CommandLineArguments.PARAM_UDP_STATS) {
            @Override
            String getDescription() {
                return "Listen for device connexions and start a client on every detected\n"
                        + "device.\n"
                        + "Accept the same parameters as the start command (excluding the\n"
                        + "serial, which will be taken from the detected device).";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdAutostart(args.getDnsServers(), args.getRoutes(), args.getPort(), args.isUdpStatsEnabled());
            }
        },
        STOP("stop", CommandLineArguments.PARAM_SERIAL) {
            @Override
            String getDescription() {
                return "Stop the client on the Android device and exit.\n"
                        + "If several devices are connected via adb, then serial must be\n"
                        + "specified.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdStop(args.getSerial());
            }
        },
        RESTART("restart", CommandLineArguments.PARAM_SERIAL | CommandLineArguments.PARAM_DNS_SERVER | CommandLineArguments.PARAM_ROUTES
                | CommandLineArguments.PARAM_PORT | CommandLineArguments.PARAM_UDP_STATS) {
            @Override
            String getDescription() {
                return "Stop then start.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdRestart(args.getSerial(), args.getDnsServers(), args.getRoutes(), args.getPort(), args.isUdpStatsEnabled());
            }
        },
        TUNNEL("tunnel", CommandLineArguments.PARAM_SERIAL | CommandLineArguments.PARAM_PORT) {
            @Override
            String getDescription() {
                return "Set up the 'adb reverse' tunnel.\n"
                        + "If a device is unplugged then plugged back while gnirehtet is\n"
                        + "active, resetting the tunnel is sufficient to get the\n"
                        + "connection back.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdTunnel(args.getSerial(), args.getPort());
            }
        },
        RELAY("relay", CommandLineArguments.PARAM_PORT) {
            @Override
            String getDescription() {
                return "Start the relay server in the current terminal.";
            }

            @Override
            void execute(CommandLineArguments args) throws Exception {
                cmdRelay(args.getPort());
            }
        };

        private String command;
        private int acceptedParameters;

        Command(String command, int acceptedParameters) {
            this.command = command;
            this.acceptedParameters = acceptedParameters;
        }

        abstract String getDescription();

        abstract void execute(CommandLineArguments args) throws Exception;
    }

    private static void cmdInstall(String serial) throws InterruptedException, IOException, CommandExecutionException {
        Log.i(TAG, "Installing GnirehtetFast client...");
        try {
            execAdb(serial, "install", "-r", getApkPath());
        } catch (CommandExecutionException e) {
            if (!shouldReplaceExistingClient(e)) {
                throw e;
            }

            Log.w(TAG, "Installed client uses a different signing key. Uninstalling it before installing this fork.");
            execAdb(serial, "uninstall", APP_PACKAGE);
            execAdb(serial, "install", "-r", getApkPath());
        }
    }

    private static void cmdUninstall(String serial) throws InterruptedException, IOException, CommandExecutionException {
        Log.i(TAG, "Uninstalling GnirehtetFast client...");
        execAdb(serial, "uninstall", APP_PACKAGE);
    }

    private static void cmdReinstall(String serial) throws InterruptedException, IOException, CommandExecutionException {
        cmdUninstall(serial);
        cmdInstall(serial);
    }

    private static void cmdRun(String serial, String dnsServers, String routes, int port, boolean udpStatsEnabled) throws IOException {
        // start in parallel so that the relay server is ready when the client connects
        asyncStart(serial, dnsServers, routes, port, udpStatsEnabled);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // executed on Ctrl+C
            try {
                cmdStop(serial);
            } catch (Exception e) {
                Log.e(TAG, "Cannot stop client", e);
            }
        }));

        cmdRelay(port);
    }

    private static void cmdAutorun(final String dnsServers, final String routes, int port, final boolean udpStatsEnabled) throws IOException {
        new Thread(() -> {
            try {
                cmdAutostart(dnsServers, routes, port, udpStatsEnabled);
            } catch (Exception e) {
                Log.e(TAG, "Cannot auto start clients", e);
            }
        }).start();

        cmdRelay(port);
    }

    @SuppressWarnings("checkstyle:MagicNumber")
    private static void cmdStart(String serial, String dnsServers, String routes, int port, boolean udpStatsEnabled)
            throws InterruptedException, IOException,
            CommandExecutionException {
        warnIfUpstreamClientInstalled(serial);
        if (mustInstallClient(serial)) {
            cmdInstall(serial);
            // wait a bit after the app is installed so that intent actions are correctly registered
            Thread.sleep(500); // ms
        }

        Log.i(TAG, "Starting client...");
        cmdTunnel(serial, port);

        List<String> cmd = new ArrayList<>();
        Collections.addAll(cmd, "shell", "am", "start", "-a", "com.genymobile.gnirehtet.START", "-n",
                APP_ACTIVITY);
        if (dnsServers != null) {
            Collections.addAll(cmd, "--esa", "dnsServers", dnsServers);
        }
        if (routes != null) {
            Collections.addAll(cmd, "--esa", "routes", routes);
        }
        if (udpStatsEnabled) {
            Collections.addAll(cmd, "--ez", EXTRA_UDP_STATS, "true");
        }
        execAdb(serial, cmd);
    }

    private static void cmdAutostart(final String dnsServers, final String routes, int port, final boolean udpStatsEnabled) {
        AdbMonitor adbMonitor = new AdbMonitor((serial) -> {
            asyncStart(serial, dnsServers, routes, port, udpStatsEnabled);
        });
        adbMonitor.monitor();
    }

    private static void cmdStop(String serial) throws InterruptedException, IOException, CommandExecutionException {
        Log.i(TAG, "Stopping client...");
        execAdb(serial, "shell", "am", "start", "-a", "com.genymobile.gnirehtet.STOP", "-n",
                APP_ACTIVITY);
    }

    private static void cmdRestart(String serial, String dnsServers, String routes, int port, boolean udpStatsEnabled)
            throws InterruptedException, IOException,
            CommandExecutionException {
        cmdStop(serial);
        cmdStart(serial, dnsServers, routes, port, udpStatsEnabled);
    }

    private static void cmdTunnel(String serial, int port) throws InterruptedException, IOException, CommandExecutionException {
        execAdb(serial, "reverse", "localabstract:gnirehtet", "tcp:" + port);
    }

    private static void cmdRelay(int port) throws IOException {
        Log.i(TAG, "Starting relay server on port " + port + " with WinDivert...");
        new Relay(port).run();
    }

    private static void asyncStart(String serial, String dnsServers, String routes, int port, boolean udpStatsEnabled) {
        new Thread(() -> {
            try {
                cmdStart(serial, dnsServers, routes, port, udpStatsEnabled);
            } catch (Exception e) {
                Log.e(TAG, "Cannot start client", e);
            }
        }).start();
    }

    private static void execAdb(String serial, String... adbArgs) throws InterruptedException, IOException, CommandExecutionException {
        execSync(createAdbCommand(serial, adbArgs));
    }

    private static List<String> createAdbCommand(String serial, String... adbArgs) {
        List<String> command = new ArrayList<>();
        command.add(getAdbPath());
        if (serial != null) {
            command.add("-s");
            command.add(serial);
        }
        Collections.addAll(command, adbArgs);
        return command;
    }

    private static void execAdb(String serial, List<String> adbArgList) throws InterruptedException, IOException, CommandExecutionException {
        String[] adbArgs = adbArgList.toArray(new String[adbArgList.size()]);
        execAdb(serial, adbArgs);
    }

    private static void execSync(List<String> command) throws InterruptedException, IOException, CommandExecutionException {
        execSyncCapture(command);
    }

    private static String execSyncCapture(List<String> command) throws InterruptedException, IOException, CommandExecutionException {
        Log.d(TAG, "Execute: " + command);
        ProcessBuilder processBuilder = new ProcessBuilder(command);
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();
        String output;
        try (InputStream inputStream = process.getInputStream()) {
            output = readFully(inputStream);
        }
        int exitCode = process.waitFor();
        if (output != null && !output.trim().isEmpty()) {
            Log.d(TAG, "Command output: " + output.trim());
        }
        if (exitCode != 0) {
            throw new CommandExecutionException(command, exitCode, output);
        }
        return output;
    }

    private static boolean mustInstallClient(String serial) throws InterruptedException, IOException, CommandExecutionException {
        Log.i(TAG, "Checking gnirehtet client...");
        String output = execSyncCapture(createAdbCommand(serial, "shell", "dumpsys", "package", APP_PACKAGE));
        Scanner scanner = new Scanner(output);
        try {
            while (scanner.hasNextLine()) {
                Matcher matcher = VERSION_CODE_PATTERN.matcher(scanner.nextLine());
                if (matcher.matches()) {
                    String installedVersionCode = matcher.group(1);
                    return !REQUIRED_APK_VERSION_CODE.equals(installedVersionCode);
                }
            }
        } finally {
            scanner.close();
        }
        return true;
    }

    static boolean shouldReplaceExistingClient(CommandExecutionException e) {
        String output = e.getCommandOutput();
        if (output == null) {
            return false;
        }
        String normalized = output.toLowerCase(Locale.ROOT);
        return normalized.contains("install_failed_update_incompatible")
                || normalized.contains("install_parse_failed_inconsistent_certificates")
                || normalized.contains("signatures do not match newer version");
    }

    private static void warnIfUpstreamClientInstalled(String serial) throws InterruptedException, IOException, CommandExecutionException {
        if (APP_PACKAGE.equals(UPSTREAM_APP_PACKAGE)) {
            return;
        }

        if (isPackageInstalled(serial, UPSTREAM_APP_PACKAGE)) {
            Log.w(TAG, "The upstream Genymobile app (" + UPSTREAM_APP_PACKAGE
                    + ") is still installed on this device. GnirehtetFast uses a separate Android package and will not "
                    + "replace the upstream app automatically.");
        }
    }

    private static boolean isPackageInstalled(String serial, String packageName)
            throws InterruptedException, IOException, CommandExecutionException {
        try {
            String output = execSyncCapture(createAdbCommand(serial, "shell", "pm", "path", packageName));
            return output != null && output.trim().startsWith("package:");
        } catch (CommandExecutionException e) {
            if (e.getExitCode() == 1) {
                return false;
            }
            throw e;
        }
    }

    private static String readFully(InputStream inputStream) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            outputStream.write(buffer, 0, read);
        }
        return outputStream.toString(StandardCharsets.UTF_8.name());
    }


    private static void printUsage() {
        StringBuilder builder = new StringBuilder("Syntax: GnirehtetFast (");
        Command[] commands = Command.values();
        for (int i = 0; i < commands.length; ++i) {
            if (i != 0) {
                builder.append('|');
            }
            builder.append(commands[i].command);
        }
        builder.append(") ...").append(NL);

        for (Command command : commands) {
            builder.append(NL);
            appendCommandUsage(builder, command);
        }

        System.err.print(builder.toString());
    }

    private static void appendCommandUsage(StringBuilder builder, Command command) {
        builder.append("  GnirehtetFast ").append(command.command);
        if ((command.acceptedParameters & CommandLineArguments.PARAM_SERIAL) != 0) {
            builder.append(" [serial]");
        }
        if ((command.acceptedParameters & CommandLineArguments.PARAM_DNS_SERVER) != 0) {
            builder.append(" [-d DNS[,DNS2,...]]");
        }
        if ((command.acceptedParameters & CommandLineArguments.PARAM_PORT) != 0) {
            builder.append(" [-p PORT]");
        }
        if ((command.acceptedParameters & CommandLineArguments.PARAM_ROUTES) != 0) {
            builder.append(" [-r ROUTE[,ROUTE2,...]]");
        }
        builder.append(NL);
        String[] descLines = command.getDescription().split("\n");
        for (String descLine : descLines) {
            builder.append("      ").append(descLine).append(NL);
        }
    }

    private static void printCommandUsage(Command command) {
        StringBuilder builder = new StringBuilder();
        appendCommandUsage(builder, command);
        System.err.print(builder.toString());
    }

    public static void main(String... args) throws Exception {
        if (args.length == 0) {
            printUsage();
            return;
        }

        String cmd = args[0];
        for (Command command : Command.values()) {
            if (cmd.equals(command.command)) {
                // forget args[0] containing the command name
                String[] commandArgs = Arrays.copyOfRange(args, 1, args.length);

                CommandLineArguments arguments;
                try {
                    arguments = CommandLineArguments.parse(command.acceptedParameters, commandArgs);
                } catch (IllegalArgumentException e) {
                    Log.e(TAG, e.getMessage());
                    printCommandUsage(command);
                    return;
                }

                command.execute(arguments);
                return;
            }
        }

        if ("rt".equals(cmd)) {
            Log.e(TAG, "The 'rt' command has been renamed to 'run'. Try 'gnirehtet run' instead.");
            printCommandUsage(Command.RUN);
        } else {
            Log.e(TAG, "Unknown command: " + cmd);
            printUsage();
        }
    }
}

# GnirehtetFast for developers

This repository is an unofficial modified version of Genymobile's gnirehtet.
See [LICENSE](LICENSE), [NOTICE](NOTICE), and
[THIRD_PARTY_LICENSES.txt](THIRD_PARTY_LICENSES.txt) before redistributing
source or release artifacts.

This fork is **Java-only**. The Android client lives in [`app/`](app/), and
the desktop relay lives in [`relay-java/`](relay-java/).

## Requirements

- Android SDK / Android Studio
- `adb`, preferably from the repository-local `platform-tools/adb.exe`
- A JRE or JDK under `Java/` for the local scripts, and a full JDK when you
  need to build with Gradle or rebuild the standalone relay

The local Windows scripts now look for a repository-local `Java/` directory by
default and still accept the older `JDK/` layout as a fallback.
The standalone `relay-java` build still targets Java 8 bytecode compatibility.
`platform-tools/`, `Java/`, and `WinDivert/` are local-only directories and are
not included in the source repository or the portable release zip.

## Build

Build the Gradle project:

    ./gradlew build

Useful root tasks:

- `debugJava`
- `releaseJava`
- `debugAll`
- `releaseAll`
- `checkJava`
- `checkAll`

In this fork, the `*All` tasks are Java-only aliases.

## Standalone relay build

For the Windows workflow used in this repository:

    PowerShell -ExecutionPolicy Bypass -File .\build-relay-java.ps1

This produces the standalone relay jar and runtime dependency under
`relay-java/build/standalone/`.

## Run locally

Start the relay:

    java -cp relay-java/build/standalone/GnirehtetFast.jar;relay-java/build/standalone/lib/jna-5.13.0.jar \
        com.genymobile.gnirehtet.Main relay

Start the Android client:

    java -cp relay-java/build/standalone/GnirehtetFast.jar;relay-java/build/standalone/lib/jna-5.13.0.jar \
        com.genymobile.gnirehtet.Main start

## Project layout

- [`app/`](app/) contains the Android VPN client and packet forwarding logic
- [`relay-java/`](relay-java/) contains the Java relay server
- [`config/`](config/) contains Gradle and checkstyle configuration
- [`release`](release) packages the Java artifacts for release

## Current relay direction

The Java relay in this fork includes:

- the Windows `windivert` relay path
- local PowerShell tooling for standalone build, run, and benchmarking

The removed Rust relay is not part of this repository anymore.

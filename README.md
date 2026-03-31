# GnirehtetFast

GnirehtetFast is an unofficial modified version of Genymobile's Gnirehtet for
reverse tethering Android devices over `adb`. It keeps the Android VPN client
and the Java relay. This project is not affiliated with, endorsed by, or maintained by
Genymobile.

_**Only supports sharing network from Windows to Android.**_

In my own current Windows host + Android device tests, this fork has
reached
- about `450 Mbit/s` TCP receive throughput with `iperf3`
- about `160 Mbit/s` UDP receive throughput with `iperf3`.

For rough upstream context only,
[gnirehtet issue #520](https://github.com/Genymobile/gnirehtet/issues/520)
reports about `80 Mbps` to PC and `130 Mbps` from PC on another user's setup running the original Gnirehtet.

These are reference numbers, not a controlled apples-to-apples benchmark.
Actual results depend on the Android device, ROM, runtime scheduling or
performance state, USB or `adb` environment, and host environment, so other
devices are not guaranteed to reach the same speeds.

This repository does not include the removed Rust relay. The tracked runtime
path is based on the Android app in `app/` and the Java relay in `relay-java/`.
See [LICENSE](LICENSE), [NOTICE](NOTICE), and
[THIRD_PARTY_LICENSES.txt](THIRD_PARTY_LICENSES.txt) for licensing and
attribution details.

## Features

- Faster network throughput than upstream gnirehtet in the author's tested setup
- Reverse tethering for Android over USB with `adb reverse`
- Java-only relay implementation
- Windows-only `windivert` relay path
- One-click Windows launcher for relay + Android client startup
- Included `GnirehtetFast.apk` for install or update when needed

## Requirements

- Windows
- A connected Android device with USB debugging enabled

## Quick Start

Before first run, prepare these local dependencies:

- [Android SDK Platform-Tools](https://developer.android.google.cn/tools/releases/platform-tools)
  and extract it under `platform-tools/` at the repository root
- [WinDivert](https://github.com/basil00/WinDivert) and extract the required
  files under `WinDivert/` at the repository root

> [!WARNING]
> WinDivert uses a Windows kernel driver. According to the official
> [WinDivert documentation](https://github.com/basil00/WinDivert/wiki/WinDivert-Documentation),
> the driver is installed on demand when the application calls
> `WinDivertOpen()`, and the calling application must have Administrator
> privileges. As with other packet-filtering drivers, this can carry system
> stability risk. BSODs and driver conflicts have been reported in the
> WinDivert issue tracker, for example
> [#398](https://github.com/basil00/WinDivert/issues/398) and
> [#90](https://github.com/basil00/WinDivert/issues/90). Please use it only if
> you understand and accept that risk.

- [Eclipse Temurin / OpenJDK 21](https://adoptium.net/temurin/releases?version=21&os=any&arch=any)
  and extract a JRE or JDK under `Java/` at the repository root

Example layout:

```text
GnirehtetFast/
|-- platform-tools/
|   |-- adb.exe
|   `-- ...
|-- WinDivert/
|   |-- x64/
|   `-- ...
|-- Java/
|   |-- bin/
|   |-- conf/
|   `-- ...
|-- Run-GnirehtetFast.cmd
`-- others...
```

`platform-tools/`, `Java/`, and `WinDivert/` are local-only directories. They
are not included in the source repository or in the portable release zip for
this fork.

If you only want to run [`Run-GnirehtetFast.cmd`](Run-GnirehtetFast.cmd), a JRE
is usually enough. If you need to build the Gradle project or let the
launcher rebuild the standalone relay, use a full JDK.

The default user entrypoint is:

```cmd
Run-GnirehtetFast.cmd
```

You can either double-click [`Run-GnirehtetFast.cmd`](Run-GnirehtetFast.cmd) or
run it from `cmd`.

What it does:

- If exactly one Android device is connected, it uses that device automatically.
- If multiple devices are connected, it lists them as `1`, `2`, `3`, ... and
  asks you to choose one.
- It starts the Java relay and the Android client together.
- It uses the root [`GnirehtetFast.apk`](GnirehtetFast.apk) if installation or
  update is needed.
- If the app is already installed and the version matches, startup continues
  without reinstalling the app.
- This fork installs under its own Android `applicationId`:
  `io.github.nonenet.gnirehtetfast`.
- If the upstream Genymobile app is still installed on the device, it remains a
  separate package. This fork does not replace it automatically.

After startup, approve the Android VPN permission dialog if Android asks for it.

This launcher always starts the `windivert` path in this fork.
Windows may ask for administrator permission through UAC before the relay
starts. High-bitrate wired streaming in this fork is expected to use
`windivert`.
Detailed runtime logs are written to `logs/gnirehtetfast-*.log`.
The launcher window only shows a short startup summary so that console
behavior does not interfere with connectivity.
This fork prefers the repository-local `platform-tools\adb.exe` and only
falls back to `adb` from `PATH` if the local copy is missing.
For public internet access, this fork is designed to work with
Clash/Mihomo default-route TUN mode. It does not promise compatibility with
system proxy mode or split-tunnel TUN routing.

## Advanced Usage

You can keep the same public entrypoint and pass parameters from `cmd`:

Start with a custom WinDivert directory:

```cmd
Run-GnirehtetFast.cmd -WinDivertDir .\WinDivert\x64
```

If your WinDivert files are stored elsewhere, pass the matching directory with
`-WinDivertDir`.

Start on a specific device:

```cmd
Run-GnirehtetFast.cmd -Serial YOUR_DEVICE_SERIAL
```

When more than one device is connected, pass `-Serial` or use
`Run-GnirehtetFast.cmd` so you can choose by number.

Start with custom DNS servers:

```cmd
Run-GnirehtetFast.cmd -DnsServers 223.5.5.5,119.29.29.29
```

Start with custom routes:

```cmd
Run-GnirehtetFast.cmd -Routes 10.0.2.2/32
```

Start with a fixed outbound source IPv4:

```cmd
Run-GnirehtetFast.cmd -SourceIp 198.18.0.1
```

Start with a custom JRE or JDK:

```cmd
Run-GnirehtetFast.cmd -JavaHome .\Java
```

Enable 1-second UDP diagnostic summaries in the existing log file:

```cmd
Run-GnirehtetFast.cmd -UdpStats
```

Useful parameters:

- `-WinDivertDir <path>`
- `-Serial <device-serial>`
- `-DnsServers <dns1,dns2,...>`
- `-Routes <route1,route2,...>`
- `-SourceIp <ipv4-address>`
- `-UdpStats`
- `-JavaHome <path>`

For troubleshooting, check the log files under `logs/` first instead of
expecting a live scrolling console window.
If `-SourceIp` is specified, automatic Clash/Mihomo TUN source detection is
disabled and the provided IPv4 address is used directly.
If `-UdpStats` is specified, the relay writes one UDP summary line per second
to the current log file so you can see whether drops happen at WinDivert,
the PC tunnel socket, or the Android VPN writeback path.

## Build

For development builds:

```powershell
.\gradlew.bat build
```

This requires a working JDK in `JAVA_HOME` or in `PATH`.

The launcher can build the standalone Java relay automatically if it is missing.

## Repository Layout

- `app/`: Android VPN client
- `relay-java/`: Java relay implementation
- `Run-GnirehtetFast.cmd`: primary Windows launcher
- `GnirehtetFast.apk`: Android client APK used by the launcher when
  installation or update is required

## Release Boundary

- The source repository does not include `platform-tools/`, `Java/`, or
  `WinDivert/` for redistribution.
- The GitHub portable release zip includes the launcher, APK, standalone Java
  relay, and the JNA runtime jar needed by that relay.
- The GitHub portable release zip does not include `platform-tools/`, `Java/`,
  or `WinDivert/`.
- Users are expected to download those dependencies separately from their
  official sources and extract them to the documented local paths before
  running this fork.

## Notes

- `10.0.2.2` maps to the Windows host `localhost` from the Android side.
- This fork uses WinDivert as its only relay path.
- Clash/Mihomo support currently targets default-route TUN mode only.
- System proxy mode and split-tunnel TUN are out of scope for this fork.
- The repository-local `GnirehtetFast.apk` is signed by this fork, not by the
  upstream Genymobile release key.

## Acknowledgements

This fork builds on and benefits from several open-source projects:

- [gnirehtet](https://github.com/Genymobile/gnirehtet) by Genymobile, the
  upstream reverse-tethering project this fork is based on
- [WinDivert](https://github.com/basil00/WinDivert), used for the Windows relay
  path in this fork

## License

This project keeps the upstream Apache License 2.0 terms. See
[LICENSE](LICENSE), [NOTICE](NOTICE), and
[THIRD_PARTY_LICENSES.txt](THIRD_PARTY_LICENSES.txt).

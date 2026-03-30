<#
Copyright (C) 2026 GnirehtetFast contributors

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
#>

param(
    [int]$Port = 31416,
    [string]$JavaHome = (Join-Path $PSScriptRoot 'Java'),
    [ValidateSet('VERBOSE', 'DEBUG', 'INFO', 'WARNING', 'ERROR')]
    [string]$LogLevel = 'INFO',
    [string]$WinDivertDir,
    [string]$SourceIp,
    [switch]$UdpStats,
    [string]$Serial,
    [string]$DnsServers,
    [string]$Routes,
    [string]$AdbExe = (Join-Path $PSScriptRoot 'platform-tools\adb.exe'),
    [string]$ApkPath,
    [ValidateSet('powershell', 'cmd-wrapper')]
    [string]$LaunchSource = 'powershell'
)

$ErrorActionPreference = 'Stop'

$jarPath = Join-Path $PSScriptRoot 'relay-java\build\standalone\GnirehtetFast.jar'
$jnaJar = Join-Path $PSScriptRoot 'relay-java\build\standalone\lib\jna-5.13.0.jar'
$buildRelayScriptPath = Join-Path $PSScriptRoot 'build-relay-java.ps1'
$logsDir = Join-Path $PSScriptRoot 'logs'
$expectedMainClass = 'com.genymobile.gnirehtet.Main'
$expectedMainClassEntry = ($expectedMainClass -replace '\.', '/') + '.class'

function Add-ArgumentIfPresent {
    param(
        [ref]$ArgumentList,
        [string]$Name,
        [AllowNull()]
        [AllowEmptyString()]
        [string]$Value
    )

    if ($null -eq $Value -or $Value -eq '') {
        return
    }

    $ArgumentList.Value += $Name
    $ArgumentList.Value += $Value
}

function Test-IsAdministrator {
    $currentIdentity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($currentIdentity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Start-ElevatedSelf {
    $argumentList = @(
        '-NoProfile',
        '-ExecutionPolicy', 'Bypass',
        '-File', $PSCommandPath
    )

    Add-ArgumentIfPresent ([ref]$argumentList) '-Port' ([string]$Port)
    Add-ArgumentIfPresent ([ref]$argumentList) '-JavaHome' $JavaHome
    Add-ArgumentIfPresent ([ref]$argumentList) '-LogLevel' $LogLevel
    Add-ArgumentIfPresent ([ref]$argumentList) '-WinDivertDir' $WinDivertDir
    Add-ArgumentIfPresent ([ref]$argumentList) '-SourceIp' $SourceIp
    if ($UdpStats) {
        $argumentList += '-UdpStats'
    }
    Add-ArgumentIfPresent ([ref]$argumentList) '-Serial' $Serial
    Add-ArgumentIfPresent ([ref]$argumentList) '-DnsServers' $DnsServers
    Add-ArgumentIfPresent ([ref]$argumentList) '-Routes' $Routes
    Add-ArgumentIfPresent ([ref]$argumentList) '-AdbExe' $AdbExe
    Add-ArgumentIfPresent ([ref]$argumentList) '-ApkPath' $ApkPath
    Add-ArgumentIfPresent ([ref]$argumentList) '-LaunchSource' $LaunchSource

    Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList $argumentList | Out-Null
}

function Join-Arguments {
    param([string[]]$Values = @())

    return ($Values | ForEach-Object {
        if ($_ -match '[\s;"]') {
            '"' + ($_ -replace '"', '\"') + '"'
        } else {
            $_
        }
    }) -join ' '
}

if (-not (Test-IsAdministrator)) {
    Write-Warning 'WinDivert requires administrator privileges. Requesting elevation...'
    try {
        Start-ElevatedSelf
        exit 0
    } catch {
        throw 'WinDivert requires administrator privileges. Elevation was canceled or failed.'
    }
}

function Resolve-JavaHome {
    param([string]$RequestedJavaHome)

    $candidateRoots = New-Object System.Collections.Generic.List[string]
    if ($RequestedJavaHome) {
        $candidateRoots.Add($RequestedJavaHome)
    }
    $candidateRoots.Add((Join-Path $PSScriptRoot 'Java'))
    $candidateRoots.Add((Join-Path $PSScriptRoot 'JDK'))

    $candidates = New-Object System.Collections.Generic.List[string]
    foreach ($root in ($candidateRoots | Select-Object -Unique)) {
        $candidates.Add($root)
        if (Test-Path $root) {
            Get-ChildItem -Path $root -Directory -ErrorAction SilentlyContinue | ForEach-Object {
                $candidates.Add($_.FullName)
            }
        }
    }

    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (Test-Path (Join-Path $candidate 'bin\java.exe')) {
            return (Resolve-Path $candidate).Path
        }
    }

    $triedCandidates = ($candidates | Select-Object -Unique) -join ', '
    throw "java.exe not found under any expected Java location. Tried: $triedCandidates"
}

function Resolve-WinDivertDir {
    param([string]$RequestedWinDivertDir)

    $candidates = @()
    if ($RequestedWinDivertDir) {
        $candidates += $RequestedWinDivertDir
    }
    $candidates += @(
        (Join-Path $PSScriptRoot 'WinDivert'),
        (Join-Path $PSScriptRoot 'WinDivert\x64'),
        (Join-Path $PSScriptRoot 'third_party\WinDivert'),
        (Join-Path $PSScriptRoot 'third_party\WinDivert\x64'),
        (Join-Path $PSScriptRoot 'vendor\WinDivert'),
        (Join-Path $PSScriptRoot 'vendor\WinDivert\x64')
    )

    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (!(Test-Path $candidate)) {
            continue
        }

        $dllPath = Join-Path $candidate 'WinDivert.dll'
        $sysPath = Join-Path $candidate 'WinDivert64.sys'
        if ((Test-Path $dllPath) -and (Test-Path $sysPath)) {
            return (Resolve-Path $candidate).Path
        }
    }

    return $null
}

function Resolve-ApkPath {
    param([string]$RequestedApkPath)

    $candidates = @()
    if ($RequestedApkPath) {
        $candidates += $RequestedApkPath
    }
    $candidates += @(
        (Join-Path $PSScriptRoot 'GnirehtetFast.apk'),
        (Join-Path $PSScriptRoot 'gnirehtet.apk'),
        (Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'),
        (Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\gnirehtet-debug.apk'),
        (Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk')
    )

    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (Test-Path $candidate) {
            return (Resolve-Path $candidate).Path
        }
    }

    return $null
}

function Resolve-AdbExe {
    param([string]$RequestedAdbExe)

    $candidates = @()
    if ($RequestedAdbExe) {
        $candidates += $RequestedAdbExe
    }
    $candidates += @(
        (Join-Path $PSScriptRoot 'platform-tools\adb.exe')
    )

    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (Test-Path $candidate) {
            return (Resolve-Path $candidate).Path
        }
    }

    $pathCommand = Get-Command adb.exe -ErrorAction SilentlyContinue
    if (-not $pathCommand) {
        $pathCommand = Get-Command adb -ErrorAction SilentlyContinue
    }
    if ($pathCommand) {
        return $pathCommand.Source
    }

    throw @"
adb.exe not found.

Looked first for a project-local adb at:
  $(Join-Path $PSScriptRoot 'platform-tools\adb.exe')

Also could not find adb from the current PATH.
"@
}

function Resolve-TargetSerial {
    param(
        [string]$RequestedSerial,
        [string]$RequestedAdbExe
    )

    $deviceLines = & $RequestedAdbExe devices 2>$null
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to query adb devices using: $RequestedAdbExe"
    }

    $devices = New-Object System.Collections.Generic.List[string]
    foreach ($line in ($deviceLines | Select-Object -Skip 1)) {
        if ($line -match '^(\S+)\s+device$') {
            $devices.Add($Matches[1])
        }
    }

    if ($RequestedSerial) {
        if (-not $devices.Contains($RequestedSerial)) {
            Write-Warning "Requested serial is not currently listed by adb devices: $RequestedSerial"
        }
        return $RequestedSerial
    }

    if ($devices.Count -eq 0) {
        throw 'No online adb device found.'
    }

    if ($devices.Count -eq 1) {
        Write-Host "Using the only detected device: $($devices[0])"
        return $devices[0]
    }

    $deviceList = ($devices | ForEach-Object { "  - $_" }) -join [Environment]::NewLine
    throw @"
Multiple adb devices are connected, but no target device was selected.

Use Run-GnirehtetFast.cmd to choose a device by number, or rerun with:
  -Serial <device-serial>

Detected devices:
$deviceList
"@
}

function Invoke-Process {
    param(
        [Parameter(Mandatory = $true)]
        [string]$FilePath,
        [string[]]$Arguments = @(),
        [hashtable]$ExtraEnvironment = @{},
        [switch]$IgnoreExitCode
    )

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FilePath
    $psi.WorkingDirectory = $PSScriptRoot
    $psi.UseShellExecute = $false
    $psi.Arguments = Join-Arguments $Arguments
    foreach ($entry in $ExtraEnvironment.GetEnumerator()) {
        $psi.Environment[$entry.Key] = [string]$entry.Value
    }

    $process = [System.Diagnostics.Process]::Start($psi)
    $process.WaitForExit()
    if (!$IgnoreExitCode -and $process.ExitCode -ne 0) {
        throw "Command failed with exit code $($process.ExitCode): $FilePath $($Arguments -join ' ')"
    }

    return $process.ExitCode
}

function Test-InteractiveConsole {
    try {
        return [Environment]::UserInteractive -and $Host.Name -eq 'ConsoleHost'
    } catch {
        return $false
    }
}

function Wait-ForUserBeforeExit {
    param([string]$Message = 'Press Enter to exit...')

    if (-not (Test-InteractiveConsole)) {
        return
    }

    Write-Host ''
    Read-Host $Message | Out-Null
}

function Test-StandaloneRelayJarCompatible {
    param([string]$JarPath)

    if (!(Test-Path $JarPath)) {
        return $false
    }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = $null
    try {
        $archive = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
        foreach ($entry in $archive.Entries) {
            if ($entry.FullName -eq $expectedMainClassEntry) {
                return $true
            }
        }
        return $false
    } finally {
        if ($archive) {
            $archive.Dispose()
        }
    }
}

function Ensure-StandaloneRelay {
    $jarCompatible = Test-StandaloneRelayJarCompatible $jarPath
    if ($jarCompatible -and (Test-Path $jnaJar)) {
        return
    }

    if (!(Test-Path $buildRelayScriptPath)) {
        throw @"
Portable release is missing or has damaged relay runtime files.

Expected:
  $jarPath
  $jnaJar

This portable package does not include build-relay-java.ps1, so it cannot
rebuild the relay automatically. Re-download the portable release, or use the
source repository together with a full JDK.
"@
    }

    if ((Test-Path $jarPath) -and -not $jarCompatible) {
        Write-Host "Standalone relay jar is incompatible with the current launcher entrypoint ($expectedMainClass). Rebuilding relay-java first..."
    } else {
        Write-Host 'Standalone relay jar not found. Building relay-java first...'
    }

    Invoke-Process -FilePath 'powershell.exe' -Arguments @(
        '-ExecutionPolicy', 'Bypass',
        '-File', $buildRelayScriptPath,
        '-JavaHome', $JavaHome
    )

    if (!(Test-Path $jarPath)) {
        throw "Relay jar not found after build: $jarPath"
    }
    if (!(Test-Path $jnaJar)) {
        throw "JNA jar not found after build: $jnaJar"
    }
    if (!(Test-StandaloneRelayJarCompatible $jarPath)) {
        throw "Relay jar is still incompatible after rebuild: expected $expectedMainClassEntry in $jarPath"
    }
}

try {
    $JavaHome = Resolve-JavaHome $JavaHome
    $javaExe = Join-Path $JavaHome 'bin\java.exe'
    $AdbExe = Resolve-AdbExe $AdbExe
    $resolvedApkPath = Resolve-ApkPath $ApkPath
    $Serial = Resolve-TargetSerial $Serial $AdbExe

    Ensure-StandaloneRelay

    $classpath = "$jarPath;$jnaJar"
    $null = New-Item -ItemType Directory -Force -Path $logsDir
    $logFileName = 'gnirehtetfast-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.log'
    $logFilePath = Join-Path $logsDir $logFileName
    $extraEnvironment = @{
        'JAVA_HOME' = $JavaHome
        'PATH' = "$(Join-Path $JavaHome 'bin');$env:PATH"
        'ADB' = $AdbExe
    }

    if ($resolvedApkPath) {
        $extraEnvironment['GNIREHTET_APK'] = $resolvedApkPath
    } else {
        Write-Warning 'No GnirehtetFast APK candidate found. The Android app must already be installed with the expected version.'
    }

    $javaArguments = @(
        "-Dgnirehtet.log.level=$LogLevel",
        "-Dgnirehtet.log.file=$logFilePath",
        '-Dgnirehtet.log.console.level=OFF'
    )
    if ($UdpStats) {
        $javaArguments += '-Dgnirehtet.udp.stats=true'
    }

    $resolvedWinDivertDir = Resolve-WinDivertDir $WinDivertDir
    if (!$resolvedWinDivertDir) {
        throw @"
WinDivert files not found.

Download the official WinDivert binary release and make sure the directory contains at least:
  WinDivert.dll
  WinDivert64.sys

Then run for example:
  .\Run-GnirehtetFast.cmd -WinDivertDir 'D:\path\to\WinDivert\x64'
"@
    }

    $javaArguments += @(
        "-Djna.library.path=$resolvedWinDivertDir",
        "-Djava.library.path=$resolvedWinDivertDir"
    )
    if ($SourceIp) {
        $javaArguments += "-Dgnirehtet.windivert.sourceIp=$SourceIp"
    }
    $extraEnvironment['PATH'] = "$resolvedWinDivertDir;$($extraEnvironment['PATH'])"

    $javaArguments += @(
        '-cp', $classpath,
        $expectedMainClass,
        'run'
    )

    if ($Serial) {
        $javaArguments += @('-s', $Serial)
    }
    if ($DnsServers) {
        $javaArguments += @('-d', $DnsServers)
    }
    if ($Routes) {
        $javaArguments += @('-r', $Routes)
    }
    if ($UdpStats) {
        $javaArguments += '--udp-stats'
    }

    $javaArguments += @(
        '-p', [string]$Port
    )

    Write-Host '============================================================'
    Write-Host "GnirehtetFast launch source: $LaunchSource"
    Write-Host "Starting GnirehtetFast with WinDivert on port $Port..."
    if ($Serial) {
        Write-Host "Target device: $Serial"
    }
    if ($resolvedApkPath) {
        Write-Host "APK path: $resolvedApkPath"
    }
    Write-Host "WinDivert directory: $resolvedWinDivertDir"
    Write-Host "Log file: $logFilePath"
    if ($UdpStats) {
        Write-Host 'UDP stats: enabled'
    }
    Write-Host 'Press Ctrl+C to stop the relay and request the Android client to stop.'
    Write-Host '============================================================'

    Invoke-Process -FilePath $javaExe -Arguments $javaArguments -ExtraEnvironment $extraEnvironment
} catch {
    if ($_.Exception -is [System.Management.Automation.PipelineStoppedException]) {
        throw
    }

    $failureMessage = @"
GnirehtetFast failed to start with WinDivert.

Check the following:
  - Accept the UAC prompt or rerun the launcher as Administrator.
  - Ensure WinDivertDir points to a directory containing WinDivert.dll and WinDivert64.sys.
  - If WinDivert still fails to open, another network/security component may be blocking it.

Original error:
$($_.Exception.Message)
"@

    Write-Error $failureMessage
    if ($logFilePath) {
        Write-Host "Log file: $logFilePath"
    }
    Wait-ForUserBeforeExit
    exit 1
}

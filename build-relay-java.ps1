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
    [string]$JavaHome = (Join-Path $PSScriptRoot 'Java')
)

$ErrorActionPreference = 'Stop'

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
    $psi.WorkingDirectory = $repoRoot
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

$repoRoot = $PSScriptRoot
$JavaHome = Resolve-JavaHome $JavaHome
$javaExe = Join-Path $JavaHome 'bin\java.exe'
$repoRootUnix = ($repoRoot -replace '\\', '/')
$tmp = Join-Path $env:TEMP 'relay-java-standalone'
$outputDir = Join-Path $repoRoot 'relay-java\build\standalone'
$outputLibDir = Join-Path $outputDir 'lib'

New-Item -ItemType Directory -Force -Path $tmp | Out-Null
New-Item -ItemType Directory -Force -Path $outputLibDir | Out-Null

Remove-Item (Join-Path $outputDir 'gnirehtet.jar') -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $outputDir 'GnirehtetFast.jar') -Force -ErrorAction SilentlyContinue
Remove-Item (Join-Path $outputLibDir 'jna-5.13.0.jar') -Force -ErrorAction SilentlyContinue

@"
rootProject.name = 'gnirehtetfast-standalone'
"@ | Set-Content -Path (Join-Path $tmp 'settings.gradle')

@"
apply plugin: 'application'
mainClassName = 'com.genymobile.gnirehtet.Main'
repositories { mavenCentral() }
dependencies {
    implementation 'net.java.dev.jna:jna:5.13.0'
    testImplementation 'junit:junit:4.12'
}
sourceCompatibility = JavaVersion.VERSION_1_8
targetCompatibility = JavaVersion.VERSION_1_8
sourceSets {
    main.java.srcDirs = ['$repoRootUnix/relay-java/src/main/java']
    test.java.srcDirs = ['$repoRootUnix/relay-java/src/test/java']
}
jar {
    archiveBaseName = 'GnirehtetFast'
    manifest {
        attributes('Main-Class': mainClassName)
    }
}
"@ | Set-Content -Path (Join-Path $tmp 'build.gradle')

$gradleEnvironment = @{
    'JAVA_HOME' = $JavaHome
    'PATH' = "$(Join-Path $JavaHome 'bin');$env:PATH"
}

Invoke-Process -FilePath (Join-Path $repoRoot 'gradlew.bat') -Arguments @('--stop') -ExtraEnvironment $gradleEnvironment -IgnoreExitCode | Out-Null
Invoke-Process -FilePath (Join-Path $repoRoot 'gradlew.bat') -Arguments @('--no-daemon', '-p', $tmp, 'clean', 'jar') -ExtraEnvironment $gradleEnvironment | Out-Null

$builtJar = Join-Path $tmp 'build\libs\GnirehtetFast.jar'
$jnaJar = Get-ChildItem (Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1\net.java.dev.jna\jna\5.13.0') -Recurse -Filter '*.jar' |
    Select-Object -First 1 -ExpandProperty FullName

if (!(Test-Path $builtJar)) {
    throw "Built jar not found: $builtJar"
}
if (!$jnaJar) {
    throw 'JNA jar not found in Gradle cache'
}

Copy-Item $builtJar (Join-Path $outputDir 'GnirehtetFast.jar') -Force
Copy-Item $jnaJar (Join-Path $outputLibDir 'jna-5.13.0.jar') -Force

Write-Host "Built relay jar:"
Write-Host "  $(Join-Path $outputDir 'GnirehtetFast.jar')"
Write-Host "Runtime dependency:"
Write-Host "  $(Join-Path $outputLibDir 'jna-5.13.0.jar')"

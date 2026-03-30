@rem Copyright (C) 2026 GnirehtetFast contributors
@rem
@rem Licensed under the Apache License, Version 2.0 (the "License");
@rem you may not use this file except in compliance with the License.
@rem You may obtain a copy of the License at
@rem
@rem     http://www.apache.org/licenses/LICENSE-2.0
@rem
@rem Unless required by applicable law or agreed to in writing, software
@rem distributed under the License is distributed on an "AS IS" BASIS,
@rem WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
@rem See the License for the specific language governing permissions and
@rem limitations under the License.

@echo off
setlocal EnableExtensions EnableDelayedExpansion

set "SCRIPT_DIR=%~dp0"
set "PS_SCRIPT=%SCRIPT_DIR%GnirehtetFast.ps1"
set "ADB_EXE=%SCRIPT_DIR%platform-tools\adb.exe"
set "HAS_SERIAL="
set "SELECTED_SERIAL="
set "EXPECT_SERIAL_VALUE="

if not exist "%PS_SCRIPT%" (
    echo GnirehtetFast.ps1 not found next to this launcher.
    goto FailAndPause
)

call :ParseArgs %*
if errorlevel 1 goto FailAndPause

call :ResolveAdb
if errorlevel 1 goto FailAndPause

if not defined HAS_SERIAL (
    call :SelectDevice
    if errorlevel 1 goto FailAndPause
)

if defined SELECTED_SERIAL (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%PS_SCRIPT%" -AdbExe "%ADB_EXE%" -Serial "%SELECTED_SERIAL%" -LaunchSource cmd-wrapper %*
) else (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%PS_SCRIPT%" -AdbExe "%ADB_EXE%" -LaunchSource cmd-wrapper %*
)
set "EXITCODE=%ERRORLEVEL%"

if not "%EXITCODE%"=="0" (
    echo.
    echo GnirehtetFast exited with code %EXITCODE%.
    call :FailAndPause %EXITCODE%
)

endlocal & exit /b 0

:ParseArgs
if "%~1"=="" exit /b 0

if defined EXPECT_SERIAL_VALUE (
    set "HAS_SERIAL=1"
    set "EXPECT_SERIAL_VALUE="
    shift
    goto ParseArgs
)

if /I "%~1"=="-Serial" (
    set "EXPECT_SERIAL_VALUE=1"
    shift
    goto ParseArgs
)

if /I "%~1"=="--serial" (
    set "EXPECT_SERIAL_VALUE=1"
    shift
    goto ParseArgs
)

if /I "%~1"=="-s" (
    set "EXPECT_SERIAL_VALUE=1"
    shift
    goto ParseArgs
)

shift
goto ParseArgs

:ResolveAdb
if exist "%ADB_EXE%" exit /b 0

for %%P in ("%SCRIPT_DIR%platform-tools\adb.exe") do (
    if exist "%%~fP" (
        set "ADB_EXE=%%~fP"
        exit /b 0
    )
)

for /f "delims=" %%A in ('where.exe adb 2^>nul') do (
    set "ADB_EXE=%%A"
    exit /b 0
)

echo adb.exe not found.
echo.
echo Looked first for a project-local adb at:
echo   %SCRIPT_DIR%platform-tools\adb.exe
echo.
echo Also could not find adb in PATH.
exit /b 1

:SelectDevice
set "DEVICE_COUNT=0"

for /f "skip=1 tokens=1,2" %%A in ('"%ADB_EXE%" devices 2^>nul') do (
    if "%%B"=="device" (
        set /a DEVICE_COUNT+=1
        set "DEVICE_!DEVICE_COUNT!=%%A"
    )
)

if "!DEVICE_COUNT!"=="0" (
    echo No online adb device found.
    echo.
    "%ADB_EXE%" devices
    exit /b 1
)

if "!DEVICE_COUNT!"=="1" (
    call set "SELECTED_SERIAL=%%DEVICE_1%%"
    echo Using the only detected device: !SELECTED_SERIAL!
    exit /b 0
)

echo Multiple adb devices detected:
for /L %%I in (1,1,!DEVICE_COUNT!) do call echo   %%I. %%DEVICE_%%I%%

:PromptDevice
set "USER_CHOICE="
set /p USER_CHOICE=Select device number [1-!DEVICE_COUNT!^]:

if not defined USER_CHOICE (
    echo Invalid selection.
    goto PromptDevice
)

set "NON_DIGIT="
for /f "delims=0123456789" %%A in ("!USER_CHOICE!") do set "NON_DIGIT=%%A"
if defined NON_DIGIT (
    echo Invalid selection.
    goto PromptDevice
)

set /a CHOICE_NUM=USER_CHOICE
if !CHOICE_NUM! LSS 1 (
    echo Invalid selection.
    goto PromptDevice
)
if !CHOICE_NUM! GTR !DEVICE_COUNT! (
    echo Invalid selection.
    goto PromptDevice
)

call set "SELECTED_SERIAL=%%DEVICE_!CHOICE_NUM!%%"
echo Using device: !SELECTED_SERIAL!
exit /b 0

:FailAndPause
set "FAIL_CODE=%~1"
if "%FAIL_CODE%"=="" set "FAIL_CODE=1"
echo.
pause
endlocal & exit /b %FAIL_CODE%

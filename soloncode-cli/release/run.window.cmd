@echo off
rem ===========================================================================
rem Solon Code CLI launcher (Windows): runs bin\soloncode-cli.jar web
rem
rem Keep this file PURE ASCII with CRLF line endings. cmd.exe reads a .cmd file
rem as ANSI (GBK on Chinese Windows), so UTF-8 Chinese comments turn into
rem garbage and can abort the script - the window then flashes and closes.
rem Chinese messages must come from the Java program, never from this file.
rem ===========================================================================

rem UTF-8 console, so the Chinese output of the Java program is readable.
chcp 65001 >nul 2>nul

setlocal

rem Double-clicking runs "cmd /c ""...\run.window.cmd" "" and the script name
rem appears in CMDCMDLINE. Typing the command in an existing window does not.
rem Use that to pause at the end, otherwise a failing start closes the window
rem before the message can be read.
set "DOUBLECLICK="
echo "%CMDCMDLINE%" | find /i "%~nx0" >nul
if not errorlevel 1 set "DOUBLECLICK=1"

title Solon Code CLI
set "RC=1"

set "JAR_FILE=%~dp0bin\soloncode-cli.jar"
if not exist "%JAR_FILE%" (
    echo [Error] JAR not found: %JAR_FILE%
    echo         Make sure bin\soloncode-cli.jar ships in the same package.
    goto :fail
)

rem Java lookup order:
rem   1. jdk\bin\java.exe next to this script (portable USB setups; read only).
rem   2. %USERPROFILE%\.soloncode\jdk (copied or downloaded by the installer,
rem      shared with the installed soloncode command).
rem   3. The java found on PATH.
rem   4. Otherwise run bin\jdk.ps1 ensure: it downloads OpenJDK (no prompt)
rem      into %USERPROFILE%\.soloncode\jdk.
rem Only the exact name "jdk" is recognized on purpose (no jdk* wildcard).
rem A JDK folder may not match this machine (copied from another OS), so each
rem one is probed with -version first. goto is used instead of ( ) blocks so a
rem path containing ")" such as "Program Files (x86)" cannot break parsing.
set "JAVA_EXE="
if not exist "%~dp0jdk\bin\java.exe" goto :no_package_jdk
"%~dp0jdk\bin\java.exe" -version >nul 2>nul
if errorlevel 1 goto :package_jdk_broken
rem A shipped JDK also becomes JAVA_HOME / PATH (existing portable convention).
set "JAVA_EXE=%~dp0jdk\bin\java.exe"
set "JAVA_HOME=%~dp0jdk"
set "PATH=%~dp0jdk\bin;%PATH%"
goto :java_ready
:package_jdk_broken
echo [Warn] %~dp0jdk cannot be executed, ignoring it.
:no_package_jdk
call :find_user_jdk
if defined JAVA_EXE goto :java_ready
where java >nul 2>nul
if errorlevel 1 goto :no_system_java
set "JAVA_EXE=java"
goto :java_ready
:no_system_java
if not exist "%~dp0bin\jdk.ps1" goto :java_missing
echo Java was not found. Preparing a Java runtime in .soloncode\jdk under your user profile ...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0bin\jdk.ps1" ensure
call :find_user_jdk
if defined JAVA_EXE goto :java_ready
:java_missing
echo [Error] java not found. Install Java 8 - 25, or rerun this script to download OpenJDK.
echo         Or unpack a JDK into the jdk directory next to this script.
goto :fail
:java_ready

rem JDK 24+ treats System.load as a restricted method; jansi loading its native
rem library then prints four "restricted method" WARNING lines. Passing
rem --enable-native-access=ALL-UNNAMED silences them. Flag name and value are
rem identical on JDK 17/21/24/25 (on 17/21 it is accepted as a no-op: JEP 472 only
rem warns from 24 on). JDK 16 and older (incl. 8/11) reject ALL-UNNAMED as an
rem unknown option and refuse to start, hence the probe below, not a version check.
set "NATIVE_ACCESS="
"%JAVA_EXE%" --enable-native-access=ALL-UNNAMED -version >nul 2>nul
if not errorlevel 1 set "NATIVE_ACCESS=--enable-native-access=ALL-UNNAMED"

"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 %NATIVE_ACCESS% -jar "%JAR_FILE%" web
set "RC=%ERRORLEVEL%"

:fail
if defined DOUBLECLICK (
    echo.
    echo Program exited with code %RC% - press any key to close this window.
    pause >nul
)
exit /b %RC%

rem Sets JAVA_EXE to %USERPROFILE%\.soloncode\jdk\bin\java.exe when it runs.
rem Only used to launch SolonCode: JAVA_HOME / PATH stay untouched, like the
rem installed soloncode command, so commands run for the user are unaffected.
:find_user_jdk
if not exist "%USERPROFILE%\.soloncode\jdk\bin\java.exe" exit /b 1
"%USERPROFILE%\.soloncode\jdk\bin\java.exe" -version >nul 2>nul
if not errorlevel 1 goto :user_jdk_ok
echo [Warn] %USERPROFILE%\.soloncode\jdk cannot be executed, ignoring it.
exit /b 1
:user_jdk_ok
set "JAVA_EXE=%USERPROFILE%\.soloncode\jdk\bin\java.exe"
exit /b 0

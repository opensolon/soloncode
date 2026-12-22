@echo off
rem Rebuilds ..\bin\SolonCodeWebHost.exe with the C# compiler of .NET Framework 4.x,
rem which ships with every supported Windows (10, 11, Server 2016+). Keep this file ASCII.
setlocal
set "CSC=%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if not exist "%CSC%" set "CSC=%WINDIR%\Microsoft.NET\Framework\v4.0.30319\csc.exe"
if not exist "%CSC%" (
    echo [Error] .NET Framework 4.x csc.exe not found
    exit /b 1
)
"%CSC%" /nologo /target:winexe /platform:anycpu /optimize+ ^
  /win32icon:"%~dp0..\bin\icons\soloncode.ico" ^
  /win32manifest:"%~dp0SolonCodeWebHost.manifest" ^
  /reference:System.Windows.Forms.dll /reference:System.Drawing.dll ^
  /out:"%~dp0..\bin\SolonCodeWebHost.exe" "%~dp0SolonCodeWebHost.cs"
exit /b %ERRORLEVEL%

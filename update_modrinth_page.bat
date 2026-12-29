@echo off
setlocal
cd /d "%~dp0"
rem Makes the Modrinth page (gallery, text) look like publish\page.json and publish\page.md. Nothing is changed until you type yes.
rem The token (MODRINTH_TOKEN) also needs "Write projects" and "Write versions" for this.

rem A terminal that was open before the token was saved does not have it yet
if not defined MODRINTH_TOKEN for /f "usebackq delims=" %%K in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('MODRINTH_TOKEN','User')"`) do set "MODRINTH_TOKEN=%%K"

echo === What would change on Modrinth, nothing has been changed yet ===
echo.
call "%~dp0gradlew.bat" -p publish previewPage -q <nul
if errorlevel 1 goto :fail

echo.
set ANSWER=
set /p ANSWER=Type yes to change the page, or press Enter to stop: 
if not defined ANSWER goto :stopped
set ANSWER=%ANSWER:"=%
if /i not "%ANSWER%"=="yes" goto :stopped

echo.
call "%~dp0gradlew.bat" -p publish updatePage -PconfirmPage=yes -q <nul
if errorlevel 1 goto :updatefail
echo.
echo See https://modrinth.com/mod/packet-spy
pause
exit /b 0

:stopped
echo Stopped, nothing was changed.
pause
exit /b 2

:updatefail
echo.
echo It stopped, see the message above. Steps marked Done are on Modrinth. Run this again to do the rest.
pause
exit /b 1

:fail
echo.
echo Stopped, nothing was changed. See the message above.
pause
exit /b 1

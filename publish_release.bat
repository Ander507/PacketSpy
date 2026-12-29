@echo off
setlocal
cd /d "%~dp0"
rem Releases the version in gradle.properties (mod_version) to Modrinth. Nothing is sent until you type the version number.
rem Needs the MODRINTH_TOKEN environment variable, see "Releasing" in README.md.
rem Safe to run again after a failure: jars that are already on Modrinth are skipped.

rem A terminal that was open before the token was saved does not have it yet
if not defined MODRINTH_TOKEN for /f "usebackq delims=" %%K in (`powershell -NoProfile -Command "[Environment]::GetEnvironmentVariable('MODRINTH_TOKEN','User')"`) do set "MODRINTH_TOKEN=%%K"

set VERSION=
for /f "tokens=2 delims==" %%V in ('findstr /b "mod_version=" gradle.properties') do set VERSION=%%V

echo === Is version %VERSION% ready? ===
call "%~dp0gradlew.bat" -p publish checkReady -q <nul
if errorlevel 1 goto :fail

echo.
echo === Testing, building and checking every jar (about 10 minutes) ===
call "%~dp0gradlew.bat" test -q <nul
if errorlevel 1 goto :fail
call "%~dp0check_versions.bat" nopause <nul
if errorlevel 1 goto :fail

echo.
echo === Preview, nothing has been sent yet ===
call "%~dp0gradlew.bat" -p publish preview -q <nul
if errorlevel 1 goto :fail

echo.
set ANSWER=
set /p ANSWER=Type %VERSION% to upload this to Modrinth, or press Enter to stop: 
if not defined ANSWER goto :stopped
set ANSWER=%ANSWER:"=%
if not "%ANSWER%"=="%VERSION%" goto :stopped

call "%~dp0gradlew.bat" -p publish upload -PconfirmUpload=%VERSION% <nul
if errorlevel 1 goto :uploadfail
echo.
echo Done: https://modrinth.com/mod/packet-spy/versions
pause
exit /b 0

:stopped
echo Stopped, nothing was uploaded.
pause
exit /b 2

:uploadfail
echo.
echo The upload stopped, see above. If it says 401 or "Invalid Authentication Credentials", the token is wrong, has expired
echo or may not create versions. To upload only what is still missing, without building again:
echo   gradlew -p publish upload -PconfirmUpload=%VERSION%
pause
exit /b 1

:fail
echo.
echo Stopped, nothing was uploaded. See the message above.
pause
exit /b 1

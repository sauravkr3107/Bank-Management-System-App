@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if not exist "bank\target\bank-1.0.0.jar" goto build
if not exist "assistant\target\assistant-1.0.0.jar" goto build
if not exist "reports\target\reports-1.0.0.jar" goto build
if not exist "planning\target\planning-1.0.0.jar" goto build
if not exist "delivery\target\delivery-1.0.0.jar" goto build
if not exist "guide\target\guide-1.0.0.jar" goto build
if not exist "insights\target\insights-1.0.0.jar" goto build
if not exist "triage\target\triage-1.0.0.jar" goto build
if not exist "receipts\target\receipts-1.0.0.jar" goto build
if not exist "quotes\target\quotes-1.0.0.jar" goto build
if not exist "calendar\target\calendar-1.0.0.jar" goto build
if not exist "support\target\support-1.0.0.jar" goto build
if not exist "split\target\split-1.0.0.jar" goto build
if not exist "netting\target\netting-1.0.0.jar" goto build
goto launch
:build
call mvnw.cmd package
if errorlevel 1 goto failed
:launch
echo Starting Crest Bank. Keep this window open. Press Ctrl+C to stop.
java -Dcrest.open-browser=true "@crest.args"
if not errorlevel 1 exit /b 0
:failed
echo Crest Bank could not start. Check the messages above and README.md.
pause
exit /b 1

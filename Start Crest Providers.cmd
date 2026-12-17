@echo off
setlocal
cd /d "%~dp0" || exit /b 1
if not exist "bank\target\bank-1.0.0.jar" (
  call mvnw.cmd package
  if errorlevel 1 goto failed
)
java -Dcrest.providers=true -Dcrest.open-browser=true "@crest.args"
if not errorlevel 1 exit /b 0
:failed
echo Provider setup stopped. If Crest is running, stop it before using this launcher.
pause
exit /b 1

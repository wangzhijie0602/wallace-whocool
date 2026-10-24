@echo off
setlocal EnableExtensions DisableDelayedExpansion

pushd "%~dp0"
if errorlevel 1 exit /b 1

call "%~dp0gradlew.bat" bootRun --console=plain %*
set "TASK_EXIT_CODE=%ERRORLEVEL%"

popd
exit /b %TASK_EXIT_CODE%

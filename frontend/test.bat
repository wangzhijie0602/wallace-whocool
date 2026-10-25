@echo off
setlocal EnableExtensions DisableDelayedExpansion
set "TASK_EXIT_CODE=1"
set "TASK_PUSHED="

pushd "%~dp0"
if errorlevel 1 goto directoryError
set "TASK_PUSHED=1"

where node >nul 2>&1
if errorlevel 1 goto missingNode
where pnpm >nul 2>&1
if errorlevel 1 goto missingPnpm
if not exist "node_modules\.modules.yaml" goto missingDependencies

echo Running TypeScript checks. No unit test runner is configured yet.
call pnpm run typecheck %*
set "TASK_EXIT_CODE=%ERRORLEVEL%"
goto finish

:directoryError
echo [ERROR] Unable to open the frontend directory.
goto finish

:missingNode
echo [ERROR] Node.js is not available in PATH.
echo Install Node.js 24 and reopen the terminal or File Explorer.
goto finish

:missingPnpm
echo [ERROR] pnpm is not available in PATH.
echo Install pnpm 11.25.0 and reopen the terminal or File Explorer.
goto finish

:missingDependencies
echo [ERROR] Frontend dependencies are missing.
echo Run: pnpm install --frozen-lockfile
goto finish

:finish
if defined TASK_PUSHED popd
if not "%TASK_EXIT_CODE%"=="0" (
    echo.
    echo [ERROR] Command failed with exit code %TASK_EXIT_CODE%.
    if not defined CI if not defined WALLACE_NO_PAUSE pause
)
exit /b %TASK_EXIT_CODE%

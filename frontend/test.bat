@echo off
setlocal EnableExtensions DisableDelayedExpansion
set "TASK_EXIT_CODE=1"
set "TASK_PUSHED="
set "TASK_ERROR_REASON="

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
set "TASK_ERROR_REASON=directory"
goto finish

:missingNode
set "TASK_ERROR_REASON=node"
goto finish

:missingPnpm
set "TASK_ERROR_REASON=pnpm"
goto finish

:missingDependencies
set "TASK_ERROR_REASON=dependencies"
goto finish

:finish
if defined TASK_PUSHED popd
if not "%TASK_EXIT_CODE%"=="0" (
    echo.
    set "TASK_ERROR_SCRIPT=%~dp0report-task-error.ps1"
    "%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -Command "& ([scriptblock]::Create([IO.File]::ReadAllText($env:TASK_ERROR_SCRIPT)))"
    if not defined CI if not defined WALLACE_NO_PAUSE pause
)
exit /b %TASK_EXIT_CODE%

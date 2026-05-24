@echo off
setlocal

rem Create a desktop shortcut named "NaviEaver" pointing to navieaver.exe in this folder.
rem Icon is taken from navieaver.exe (already PE-patched with the NaviEaver icon).

set "SCRIPT_DIR=%~dp0"
set "EXE_PATH=%SCRIPT_DIR%navieaver.exe"

if not exist "%EXE_PATH%" (
    echo.
    echo ERROR: navieaver.exe not found in this folder.
    echo Expected at: %EXE_PATH%
    echo Please run this script from the unzipped navieaver folder.
    echo.
    pause
    exit /b 1
)

echo Creating NaviEaver shortcut on your Desktop...

powershell -NoProfile -ExecutionPolicy Bypass -Command "$ws = New-Object -ComObject WScript.Shell; $s = $ws.CreateShortcut([System.IO.Path]::Combine([Environment]::GetFolderPath('Desktop'), 'NaviEaver.lnk')); $s.TargetPath = '%EXE_PATH%'; $s.WorkingDirectory = '%SCRIPT_DIR:~0,-1%'; $s.IconLocation = '%EXE_PATH%,0'; $s.Description = 'NaviEaver - Powered by DBeaver'; $s.Save()"

if errorlevel 1 (
    echo.
    echo Failed to create the shortcut. Try running as Administrator.
    echo.
    pause
    exit /b 1
)

echo.
echo Done. A shortcut named "NaviEaver" has been created on your Desktop.
echo.
pause
endlocal

@echo off
title S!pad PC Receiver v2.0
color 0B
echo ============================================================
echo              S!pad PC Receiver v2.0 Launcher
echo ============================================================
echo.

where python >nul 2>nul
if %ERRORLEVEL% NEQ 0 (
    echo [ERROR] Python 3 is not installed or not in PATH.
    echo Please install Python 3 from https://www.python.org/downloads/
    echo ^(Make sure to check "Add Python to PATH" during install!^)
    pause
    exit /b 1
)

python -c "import vgamepad" >nul 2>nul
if %ERRORLEVEL% NEQ 0 (
    echo [*] Installing vgamepad ^(Xbox 360 / DualShock 4 virtual controller driver^)...
    pip install vgamepad
    echo.
    echo [NOTE] If games don't detect the virtual controller yet, also install ViGEmBus driver
    echo        or switch to "Keyboard & Mouse" mode inside the S!pad PC Receiver window!
    echo.
)

echo [*] Starting S!pad PC Receiver...
python "%~dp0spad_pc_receiver.py"
pause

@echo off
chcp 65001 >nul
title Сборка PulseDeckHost.exe
cd /d "%~dp0"

if not exist ".venv" (
    python -m venv .venv
)
call ".venv\Scripts\activate.bat"
pip install --quiet -r requirements.txt pyinstaller

echo [PulseDeck] Собираю PulseDeckHost.exe...
pyinstaller --noconfirm --onefile --windowed --name "PulseDeckHost" pulsedeck_host_app.py

echo.
echo [PulseDeck] Готово! Файл создан в: dist\PulseDeckHost.exe
pause

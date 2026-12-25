@echo off
chcp 65001 >nul
title PulseDeck PC Host
cd /d "%~dp0"

where python >nul 2>nul
if errorlevel 1 (
    echo [PulseDeck] Python не найден! Установите Python 3.10+ с https://www.python.org/downloads/
    echo Обязательно отметьте "Add Python to PATH".
    pause
    exit /b 1
)

if not exist ".venv" (
    echo [PulseDeck] Создаю виртуальное окружение...
    python -m venv .venv
)

call ".venv\Scripts\activate.bat"
echo [PulseDeck] Проверяю зависимости...
pip install --quiet --upgrade pip
pip install --quiet -r requirements.txt

echo [PulseDeck] Запускаю PulseDeck PC Host...
python pulsedeck_host_app.py
if errorlevel 1 pause

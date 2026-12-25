#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"

if ! command -v python3 >/dev/null 2>&1; then
  echo "[PulseDeck] python3 не найден. Установите Python 3.10+."
  exit 1
fi

if [ ! -d ".venv" ]; then
  echo "[PulseDeck] Создаю виртуальное окружение..."
  python3 -m venv .venv
fi

source .venv/bin/activate
echo "[PulseDeck] Проверяю зависимости..."
pip install --quiet -r requirements.txt
echo "[PulseDeck] Запускаю PulseDeck PC Host..."
python3 pulsedeck_host_app.py

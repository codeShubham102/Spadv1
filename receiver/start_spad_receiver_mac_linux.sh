#!/usr/bin/env bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
echo "============================================================"
echo "             S!pad PC Receiver v2.0 Launcher"
echo "============================================================"

if ! command -v python3 >/dev/null 2>&1; then
  echo "[ERROR] python3 is required. Please install Python 3 first."
  exit 1
fi

if ! python3 -c "import pynput" >/dev/null 2>&1; then
  echo "[*] Optional: Installing pynput for Keyboard & Mouse mode..."
  python3 -m pip install --user pynput || true
fi

echo "[*] Starting S!pad PC Receiver..."
python3 "$SCRIPT_DIR/spad_pc_receiver.py" "$@"

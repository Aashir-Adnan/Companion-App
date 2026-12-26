#!/bin/sh
# usage: shoot-live.sh name "hash" -> desktop/live/name.png (real desktop/ui in a stubbed-Tauri harness, 420x640 viewport)
cd "$(dirname "$0")"; mkdir -p desktop/live
/opt/brave-bin/brave --headless=new --no-sandbox --disable-gpu --hide-scrollbars --force-device-scale-factor=${DPR:-1} --virtual-time-budget=8000 --window-size=420,640 --screenshot=$PWD/desktop/live/$1.png "http://localhost:${PORT:-8791}/design/previews/desktop-live.html#$2" >/dev/null 2>&1

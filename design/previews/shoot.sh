#!/bin/sh
# usage: shoot.sh name "hash" [WxH]  -> desktop/name.png
cd "$(dirname "$0")"
/opt/brave-bin/brave --headless=new --no-sandbox --disable-gpu --hide-scrollbars --virtual-time-budget=6000 --window-size=${3:-420,672} --screenshot=$PWD/desktop/$1.png "file://$PWD/desktop.html#frame=1&$2" >/dev/null 2>&1

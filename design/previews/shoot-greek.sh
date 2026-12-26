#!/bin/sh
# usage: PORT=8795 shoot-greek.sh -> desktop/live/greek/<state>.png (convert to .webp before committing), every desktop state through the stubbed-Tauri harness (serve the repo root on $PORT first)
cd "$(dirname "$0")"; mkdir -p desktop/live/greek
while read -r name hash; do [ -n "$name" ] && ./shoot-live.sh "greek/$name" "$hash"; done <<'S'
01-welcome seen=0&phones=0
02-home sd=connected
03-home-phone-offline conn=0
04-home-no-phones phones=0
05-home-update upd=1
06-home-update-installing upd=busy
07-home-update-failed upd=fail
08-home-bt-starting bt=wait
09-home-bt-off bt=off
10-home-bt-error bt=error
11-home-no-adapter bt=no-adapter
12-home-sd-external-off sd=disabled
13-home-sd-not-running sd=not-running
14-home-secure-failed secure=1&conn=0
15-pop-sd pop=sd
16-pop-failure bt=error&pop=listen
17-pop-waiting-phone conn=0&pop=phone
18-pop-usb pop=usb
19-pair go=pair
20-pair-expired go=pair&pair=expired
21-pair-success go=pair&pair=success
22-pair-bt-off bt=off&go=pair
23-pair-bt-error bt=error&go=pair
24-pair-no-adapter bt=no-adapter&go=pair
25-pair-secure-failed secure=1&conn=0&go=pair
26-bt-details-error bt=error&screen=bt
27-bt-details-off bt=off&screen=bt
28-bt-details-ready screen=bt
29-guide-1-app gstep=1
30-guide-2-sounddeck-off gstep=2&sd=disabled
31-guide-2-sounddeck-ok gstep=2
32-guide-3-scan gstep=3
33-guide-3-bt-off gstep=3&bt=off
34-guide-4-tap gstep=4
35-guide-4-works gstep=4&press=1
36-settings go=settings
38-wifi-home via=wifi
39-wifi-phone-on-bluetooth via=bluetooth
40-wifi-not-advertised wifi=noadv&via=bluetooth
41-wifi-no-network wifi=no-adapter&via=bluetooth
42-wifi-firewall-no-rule fw=no-rule&via=bluetooth
43-wifi-firewall-blocked fw=blocked&via=bluetooth
44-wifi-public-network fw=public-network&via=bluetooth
45-wifi-only-bt-off bt=off&via=wifi
46-pop-adapter-on-wifi bt=off&pop=adapter
47-wifi-off-no-phone wifi=off&phones=0
37-settings-mock go=settings&mock=1
S

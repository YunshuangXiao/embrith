#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# embrith file share switch (no Android needed): starts and stops the LAN file server bin/kshare (source: src/kshare.c).
# Usage: share-toggle.sh on | off | status | url | qr OUT.png [SCALE]
#   status: prints 1 (running) or 0.   url: prints http://<wifi ip>:<port>/<token>/ (exit 1 when not running or no Wi-Fi address).
#   qr: writes the address as a QR code (PNG, SCALE px per module, default 12).
# The root folder is /mnt/us (the folder "system" is never served). Port and idle time are read from $S/share.conf (lines PORT=8765 and IDLE=900;
# IDLE is the number of seconds without a request after which the server stops, 0 = never). A new random token is made at every start.
# bin/kshare is copied to tmpfs first: the user storage has no execute bit.
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH

D=${EMBRITH_DIR:-$(cd "$(dirname "$0")/../.." && pwd)}   # program folder (bin, modules)
S=${EMBRITH_USER:-/mnt/us/embrith}                         # user folder (share.conf, logs)
RUN=/var/tmp/embrith-share
CONF=$S/share.conf
PORT=$(sed -n 's/^PORT=\([0-9][0-9]*\)$/\1/p' "$CONF" 2>/dev/null | head -n 1)
IDLE=$(sed -n 's/^IDLE=\([0-9][0-9]*\)$/\1/p' "$CONF" 2>/dev/null | head -n 1)
[ -n "$PORT" ] && [ "$PORT" -ge 1 ] && [ "$PORT" -le 65535 ] || PORT=8765
[ -n "$IDLE" ] || IDLE=900

is_running() {
  pid=$(cat "$RUN/pid" 2>/dev/null)
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null && grep -q kshare "/proc/$pid/cmdline" 2>/dev/null
}
wifi_ip() { ifconfig wlan0 2>/dev/null | sed -n 's/.*inet addr:\([0-9.]*\).*/\1/p' | head -n 1; }

case "$1" in
  on)
    is_running && exit 0
    [ -f "$D/bin/kshare" ] || { echo "kshare: $D/bin/kshare is missing" >&2; exit 1; }
    mkdir -p "$RUN" "$S/logs" || exit 1
    cp "$D/bin/kshare" "$RUN/kshare" && chmod 755 "$RUN/kshare" || exit 1
    tok=$(head -c 8 /dev/urandom | od -An -tx1 | tr -d ' \n')
    [ "${#tok}" = 16 ] || exit 1
    echo "$tok" > "$RUN/token"
    setsid "$RUN/kshare" --port "$PORT" --root /mnt/us --token "$tok" --page "$D/modules/lib/kshare.html" --idle "$IDLE" >> "$S/logs/share.log" 2>&1 < /dev/null &
    echo $! > "$RUN/pid"
    sleep 1
    is_running || { rm -f "$RUN/pid" "$RUN/token"; echo "kshare: did not start (port $PORT in use? see $S/logs/share.log)" >&2; exit 1; }
    ;;
  off)
    pid=$(cat "$RUN/pid" 2>/dev/null)
    [ -n "$pid" ] && kill "$pid" 2>/dev/null
    rm -f "$RUN/pid" "$RUN/token" "$RUN/qr.png"
    ;;
  status)
    if is_running; then echo 1; else echo 0; fi
    ;;
  url)
    is_running || exit 1
    ip=$(wifi_ip); [ -n "$ip" ] || exit 1
    echo "http://$ip:$PORT/$(cat "$RUN/token")/"
    ;;
  qr)
    [ -n "$2" ] || exit 2
    u=$(sh "$0" url) && [ -n "$u" ] || exit 1
    "$RUN/kshare" qr "$u" "$2" "${3:-12}" >/dev/null
    ;;
  *)
    echo "usage: $0 on|off|status|url|qr" >&2; exit 2 ;;
esac

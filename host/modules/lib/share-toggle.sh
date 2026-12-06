#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# embrith file share switch (no Android needed): starts and stops the LAN file server bin/kshare (source: src/kshare.c).
# Usage: share-toggle.sh on | off | status | url | qr OUT.png [SCALE] | pw VALUE | haspw | port N | idle SECONDS | conf
#   pw: sets the password (the code in the address; 8 to 32 letters or digits, not a simple one: exit 3) in $S/share.conf as TOKEN=, "-" clears it (random at every start); restarts a running server.
#   haspw: prints 1 when a password is set (a hand-written TOKEN that is too simple does not count: it is ignored at the start).
#   port: sets PORT in $S/share.conf (1024 to 65535). idle: sets IDLE (0 = never, or 60 to 86400 seconds). Both restart a running server.   conf: prints "PORT IDLE".
#   status: prints 1 (running) or 0.   url: prints http://<wifi ip>:<port>/<token>/ (exit 1 when not running or no Wi-Fi address).
#   qr: writes the address as a QR code (PNG, SCALE px per module, default 12).
# The root folder is /mnt/us (the folder "system" is never served). Port and idle time are read from $S/share.conf (lines PORT=8765 and IDLE=900;
# IDLE is the number of seconds without a request after which the server stops, 0 = never). TOKEN=... is the password chosen by the user (the code in the address);
# without it a new random token is made at every start.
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

# 0 (true) when the password is too simple: fewer than 4 different characters, a run of the alphabet, the digits or a keyboard row (also backwards), or a common one
weak() {
  l=$(printf '%s' "$1" | tr 'A-Z' 'a-z')
  n=$(printf '%s' "$l" | sed 's/./&\n/g' | sort -u | grep -c .)
  [ "$n" -ge 4 ] || return 0
  case "01234567890123456789012345678901:98765432109876543210987654321098:abcdefghijklmnopqrstuvwxyz:zyxwvutsrqponmlkjihgfedcba:qwertyuiopasdfghjklzxcvbnm:mnbvcxzlkjhgfdsapoiuytrewq:1q2w3e4r5t6y7u8i9o0p:1qaz2wsx3edc4rfv" in *"$l"*) return 0 ;; esac
  case "$l" in
    password|password1|password12|password123|passw0rd|p4ssw0rd|admin123|admin1234|administrator|letmein1|letmein12|welcome1|welcome12|welcome123|iloveyou|iloveyou1|qwer1234|qwerty123|qwerty1234|abc12345|abc123456|a1b2c3d4|12341234|12121212|11223344|kindle123|kindle1234|kindle12345|embrith1|embrith12|embrith123|embrith1234|embrithpw) return 0 ;;
  esac
  return 1
}
# setconf KEY VALUE: writes KEY=VALUE in share.conf, the other lines stay (the file is private: it holds TOKEN)
setconf() {
  mkdir -p "$S" || return 1
  { grep -v "^$1=" "$CONF" 2>/dev/null; echo "$1=$2"; } > "$CONF.new" && mv "$CONF.new" "$CONF" || return 1
  chmod 600 "$CONF" 2>/dev/null
  return 0
}
is_running() {
  pid=$(cat "$RUN/pid" 2>/dev/null)
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null && grep -q kshare "/proc/$pid/cmdline" 2>/dev/null
}
wifi_ip() { ifconfig wlan0 2>/dev/null | sed -n 's/.*inet addr:\([0-9.]*\).*/\1/p' | head -n 1; }
# firewall: some models (Colorsoft) drop incoming connections by default, so the port is opened while the server runs (the opened port is kept in $RUN/fwport)
fw_add() {
  command -v iptables >/dev/null 2>&1 || return 0
  iptables -C INPUT -p tcp --dport "$1" -m conntrack --ctstate NEW,ESTABLISHED -j ACCEPT 2>/dev/null ||
    iptables -A INPUT -p tcp --dport "$1" -m conntrack --ctstate NEW,ESTABLISHED -j ACCEPT
  echo "$1" > "$RUN/fwport"
}
fw_del() {
  fp=$(cat "$RUN/fwport" 2>/dev/null)
  [ -n "$fp" ] || return 0
  command -v iptables >/dev/null 2>&1 && while iptables -D INPUT -p tcp --dport "$fp" -m conntrack --ctstate NEW,ESTABLISHED -j ACCEPT 2>/dev/null; do :; done
  rm -f "$RUN/fwport"
}

case "$1" in
  on)
    is_running && exit 0
    [ -f "$D/bin/kshare" ] || { echo "kshare: $D/bin/kshare is missing" >&2; exit 1; }
    mkdir -p "$RUN" "$S/logs" || exit 1
    cp "$D/bin/kshare" "$RUN/kshare" && chmod 755 "$RUN/kshare" || exit 1
    tok=$(sed -n 's/^TOKEN=\([A-Za-z0-9]\{8,32\}\)$/\1/p' "$CONF" 2>/dev/null | head -n 1)
    if [ -n "$tok" ] && weak "$tok"; then echo "kshare: TOKEN in $CONF is too simple, a random one is used" >> "$S/logs/share.log"; tok=; fi
    [ -n "$tok" ] || tok=$(head -c 8 /dev/urandom | od -An -tx1 | tr -d ' \n')
    [ "${#tok}" -ge 8 ] || exit 1
    echo "$tok" > "$RUN/token"
    # the device name of the settings (Settings, System, Device info; an Android preference, read from the Kindle side) for the page header
    nm=$(sed -n 's/.*<string name="device_name">\([^<]*\)<\/string>.*/\1/p' "$D/data/user_de/0/com.embrith.home/shared_prefs/embrith.xml" 2>/dev/null | head -n 1 | sed 's/&lt;/</g; s/&gt;/>/g; s/&quot;/"/g; s/&apos;/'"'"'/g; s/&amp;/\&/g')
    [ -n "$nm" ] || nm=Kindle
    setsid "$RUN/kshare" --port "$PORT" --root /mnt/us --token "$tok" --page "$D/modules/lib/kshare.html" --idle "$IDLE" --name "$nm" >> "$S/logs/share.log" 2>&1 < /dev/null &
    echo $! > "$RUN/pid"
    fw_add "$PORT"
    # when the server ends by itself (idle time), close the port again; a restart (other pid in the pid file) keeps it
    setsid sh "$0" _watch "$!" >/dev/null 2>&1 < /dev/null &
    sleep 1
    is_running || { fw_del; rm -f "$RUN/pid" "$RUN/token"; echo "kshare: did not start (port $PORT in use? see $S/logs/share.log)" >&2; exit 1; }
    ;;
  off)
    pid=$(cat "$RUN/pid" 2>/dev/null)
    [ -n "$pid" ] && kill "$pid" 2>/dev/null
    fw_del
    rm -f "$RUN/pid" "$RUN/token" "$RUN/qr.png"
    ;;
  _watch)
    while kill -0 "$2" 2>/dev/null; do sleep 5; done
    cur=$(cat "$RUN/pid" 2>/dev/null)
    if [ -z "$cur" ] || [ "$cur" = "$2" ]; then fw_del; rm -f "$RUN/pid" "$RUN/token" "$RUN/qr.png"; fi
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
  haspw)
    tok=$(sed -n 's/^TOKEN=\([A-Za-z0-9]\{8,32\}\)$/\1/p' "$CONF" 2>/dev/null | head -n 1)
    if [ -n "$tok" ] && ! weak "$tok"; then echo 1; else echo 0; fi
    ;;
  pw)
    v=$2
    [ "$v" = "-" ] && v=
    if [ -n "$v" ]; then printf '%s' "$v" | grep -Eq '^[A-Za-z0-9]{8,32}$' || { echo "kshare: the password needs 8 to 32 letters or digits" >&2; exit 2; }; fi
    if [ -n "$v" ] && weak "$v"; then echo "kshare: the password is too simple, choose another one" >&2; exit 3; fi
    mkdir -p "$S" || exit 1
    { grep -v '^TOKEN=' "$CONF" 2>/dev/null; [ -n "$v" ] && echo "TOKEN=$v"; } > "$CONF.new"
    mv "$CONF.new" "$CONF" || exit 1
    chmod 600 "$CONF" 2>/dev/null
    if is_running; then sh "$0" off; sh "$0" on; fi
    ;;
  port)
    printf '%s' "$2" | grep -Eq '^[0-9]{4,5}$' && [ "$2" -ge 1024 ] && [ "$2" -le 65535 ] || { echo "kshare: the port needs a number from 1024 to 65535" >&2; exit 2; }
    setconf PORT "$2" || exit 1
    if is_running; then sh "$0" off; sh "$0" on; fi
    ;;
  idle)
    printf '%s' "$2" | grep -Eq '^[0-9]{1,5}$' && { [ "$2" -eq 0 ] || { [ "$2" -ge 60 ] && [ "$2" -le 86400 ]; }; } || { echo "kshare: idle needs 0 or 60 to 86400 seconds" >&2; exit 2; }
    setconf IDLE "$2" || exit 1
    if is_running; then sh "$0" off; sh "$0" on; fi
    ;;
  conf)
    echo "$PORT $IDLE"
    ;;
  *)
    echo "usage: $0 on|off|status|url|qr|pw|haspw|port|idle|conf" >&2; exit 2 ;;
esac

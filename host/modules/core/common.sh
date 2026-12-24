# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# host/core/common.sh - helpers shared by every module: logging, container access, small utilities.
# Sourced by host/embrith.sh. Needs ST (state dir) from embrith.sh.

say() { echo "[embrith] $(date +%H:%M:%S) $*"; }

die() { echo "[embrith] ERROR: $*" >&2; exit 1; }

init_pid() { [ -f "$ST/init.pid" ] && cat "$ST/init.pid"; }

alive() { p=$(init_pid); [ -n "$p" ] && [ -d "/proc/$p" ]; }

ct_preload() {
  [ "$(cat "$ST/binder_ver" 2>/dev/null)" = 7 ] || return 1
  _p=$(init_pid); [ -n "$_p" ] || return 1
  _r="/proc/$_p/root"
  if [ -f "$_r/sbin/libkindlebinder.so" ]; then
    printf '%s' '/sbin/libkindlebinder.so:/system/lib/libkindleashmem.so'
  elif [ -f "$_r/system/lib/libkindlebinder.so" ]; then
    printf '%s' '/system/lib/libkindlebinder.so:/system/lib/libkindleashmem.so'
  else
    return 1
  fi
}

# Which namespaces the container got (container.sh writes $ST/ns_mode at start):
#   full = mount + UTS + IPC + net + PID (normal kernels)
#   mnt  = mount only: Kindle firmware 5.17.1 on kernels without CONFIG_NAMESPACES (unshare -u/-i/-n/-p returns EINVAL).
#          Android is then not PID 1 and has no network namespace of its own; container.sh, net.sh and enter.sh adapt to that.
ns_mode() { cat "$ST/ns_mode" 2>/dev/null; }
ct_ns_opts() { if [ "$(ns_mode)" = mnt ]; then echo "-m"; else echo "-m -u -i -n -p"; fi; }
# Probe with a real unshare call in a child, never in the current shell: full / mnt / none.
ns_mode_probe() {
  if [ ! -e /proc/self/ns/pid ]; then
    if unshare -m -f true 2>/dev/null; then echo mnt; else echo none; fi
  elif unshare -m -p -i -u -n -f true 2>/dev/null; then
    echo full
  elif unshare -m -f true 2>/dev/null; then
    echo mnt
  else
    echo none
  fi
}

in_ct() {
  if _lp=$(ct_preload); then
    nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- /system/bin/env "LD_PRELOAD=$_lp" "$@"
  else
    nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- "$@"
  fi
}

ct_sh() {
  # pm/am/settings are app_process wrappers: they need the same env init gives to services
  BCP=$(sed -n 's/.*export BOOTCLASSPATH //p' "/proc/$(init_pid)/root/init.environ.rc" 2>/dev/null | head -n1)
  in_ct /system/bin/sh -c "export ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/sdcard PATH=/system/bin:/system/xbin BOOTCLASSPATH=$BCP; $*"
}

# Interactive shell in the container with the same environment as ct_sh (plus /vendor/bin).
ct_shell() {
  BCP=$(sed -n 's/.*export BOOTCLASSPATH //p' "/proc/$(init_pid)/root/init.environ.rc" 2>/dev/null | head -n1)
  in_ct /system/bin/sh -c "export ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/sdcard PATH=/system/bin:/system/xbin:/vendor/bin BOOTCLASSPATH=$BCP; exec /system/bin/sh"
}

# Install an apk that was picked in the launcher (embrith > more > General > Install app, or the "+" on an empty desktop).
# The launcher sees the Kindle's user storage as /dev/kindle; the answer goes to ctl/install_result: busy / ok / fail: <reason>
ct_sh_t() {            # like ct_sh, with a time limit in seconds: ct_sh_t 240 'pm install ...'
  t=$1; shift
  BCP=$(sed -n 's/.*export BOOTCLASSPATH //p' "/proc/$(init_pid)/root/init.environ.rc" 2>/dev/null | head -n1)
  if _lp=$(ct_preload); then
    timeout "$t" nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- /system/bin/env "LD_PRELOAD=$_lp" /system/bin/sh -c "export ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/sdcard PATH=/system/bin:/system/xbin BOOTCLASSPATH=$BCP; $*"
  else
    timeout "$t" nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- /system/bin/sh -c "export ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/sdcard PATH=/system/bin:/system/xbin BOOTCLASSPATH=$BCP; $*"
  fi
}

ct_sh_long() {
  BCP=$(sed -n 's/.*export BOOTCLASSPATH //p' "/proc/$(init_pid)/root/init.environ.rc" 2>/dev/null | head -n1)
  in_ct_long /system/bin/sh -c "export ANDROID_ROOT=/system ANDROID_DATA=/data ANDROID_ASSETS=/system/app ANDROID_STORAGE=/storage EXTERNAL_STORAGE=/sdcard PATH=/system/bin:/system/xbin BOOTCLASSPATH=$BCP; $*"
}

in_ct_long() {
  if _lp=$(ct_preload); then
    timeout 25 nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- /system/bin/env "LD_PRELOAD=$_lp" "$@"
  else
    timeout 25 nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- "$@"
  fi
}

in_ct_t() {
  if _lp=$(ct_preload); then
    timeout 5 nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- /system/bin/env "LD_PRELOAD=$_lp" "$@"
  else
    timeout 5 nsenter -t "$(init_pid)" $(ct_ns_opts) -r -w -- "$@"
  fi
}

# ---- warmth schedule (our own, like the Kindle's "schedule"): ctl/conf AMBER_SCHED=1, AMBER_ON / AMBER_OFF = HHMM, AMBER_LEVEL 0..24.
# Inside the window the warmth is set to AMBER_LEVEL (the level before is kept in $ST/amber_prev and restored when the window ends).
conf_val() { sed -n "s/^$1=//p" "$K_CTL/conf" 2>/dev/null | tr -dc '0-9'; }
conf_put() { # KEY VALUE: ctl/conf (set_sync moves it into the settings table)
  [ -f "$K_CTL/conf" ] || return 0
  grep -v "^$1=" "$K_CTL/conf" > "$K_CTL/conf.tmp" 2>/dev/null; printf '%s=%s\n' "$1" "$2" >> "$K_CTL/conf.tmp" && mv "$K_CTL/conf.tmp" "$K_CTL/conf"
}

# 启动前进度页的延续: update.sh 写 $ST/page (已用的最后一行), 这里在下一行画英文文字并推进底部进度条; kdispd 的启动画面出现后 page_end 删除标记
# $1 = 文字, $2 = 百分比. 标记超过 120 秒视为过期
page_line() {
  [ -f "$ST/page" ] && [ -x "$FBINK" ] || return 0
  pg_t=$(stat -c %Y "$ST/page" 2>/dev/null); case "$pg_t" in ''|*[!0-9]*) return 0 ;; esac
  [ $(( $(date +%s) - pg_t )) -lt 120 ] || { rm -f "$ST/page"; return 0; }
  pg_r=$(cat "$ST/page" 2>/dev/null); case "$pg_r" in ''|*[!0-9]*) return 0 ;; esac
  pg_r=$((pg_r + 2)); echo "$pg_r" > "$ST/page"
  "$FBINK" -q -y "$pg_r" "$1" >/dev/null 2>&1
  "$FBINK" -q -y -3 -P "$2" >/dev/null 2>&1
}
page_end() { rm -f "$ST/page"; }
# boot progress for the splash bar (ctl/progress, 0..100)
progress() { [ -d "$K_CTL" ] || return 0; echo "$1" > "$K_CTL/progress.tmp" 2>/dev/null && chmod 666 "$K_CTL/progress.tmp" 2>/dev/null && mv "$K_CTL/progress.tmp" "$K_CTL/progress" 2>/dev/null; }

# processes of the container as seen from the host (needs no nsenter).
# full mode: compare pid-namespace links. mnt mode (no PID namespace): the freezer group every container process is started in
# (power/sleep.sh), with the mount-namespace link as the fallback.
ct_ps() {
  p=$(init_pid); [ -n "$p" ] && [ -d "/proc/$p" ] || { echo "(no container)"; return; }
  if [ "$(ns_mode)" = mnt ]; then
    NSM=$(readlink "/proc/$p/ns/mnt" 2>/dev/null)
    pids=$(cat "$FZ/tasks" 2>/dev/null)
    [ -n "$pids" ] || pids=$(for d in /proc/[0-9]*; do [ "$(readlink "$d/ns/mnt" 2>/dev/null)" = "$NSM" ] && echo "${d#/proc/}"; done)
  else
    NS=$(readlink "/proc/$p/ns/pid" 2>/dev/null)
    [ -n "$NS" ] || { echo "(no container)"; return; }
    pids=$(for d in /proc/[0-9]*; do [ "$(readlink "$d/ns/pid" 2>/dev/null)" = "$NS" ] && echo "${d#/proc/}"; done)
  fi
  for pid in $pids; do
    printf '%s %s rss=%skB %s\n' "$pid" "$(cat "/proc/$pid/comm" 2>/dev/null)" "$(awk '/VmRSS/{print $2}' "/proc/$pid/status" 2>/dev/null)" "$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null | cut -c1-90)"
  done
}

# the Kindle's own kernel chatter (touch, battery, moisture sensor...) would drown Android's init messages
cmd_log() { dmesg | grep -Ev "healthd: battery|detect_moist|moist_det|max20342|cc_int|cc_status|res_int2|Finite/Open|\[ktch\]|peak:|wdtk|bd71827|opt3001" | tail -n 300; }

# The debug logs of the daemons live in memory ($LOGD = $ST/ring) unless LOG_FILE=1, and they are size-limited: a *.log over 160 KB is cut to
# its last 80 KB (in place, same inode: the writers keep appending; the first, cut line is dropped), and the whole folder stays under 1.5 MB.
# Called by the watchdog every 5 minutes.
ring_trim() {
  [ "$LOG_FILE" = 1 ] && return 0
  for rt_f in "$LOGD"/*.log; do
    [ -f "$rt_f" ] || continue
    rt_s=$(wc -c < "$rt_f" 2>/dev/null); [ "${rt_s:-0}" -gt 163840 ] || continue
    tail -c 81920 "$rt_f" | sed 1d > "$rt_f.cut" && cat "$rt_f.cut" > "$rt_f"; rm -f "$rt_f.cut"
  done
  rt_k=$(du -sk "$LOGD" 2>/dev/null | cut -f1)
  if [ "${rt_k:-0}" -gt 1536 ]; then       # still too much: every log to its last 32 KB
    for rt_f in "$LOGD"/*.log; do
      [ -f "$rt_f" ] || continue
      tail -c 32768 "$rt_f" | sed 1d > "$rt_f.cut" && cat "$rt_f.cut" > "$rt_f"; rm -f "$rt_f.cut"
    done
  fi
}

cmd_status() {
  if alive; then
    echo "running, init pid $(init_pid), boot_completed=$(in_ct /system/bin/getprop sys.boot_completed 2>/dev/null | tr -d '\r\n')"
    grep -E "MemFree|MemAvailable|SwapFree" /proc/meminfo
  else echo "not running"; fi
}

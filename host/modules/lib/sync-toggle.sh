#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# 多设备同步 (无需安卓): 启停 bin/ksync (源码 src/ksync.c), 结果写 ctl/sync.
# 用法: sync-toggle.sh open | keep | hide | close | pin | scan | refresh | join IP PIN | leave | sync
#   sync: 与在线的组内设备双向同步阅读数据 (后台执行), 并保持监听 2 分钟.  hide: 离开同步页, 2 分钟监听未到期时不停止.
#   open/keep: 启动监听 (同步页打开期间), keep 同时续期; 20 秒没有续期 ksync 自己退出.  close: 停止监听.
#   refresh: 已组网时扫描一次, 只更新小组设备的在线状态 (同步页打开时).
#   pin: 生成 6 位配对码 (120 秒内有效, 最多试 5 次).  scan: 扫描局域网.  join: 用对方的配对码加入它的组.  leave: 退出组网.
# ctl/sync: member=0|1 gid= pin= busy=scan|join|sync msg="nonet|fail|joined|badpin|expired|noconnect|none|synced|nopeer|clock|syncfail 时间", 每个设备一行 peer=IP|GID|名称.
# 已组网时还有 self=本机名称, 组内其他设备每个一行 mate=1|0 (最近一次扫描或配对时是否在线)|名称.
# 组密钥和设备 ID 放在程序目录 sync/ (不在 /mnt/us/embrith: 那里会被局域网文件共享读到).
# bin/ksync 先复制到 tmpfs: 用户分区没有执行权限.
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH

D=${EMBRITH_DIR:-$(cd "$(dirname "$0")/../.." && pwd)}   # program folder (bin, modules)
S=${EMBRITH_USER:-/mnt/us/embrith}                         # user folder (logs)
K=${K_CTL:-/var/tmp/kdisp/ctl}
RUN=/var/tmp/embrith-sync
SD=$D/sync
ST=/var/tmp/embrith-state
# 安卓的 /sdcard: 优先走容器 init 的根目录, 那里能看到共享的 Kindle 文件夹 (只在容器内挂载)
sdroot() {
  p=$(cat "$ST/init.pid" 2>/dev/null)
  if [ -n "$p" ] && [ -d "/proc/$p/root/data/media/0" ]; then echo "/proc/$p/root/data/media/0"; else echo "$D/data/media/0"; fi
}
window() { u=$(cat "$RUN/until" 2>/dev/null); [ -n "$u" ] && [ "$(date +%s)" -lt "$u" ]; }   # 同步后的监听时间未到

wifi_ip() { ifconfig wlan0 2>/dev/null | sed -n 's/.*inet addr:\([0-9.]*\).*/\1/p' | head -n 1; }
is_running() {
  pid=$(cat "$RUN/pid" 2>/dev/null)
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null && grep -q ksync "/proc/$pid/cmdline" 2>/dev/null
}
# 部分机型默认丢弃入站连接: 监听期间放行 TCP 8766 和 UDP 8766 8767
fw() {   # -A | -D
  command -v iptables >/dev/null 2>&1 || return 0
  for r in tcp:8766 udp:8766 udp:8767; do
    if [ "$1" = -A ]; then
      iptables -C INPUT -p "${r%:*}" --dport "${r#*:}" -j ACCEPT 2>/dev/null || iptables -A INPUT -p "${r%:*}" --dport "${r#*:}" -j ACCEPT
    else
      while iptables -D INPUT -p "${r%:*}" --dport "${r#*:}" -j ACCEPT 2>/dev/null; do :; done
    fi
  done
}
note() { echo "$1 $(date +%s)" > "$RUN/msg"; }   # 带时间: 同一结果再次出现时页面也能提示
# 设置 > 系统 > 设备信息 里的设备名 (安卓偏好, 从 Kindle 侧读)
devname() {
  nm=$(sed -n 's/.*<string name="device_name">\([^<]*\)<\/string>.*/\1/p' "$D/data/user_de/0/com.embrith.home/shared_prefs/embrith.xml" 2>/dev/null | head -n 1 | sed 's/&lt;/</g; s/&gt;/>/g; s/&quot;/"/g; s/&apos;/'"'"'/g; s/&amp;/\&/g')
  [ -n "$nm" ] || nm=Kindle
  printf '%s' "$nm"
}
mates() {
  echo "self=$(devname)"
  [ -f "$SD/members" ] || return 0
  while IFS='|' read -r id name; do
    [ -n "$id" ] || continue
    on=0; grep -qx "$id" "$RUN/online" 2>/dev/null && on=1
    echo "mate=$on|$name"
  done < "$SD/members"
}
# 同一时间只跑一个扫描 (回复端口只有一个); 最多等 5 秒
scan_lock() { n=0; while ! mkdir "$RUN/scanlock" 2>/dev/null && [ "$n" -lt 5 ]; do sleep 1; n=$((n + 1)); done; }
scan_unlock() { rmdir "$RUN/scanlock" 2>/dev/null; }
publish() {
  [ -d "$K" ] || return 0
  gid=$("$RUN/ksync" gid --dir "$SD" 2>/dev/null); [ -n "$gid" ] || gid=-
  member=0; [ "$gid" = - ] || member=1
  pin=
  if [ -f "$RUN/pin" ]; then
    age=$(( $(date +%s) - $(date -r "$RUN/pin" +%s 2>/dev/null || echo 0) ))
    if [ "$age" -le 120 ]; then pin=$(cat "$RUN/pin"); else rm -f "$RUN/pin"; fi
  fi
  {
    echo "member=$member"; echo "gid=$gid"; echo "pin=$pin"
    echo "busy=$(cat "$RUN/busy" 2>/dev/null)"; echo "msg=$(cat "$RUN/msg" 2>/dev/null)"
    [ "$member" = 1 ] && mates
    cat "$RUN/peers" 2>/dev/null; :   # 没有 peers 文件时整组仍算成功
  } > "$K/sync.tmp.$$" && chmod 666 "$K/sync.tmp.$$" && mv "$K/sync.tmp.$$" "$K/sync"
}
start() {
  if [ -z "$(wifi_ip)" ]; then grep -q '^nonet ' "$RUN/msg" 2>/dev/null || note nonet; return 1; fi
  grep -q '^nonet ' "$RUN/msg" 2>/dev/null && rm -f "$RUN/msg"
  is_running && return 0
  setsid "$RUN/ksync" serve --dir "$SD" --run "$RUN" --name "$(devname)" --root "$(sdroot)" >> "$S/logs/sync.log" 2>&1 < /dev/null &
  echo $! > "$RUN/pid"
  fw -A
  # ksync 自己退出 (没有续期) 后撤掉防火墙规则
  setsid sh "$0" _watch "$!" >/dev/null 2>&1 < /dev/null &
  return 0
}
stop() {
  pid=$(cat "$RUN/pid" 2>/dev/null)
  is_running && kill "$pid" 2>/dev/null
  fw -D
  scan_unlock
  rm -f "$RUN/pid" "$RUN/pin" "$RUN/online" "$RUN/peers" "$RUN/busy" "$RUN/msg" "$RUN/alive" "$RUN/until" "$K/sync"
}
prepare() {   # fresh: 重新复制 (更新程序后 tmpfs 里还是旧版)
  mkdir -p "$RUN" "$SD" "$S/logs" || exit 1
  [ "$1" != fresh ] && [ -x "$RUN/ksync" ] && return 0
  [ -f "$D/bin/ksync" ] || { echo "ksync: $D/bin/ksync is missing" >&2; exit 1; }
  cp "$D/bin/ksync" "$RUN/ksync.$$" && chmod 755 "$RUN/ksync.$$" && mv "$RUN/ksync.$$" "$RUN/ksync" || exit 1
}

case "$1" in
  open|keep)
    if [ "$1" = open ] && ! window; then [ -d "$RUN" ] && stop; prepare fresh; else prepare; fi   # open: 先停掉残留的监听 (同步未结束时保留)
    touch "$RUN/alive"
    start; publish ;;
  close)
    [ -d "$RUN" ] && stop ;;
  hide)
    [ -d "$RUN" ] && ! window && stop ;;
  sync)   # ctl.sh 限时 30 秒: 实际工作放到后台
    prepare; touch "$RUN/alive"; rm -f "$RUN/msg" "$RUN/peers"
    [ -f "$SD/key" ] || exit 2
    if start && [ "$(cat "$RUN/busy" 2>/dev/null)" != sync ]; then
      echo $(( $(date +%s) + 120 )) > "$RUN/until"
      echo sync > "$RUN/busy"
      setsid sh "$0" _sync >/dev/null 2>&1 < /dev/null &
      setsid sh "$0" _hold >/dev/null 2>&1 < /dev/null &
    fi
    publish ;;
  _sync)
    scan_lock
    timeout 110 "$RUN/ksync" sync --dir "$SD" --run "$RUN" --name "$(devname)" --root "$(sdroot)" >> "$S/logs/sync.log" 2>&1
    case $? in 0) m=synced ;; 6) m=nopeer ;; 7) m=clock ;; *) m=syncfail ;; esac
    scan_unlock
    if [ -f "$RUN/until" ]; then note "$m"; rm -f "$RUN/busy"; publish; fi ;;   # 期间被停止 (休眠, 退出) 就不再写结果
  _hold)   # 页面关掉后继续续期; 到期后退出, ksync 在 20 秒没有续期时自己停止
    while window; do touch "$RUN/alive"; sleep 5; done ;;
  pin)
    prepare; touch "$RUN/alive"; rm -f "$RUN/msg"
    if start; then "$RUN/ksync" pin --dir "$SD" --run "$RUN" || note fail; fi
    publish ;;
  scan)
    prepare; touch "$RUN/alive"; rm -f "$RUN/msg" "$RUN/peers"
    if start; then
      scan_lock; echo scan > "$RUN/busy"; publish
      "$RUN/ksync" scan --dir "$SD" --run "$RUN" --name "$(devname)" > "$RUN/peers.tmp" 2>> "$S/logs/sync.log" || note fail
      mv "$RUN/peers.tmp" "$RUN/peers"
      [ -s "$RUN/peers" ] || [ -s "$RUN/msg" ] || note none
      rm -f "$RUN/busy"; scan_unlock
    fi
    publish ;;
  refresh)
    prepare; touch "$RUN/alive"
    if [ -f "$SD/key" ] && start; then
      scan_lock
      "$RUN/ksync" scan --dir "$SD" --run "$RUN" --name "$(devname)" >/dev/null 2>> "$S/logs/sync.log"
      scan_unlock
    fi
    publish ;;
  join)
    printf '%s' "$2" | grep -Eq '^[0-9]{1,3}(\.[0-9]{1,3}){3}$' && printf '%s' "$3" | grep -Eq '^[0-9]{6}$' || exit 2
    prepare; touch "$RUN/alive"; rm -f "$RUN/msg"
    if start; then
      echo join > "$RUN/busy"; publish
      "$RUN/ksync" join --dir "$SD" --run "$RUN" --name "$(devname)" "$2" "$3" 2>> "$S/logs/sync.log"
      case $? in 0) m=joined; rm -f "$RUN/peers" ;; 3) m=badpin ;; 4) m=expired ;; 5) m=noconnect ;; *) m=fail ;; esac
      note "$m"; rm -f "$RUN/busy"
    fi
    publish ;;
  leave)
    prepare; touch "$RUN/alive"
    rm -f "$SD/key" "$SD/members" "$RUN/online" "$RUN/pin" "$RUN/peers" "$RUN/msg"
    publish ;;
  _watch)
    while kill -0 "$2" 2>/dev/null; do sleep 5; done
    cur=$(cat "$RUN/pid" 2>/dev/null)
    if [ -z "$cur" ] || [ "$cur" = "$2" ]; then fw -D; rm -f "$RUN/pid" "$RUN/pin"; fi ;;
  *)
    echo "usage: $0 open|keep|hide|close|pin|scan|refresh|join IP PIN|leave|sync" >&2; exit 2 ;;
esac

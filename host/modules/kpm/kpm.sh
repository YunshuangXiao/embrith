#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# host/modules/kpm/kpm.sh - 把 Embrith 注册到 kpm (固件 5.20.2 上 documents 里的启动脚本失效).
#   kpm.sh   把 launch.sh 和 manifest.json 复制到 kmc/kpm/packages/embrith/, kpm.db 里没有记录时补写一行.
#            没装 kpm 时直接退出 0; 缺 sqlite3 或复制失败时写 logs/install.log 并退出 1.
# 可重复运行. 首次手动: sh /mnt/us/system/embrith/modules/kpm/kpm.sh; 之后 update.sh --commit 每次开机成功后调用一次.
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH

K=/mnt/us/kmc/kpm
P=$K/packages/embrith
DB=$K/kpm.db
M=$(cd "$(dirname "$0")" && pwd)
LOGD=/mnt/us/embrith/logs

log() { mkdir -p "$LOGD" 2>/dev/null; echo "$(date '+%m-%d %H:%M:%S') kpm: $*" >> "$LOGD/install.log"; }

[ -d "$K" ] && [ -f "$DB" ] || exit 0
[ -f "$M/launch.sh" ] && [ -f "$M/manifest.json" ] || { log "缺少 launch.sh 或 manifest.json"; exit 1; }
command -v sqlite3 >/dev/null 2>&1 || { log "没有 sqlite3, 无法注册"; exit 1; }

mkdir -p "$P" || { log "无法创建 $P"; exit 1; }
for f in launch.sh manifest.json; do
  cmp -s "$M/$f" "$P/$f" 2>/dev/null || cp "$M/$f" "$P/$f" || { log "复制失败: $f"; exit 1; }
done
chmod 755 "$P/launch.sh"

[ "$(sqlite3 "$DB" "SELECT count(*) FROM installed_packages WHERE id='embrith';" 2>/dev/null)" = 1 ] && exit 0
if sqlite3 "$DB" "INSERT OR REPLACE INTO installed_packages (id, repository, name, author, description, version_major, version_minor, version_patch, installed_as_dependency) VALUES ('embrith', 'local', 'Embrith', 'Embrith Contributors', 'Embrith Android container for Kindle', 1, 0, 0, 0);"; then
  log "已注册到 kpm"
else
  log "写入 kpm.db 失败"; exit 1
fi

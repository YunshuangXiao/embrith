#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# kpm 卸载: 停止容器, 删除程序文件.
#   删除: system/embrith 整个目录; embrith/src 及其临时文件; documents 里的菜单脚本.
#   保留: embrith 下的其他内容 (data 是安卓容器数据, 另有 settings, logs).
# 要清除保留的内容, 手动删除 /mnt/us/embrith.
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH
R=${R:-/mnt/us}
SRC=$R/embrith
DEST=$R/system/embrith

[ -f "$DEST/embrith.sh" ] && sh "$DEST/embrith.sh" stop </dev/null >/dev/null 2>&1

rm -rf "$SRC/src" "$SRC/src.old" "$SRC/kpm-tmp"
rm -f "$R/documents/embrith-start.sh" "$R/documents/embrith-ssh.sh"
rm -rf "$DEST"

echo "embrith: program files removed; $SRC/data, settings and logs are kept"
exit 0

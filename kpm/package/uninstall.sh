#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# kpm 卸载钩子. kpm 在重装或升级时也会先执行本钩子, 所以只有确认是 "kpm uninstall" 时才删除文件;
# 其余情况什么都不做, 覆盖安装与手动解压 zip 完全一致 (由 install.sh 替换 embrith/src, 启动时 update.sh 再安装).
# 确认是卸载时: 停止容器, 删除 system/embrith 整个目录, embrith/src 及临时文件, documents 里的菜单脚本.
# 保留 embrith 下的其他内容 (data 是安卓容器数据, 另有 settings, logs), 需要时手动删除 /mnt/us/embrith.
# 判断方式: 沿父进程向上找第一个名为 kpm 的进程, 看它的命令行里有没有 uninstall. 找不到或读不到 /proc 时按非卸载处理 (不删).
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH
R=${R:-/mnt/us}
SRC=$R/embrith
DEST=$R/system/embrith

is_uninstall() {
  p=$PPID; n=0
  while [ -n "$p" ] && [ "$p" -gt 1 ] && [ $n -lt 6 ]; do
    c=$(tr '\0' ' ' < /proc/$p/cmdline 2>/dev/null)
    set -- $c
    if [ "${1##*/}" = kpm ]; then
      case "$c" in *" uninstall "*) return 0 ;; esac
      return 1
    fi
    p=$(sed -n 's/^PPid:[[:space:]]*//p' /proc/$p/status 2>/dev/null)
    n=$((n + 1))
  done
  return 1
}

if ! is_uninstall; then
  echo "embrith: reinstall, nothing removed"
  exit 0
fi

[ -f "$DEST/embrith.sh" ] && sh "$DEST/embrith.sh" stop </dev/null >/dev/null 2>&1

rm -rf "$SRC/src" "$SRC/src.old" "$SRC/kpm-tmp"
rm -f "$R/documents/embrith-start.sh" "$R/documents/embrith-ssh.sh"
rm -rf "$DEST"

echo "embrith: program files removed; $SRC/data, settings and logs are kept"
exit 0

#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# kpm 启动入口: 先用 embrith/src 里的安装包更新已装副本, 再启动. 不依赖仓库里的其他目录.
( setsid sh -c '
S=/mnt/us/embrith; D=/mnt/us/system/embrith; mkdir -p $S/logs
U=$S/src/modules/install/update.sh; [ -f $U ] || U=$D/modules/install/update.sh
{ echo "== $(date)"
  if [ -f $U ]; then sh $U && sh $D/embrith.sh start full 0; else echo "no install package and no installed copy"; fi
  echo "== done"; } >> $S/logs/last-run.txt 2>&1
' </dev/null >/dev/null 2>&1 & )

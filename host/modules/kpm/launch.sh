#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# kpm 启动入口: 由 modules/kpm/kpm.sh 复制到 kmc/kpm/packages/embrith/. 启动逻辑与 documents/embrith-start.sh 相同
# (固件 5.20.2 上 documents 里的脚本不能启动, 改由 kpm 启动).
( setsid sh -c '
S=/mnt/us/embrith; D=/mnt/us/system/embrith; mkdir -p $S/logs
U=$S/src/modules/install/update.sh; [ -f $U ] || U=$D/modules/install/update.sh
{ echo "== $(date)"
  if [ -f $U ]; then sh $U && sh $D/embrith.sh start full 0; else echo "no install package and no installed copy"; fi
  echo "== done"; } >> $S/logs/last-run.txt 2>&1
' </dev/null >/dev/null 2>&1 & )

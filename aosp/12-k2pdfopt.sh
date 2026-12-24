#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# 取 PDF 重排用的 libk2pdfopt 源码到 sources/libk2pdfopt (不进仓库) 并打补丁. 在 05-apply.sh 之前运行, 可重复运行.
# 目录里已有手工放入的源码 (没有 .git) 时只打补丁.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
DIR=$HERE/sources/libk2pdfopt
REV=64aa9ccfcd55921c596458cb8a7197339d5f32c3

if [ -d "$DIR/.git" ] || [ ! -f "$DIR/lib/koptreflow.c" ]; then
  [ -d "$DIR/.git" ] || { git init -q "$DIR"; git -C "$DIR" remote add origin https://github.com/koreader/libk2pdfopt.git; }
  git -C "$DIR" fetch -q --depth 1 origin $REV
  git -C "$DIR" checkout -q -f $REV
fi
python3 "$HERE/patches/k2pdfopt-nolept.py" "$DIR"
echo "完成: $DIR. 接着运行 05-apply.sh 并重编镜像."

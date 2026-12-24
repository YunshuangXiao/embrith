#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# 取 PDF 渲染用的 MuPDF 源码到 sources/mupdf (不进仓库). 在 05-apply.sh 之前运行, 可重复运行.
# Referenced project: KOReader, AGPL-3.0. File consulted: base/thirdparty/mupdf/no_arm_asm.patch
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
DIR=$HERE/sources/mupdf
VER=1.27.2
SHA=553867b135303dc4c25ab67c5f234d8e900a0e36e66e8484d99adc05fe1e8737
TAR=$HERE/sources/mupdf-$VER-source.tar.gz

if [ ! -f "$DIR/include/mupdf/fitz.h" ]; then
  [ -f "$TAR" ] || curl -fL -o "$TAR" https://github.com/ArtifexSoftware/mupdf-downloads/releases/download/$VER/mupdf-$VER-source.tar.gz
  echo "$SHA  $TAR" | sha256sum -c - || { echo "校验失败, 删除 $TAR 后重试"; exit 1; }
  rm -rf "$DIR"
  mkdir -p "$DIR"
  tar -xzf "$TAR" -C "$DIR" --strip-components=1
fi
# 不用 MuPDF 的 32 位 ARM 汇编 (KOReader 的 no_arm_asm.patch 同样关闭它)
sed -i 's/^#define ARCH_ARM$/#undef ARCH_ARM/' "$DIR/include/mupdf/fitz/system.h"
echo "完成: $DIR. 接着运行 05-apply.sh 并重编镜像."

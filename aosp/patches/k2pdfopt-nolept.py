#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# libk2pdfopt: 去掉 koptreflow.c 里的取词框和对 leptonica 的依赖 (阅读器用不到). 可重复运行.
# 用法: k2pdfopt-nolept.py <libk2pdfopt 目录>
import sys

MARK = '/* modified by Embrith: no word boxes, no leptonica */\n'
root = sys.argv[1]
path = root + '/lib/koptreflow.c'
with open(path, encoding='latin-1', newline='') as f:
    s = f.read()
if MARK not in s:
    start = s.find('    if (masterinfo->rectmaps.n <= 0) {')
    end = s.find('end:', start)
    inc = '#include "leptonica.h"\n'
    if start < 0 or end < 0 or inc not in s:
        sys.exit('k2pdfopt-nolept: koptreflow.c does not match: ' + path)
    s = MARK + s[:start] + '    kctx->rboxa = NULL;\n    kctx->nboxa = NULL;\n\n' + s[end:]
    s = s.replace(inc, '')
    with open(path, 'w', encoding='latin-1', newline='') as f:
        f.write(s)
with open(root + '/lib/leptonica.h', 'w', newline='') as f:
    f.write(MARK + 'typedef struct Boxa BOXA;\ntypedef struct Numa NUMA;\n')

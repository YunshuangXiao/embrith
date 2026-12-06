#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# kpm 安装器: 查找 GitHub 上最新的完整包 Release (Embrith-vX.Y.Z.zip, 内含 src/ 和 documents/ 和 embrith.raw),
# 下载后部署到 $R/embrith/src/ 和 $R/documents/. 每次执行都覆盖安装, 不比较本地版本.
# 只收完整包; 代码包 Embrith-vX.Y.Z-update.zip 由 Embrith 自己的在线更新使用, 这里跳过, 继续往前找.
# 包内不含 Embrith 本体. 只依赖 busybox, curl, unzip. 不引用仓库里的其他目录.
# 改 R 可以在非 Kindle 环境里试跑; 默认 /mnt/us.
PATH=/sbin:/bin:/usr/sbin:/usr/bin:/usr/local/bin
export PATH

REPO=yunshuangxiao/embrith
API=https://api.github.com/repos/$REPO/releases?per_page=30
R=${R:-/mnt/us}
SRC=$R/embrith
DOCS=$R/documents
TMP=$SRC/kpm-tmp
LOGD=$SRC/logs

mkdir -p "$LOGD" 2>/dev/null
log() { echo "$(date '+%m-%d %H:%M:%S') kpm-install: $*" >> "$LOGD/install.log"; }
die() { log "failed: $*"; echo "embrith: $*"; rm -rf "$TMP"; exit 1; }

command -v curl >/dev/null 2>&1 || die "curl not found"
command -v unzip >/dev/null 2>&1 || die "unzip not found"

rm -rf "$TMP"; mkdir -p "$TMP" || die "cannot create $TMP"

echo "embrith: looking for the latest full package"
curl -fsSL --connect-timeout 15 -m 40 -H 'Accept: application/vnd.github+json' "$API" -o "$TMP/rel.json" 2>/dev/null \
  || die "release query failed, check wifi"

# 列表按时间从新到旧; tag_name 在该 Release 的 assets 之前. 取第一个带完整包的 Release.
grep -E '"tag_name"|"browser_download_url"' "$TMP/rel.json" > "$TMP/lines"
TAG=; URL=
while IFS= read -r l; do
  case "$l" in
    *'"tag_name"'*) TAG=$(echo "$l" | sed 's/.*"tag_name": *"\([^"]*\)".*/\1/') ;;
    *'"browser_download_url"'*)
      u=$(echo "$l" | sed -n 's/.*"browser_download_url": *"\([^"]*\.zip\)".*/\1/p')
      case "$u" in ''|*-update.zip) ;; *) URL=$u; break ;; esac ;;
  esac
done < "$TMP/lines"
[ -n "$URL" ] || die "no release has a full package (Embrith-vX.Y.Z.zip)"
NEW=${TAG#v}
echo "$NEW" | grep -Eq '^[0-9]+(\.[0-9]+){2,3}$' || die "bad release tag: $TAG"

echo "embrith: downloading $NEW"
curl -fsSL --connect-timeout 20 --retry 2 "$URL" -o "$TMP/pkg.zip" 2>/dev/null || die "download failed"
mkdir -p "$TMP/x"
unzip -q -o "$TMP/pkg.zip" -d "$TMP/x" >/dev/null 2>&1; rc=$?
rm -f "$TMP/pkg.zip"
[ $rc -eq 0 ] || die "unzip failed, exit $rc (disk full?)"

# 包目录是 src/ (zip 外面多套一层目录时也认)
P=
for d in "$TMP/x/src" "$TMP"/x/*/src "$TMP/x"; do [ -f "$d/VERSION" ] && { P=$d; break; }; done
[ -n "$P" ] || die "package has no VERSION"
[ "$(head -n 1 "$P/VERSION" | tr -d '\r\n ')" = "$NEW" ] || die "package version differs from the tag $NEW"
[ -f "$P/embrith.raw" ] || die "package has no embrith.raw"
D=; case "$P" in */src) D=${P%/src}/documents ;; esac

echo "embrith: installing"
rm -rf "$SRC/src.old"
[ -d "$SRC/src" ] && { mv "$SRC/src" "$SRC/src.old" || die "cannot move the old src"; }
if ! mv "$P" "$SRC/src"; then
  [ -d "$SRC/src.old" ] && mv "$SRC/src.old" "$SRC/src"
  die "cannot move the new src"
fi
rm -rf "$SRC/src.old"

if [ -n "$D" ] && [ -d "$D" ]; then
  mkdir -p "$DOCS"
  for f in "$D"/*.sh; do [ -f "$f" ] && cp -f "$f" "$DOCS/"; done
else
  log "warning: no documents/ in the package"
fi

rm -rf "$TMP"
log "installed $NEW"
echo "embrith: $NEW installed, start it from the launcher"
exit 0

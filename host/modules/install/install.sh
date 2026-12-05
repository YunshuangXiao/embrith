# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# host/install/install.sh - install an apk from the Kindle storage into the container.
# Sourced by host/embrith.sh.

do_install() {
  a="$1"; h=$(echo "$a" | sed "s#^/dev/kindle/#${KINDLE_USER:-/mnt/base-us}/#")
  res() { echo "$1" > "$K_CTL/install_result.tmp" && chmod 666 "$K_CTL/install_result.tmp" && mv "$K_CTL/install_result.tmp" "$K_CTL/install_result"; }
  res busy
  [ -f "$h" ] || { res "fail: file not found ($h)"; return; }
  mkdir -p "$BASE/data/local/tmp" && cp "$h" "$BASE/data/local/tmp/app.apk" && chmod 644 "$BASE/data/local/tmp/app.apk" || { res "fail: cannot copy the file"; return; }
  t=240; [ "$(conf_val DEX2OAT)" = 1 ] && t=1800     # with the switch on, the speed compile runs inside pm install
  out=$(ct_sh_t "$t" "pm install -r -d -g /data/local/tmp/app.apk" 2>&1)
  rm -f "$BASE/data/local/tmp/app.apk"
  case "$out" in *Success*) res ok; say "installed $h" ;; *) res "fail: $(echo "$out" | tail -n 1 | cut -c1-120)"; say "install of $h failed: $out" ;; esac
}

# Built-in apps the user may remove (like iOS): ctl/app_pkg = "<op> <package>", op: offload (pm uninstall -k: the data stays), delete (the data goes too),
# restore (pm install-existing). It only hides the app for user 0, the apk stays in the system image, so an update does not bring it back.
# The answer goes to ctl/app_result: busy / ok / fail: <reason>
do_builtin() {
  res() { echo "$1" > "$K_CTL/app_result.tmp" && chmod 666 "$K_CTL/app_result.tmp" && mv "$K_CTL/app_result.tmp" "$K_CTL/app_result"; }
  set -- $1
  op=$1; pkg=$2
  case "$pkg" in com.embrith.browser) ;; *) res "fail: not allowed"; return ;; esac
  case "$op" in
    offload) c="pm uninstall -k --user 0 $pkg" ;;
    delete)  c="pm uninstall --user 0 $pkg" ;;
    restore) c="pm install-existing $pkg" ;;
    *) res "fail: bad request"; return ;;
  esac
  res busy
  out=$(ct_sh_t 60 "$c" 2>&1)
  case "$out" in *Success*|*"installed for user"*) res ok; say "builtin $op $pkg: ok" ;; *) res "fail: $(echo "$out" | tail -n 1 | cut -c1-120)"; say "builtin $op $pkg failed: $out" ;; esac
}

# embrith.sh install <apk>: the file must be on the Kindle; the same install path as the launcher uses
cmd_install() {
  alive || die "not running"; [ -f "$1" ] || die "no such file: $1"
  mkdir -p "$BASE/data/local/tmp" && cp "$1" "$BASE/data/local/tmp/app.apk" && chmod 644 "$BASE/data/local/tmp/app.apk" \
  && ct_sh "pm install -r -d -g /data/local/tmp/app.apk"
}

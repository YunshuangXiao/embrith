# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Embrith contributors
# host/net/net.sh - network for Android (slirp4netns).
# Sourced by host/embrith.sh.

# ---- network for Android: the Kindle's kernel has no veth, so slirp4netns (a static user-space NAT, official release,
# put it into bin/) creates an "eth0" in the container's network namespace and forwards everything through the Kindle's Wi-Fi.
net_start() {
  # host-ns mode (kernel without a net namespace): slirp4netns has nothing to attach to. Android shares the Kindle's network stack.
  if [ "$(ns_mode)" = mnt ]; then
    say "network: no network namespace on this kernel (host-ns mode): Android shares the Kindle's network"
    rm -f "$ST/netid" "$ST/hostnet.dns" "$ST/fakenet.pid" "$ST/fakenet.sig" "$ST/fakenet.netid" "$ST/fakenet.warn"
    host_net_rule
    return 0
  fi
  if [ ! -x "$RUNBIN/slirp4netns" ]; then
    say "no bin/slirp4netns: Android will have no network (put the armv7l static slirp4netns into embrith/bin/, see docs/ARCHITECTURE.md)"
    return 0
  fi
  [ -c /dev/net/tun ] || say "WARNING: /dev/net/tun is missing, slirp4netns will fail"
  "$RUNBIN/slirp4netns" --mtu=1500 "$(init_pid)" eth0 >> "$LOGD/net.log" 2>&1 &
  echo $! > "$ST/slirp.pid"
  say "network: slirp4netns started (log: $LOGD/net.log)"
  rm -f "$ST/netid"
  net_fix &
}

# host-ns mode: netd installs rules that send unmarked traffic into its per-network tables (empty while no network is registered),
# which also cuts off the Kindle's own connections (SSH dies when Android finishes booting). One rule in front of netd's gives
# unmarked traffic the host's main table back. Idempotent; the watchdog calls host_net_setup every minute.
host_net_rule() {
  ip rule show 2>/dev/null | grep -q '^14000:.*lookup main' || ip rule add pref 14000 from all lookup main 2>/dev/null
}

# host-ns mode: netd works on the Kindle's own ip rules and iptables (no network namespace to keep them in). Saved before the container
# starts (host_net_save), put back after it ends (host_net_restore): rules netd added are deleted, the ones it removed (the main and
# default table rules) are added again. A snapshot that is still there at the next start comes from a run that did not end cleanly.
# Variables are hn_* on purpose (see host_net_agent).
hn_rules_back() {   # $1: ip option (-4 or -6), $2: snapshot of "ip rule show"
  [ -s "$2" ] || return 0
  hn_keep=$(sed -n 's/^\([0-9]*\):.*/\1/p' "$2" | tr '\n' ' ')
  for hn_p in $(ip $1 rule show 2>/dev/null | sed -n 's/^\([0-9]*\):.*/\1/p' | sort -u); do
    case " $hn_keep " in *" $hn_p "*) continue ;; esac
    hn_n=0; while ip $1 rule del pref "$hn_p" 2>/dev/null && [ $hn_n -lt 50 ]; do hn_n=$((hn_n + 1)); done
  done
  while read -r hn_l; do
    hn_p=${hn_l%%:*}
    ip $1 rule show 2>/dev/null | grep -q "^$hn_p:" && continue
    ip $1 rule add pref "$hn_p" ${hn_l#*:} 2>/dev/null
  done < "$2"
}

hn_ipt_back() {   # $1: iptables-restore or ip6tables-restore, $2: snapshot of iptables-save
  [ -s "$2" ] && grep -q '^COMMIT' "$2" && command -v "$1" >/dev/null 2>&1 || return 0
  "$1" < "$2" 2>/dev/null || say "WARNING: $1 failed, firewall rules of Android may remain"
}

host_net_restore() {
  [ -f "$ST/hostnet.rule4" ] || return 0
  hn_rules_back -4 "$ST/hostnet.rule4"
  hn_rules_back -6 "$ST/hostnet.rule6"
  # netd deletes the main and default table rules: always put them back
  ip -4 rule show 2>/dev/null | grep -q '^32766:' || ip -4 rule add pref 32766 from all lookup main 2>/dev/null
  ip -4 rule show 2>/dev/null | grep -q '^32767:' || ip -4 rule add pref 32767 from all lookup default 2>/dev/null
  ip -6 rule show 2>/dev/null | grep -q '^32766:' || ip -6 rule add pref 32766 from all lookup main 2>/dev/null
  hn_ipt_back iptables-restore "$ST/hostnet.ipt4"
  hn_ipt_back ip6tables-restore "$ST/hostnet.ipt6"
  rm -f "$ST/hostnet.rule4" "$ST/hostnet.rule6" "$ST/hostnet.ipt4" "$ST/hostnet.ipt6"
  say "network: Kindle ip rules and iptables restored"
}

host_net_save() {
  [ -f "$ST/hostnet.rule4" ] && host_net_restore
  ip -4 rule show > "$ST/hostnet.rule4" 2>/dev/null
  [ -s "$ST/hostnet.rule4" ] || { rm -f "$ST/hostnet.rule4"; say "WARNING: cannot read the ip rules, they will not be restored after Android"; return 0; }
  ip -6 rule show > "$ST/hostnet.rule6" 2>/dev/null
  if command -v iptables-save >/dev/null 2>&1; then
    iptables-save > "$ST/hostnet.ipt4" 2>/dev/null && grep -q '^COMMIT' "$ST/hostnet.ipt4" || rm -f "$ST/hostnet.ipt4"
  fi
  if command -v ip6tables-save >/dev/null 2>&1; then
    ip6tables-save > "$ST/hostnet.ipt6" 2>/dev/null && grep -q '^COMMIT' "$ST/hostnet.ipt6" || rm -f "$ST/hostnet.ipt6"
  fi
  say "network: Kindle ip rules and iptables saved"
}
# DNS servers for the shared Kindle network: DNS= in ctl/conf (the user's choice), else the IPv4 nameservers of the Kindle's resolv.conf.
host_dns() {
  hn_d=$(sed -n 's/^DNS=//p' "$K_CTL/conf" 2>/dev/null | head -n1 | tr -dc '0-9.,' | tr ',' ' ')
  [ -n "$hn_d" ] || hn_d=$(awk '/^nameserver/ && $2 ~ /^[0-9.]+$/ {printf "%s ", $2}' /etc/resolv.conf 2>/dev/null)
  echo $hn_d
}

# FakeNet (src/FakeNet.java -> bin/fakenet.dex): registers the Kindle's real interface with Android's ConnectivityService as the
# default network (no network namespace, so there is no slirp4netns "eth0" for netd to know). Started as root inside the container,
# restarted when the interface, address, gateway or DNS changed (Wi-Fi reconnect, USB network). Variables are hn_* on purpose:
# this runs in the shell of cmd_start, which keeps its own ip, t, n, d.
host_net_agent() {
  [ -f "$RUNBIN/fakenet.dex" ] || { [ -f "$ST/fakenet.warn" ] || { say "network: no bin/fakenet.dex, Android has no default network (tools/build.sh builds it)"; : > "$ST/fakenet.warn"; }; return 0; }
  hn_if=$(ip route 2>/dev/null | awk '/^default/{for(i=1;i<NF;i++) if($i=="dev"){print $(i+1); exit}}')
  hn_gw=$(ip route 2>/dev/null | awk '/^default/{for(i=1;i<NF;i++) if($i=="via"){print $(i+1); exit}}')
  hn_cidr=$(ip -4 addr show dev "$hn_if" 2>/dev/null | awk '/inet /{print $2; exit}')
  hn_dns=$(host_dns)
  [ -n "$hn_if" ] && [ -n "$hn_gw" ] && [ -n "$hn_cidr" ] && [ -n "$hn_dns" ] || return 0   # no network on the Kindle now: the watchdog retries
  hn_sig="$hn_if $hn_cidr $hn_gw $hn_dns"
  hn_pid=$(cat "$ST/fakenet.pid" 2>/dev/null)
  if [ -n "$hn_pid" ] && [ -d "/proc/$hn_pid" ] && [ "$(cat "$ST/fakenet.sig" 2>/dev/null)" = "$hn_sig" ]; then return 0; fi
  [ -n "$hn_pid" ] && kill "$hn_pid" 2>/dev/null
  rm -f "$ST/fakenet.pid" "$ST/fakenet.sig" "$ST/fakenet.netid"
  mkdir -p "$BASE/data/local/tmp" && cp "$RUNBIN/fakenet.dex" "$BASE/data/local/tmp/fakenet.dex" || { say "network: cannot copy fakenet.dex into the container"; return 0; }
  : > "$LOGD/fakenet.log"
  ( ct_sh "CLASSPATH=/data/local/tmp/fakenet.dex exec app_process /system/bin FakeNet $hn_if ${hn_cidr%/*} ${hn_cidr#*/} $hn_gw $(echo $hn_dns | tr ' ' ',')" >> "$LOGD/fakenet.log" 2>&1 ) </dev/null &
  hn_n=0; hn_id=
  while [ $hn_n -lt 24 ]; do
    hn_id=$(sed -n 's/^netid=//p' "$LOGD/fakenet.log" 2>/dev/null | tail -n1)
    [ -n "$hn_id" ] && break
    grep -q 'FAILED' "$LOGD/fakenet.log" 2>/dev/null && break
    sleep 0.5 2>/dev/null || sleep 1; hn_n=$((hn_n + 1))
  done
  if [ -z "$hn_id" ]; then say "network: FakeNet did not register (log: $LOGD/fakenet.log)"; return 0; fi
  hn_pid=$(pgrep -f 'app_process /system/bin FakeNet' | head -n1)
  [ -n "$hn_pid" ] && { echo "$hn_pid" > "$ST/fakenet.pid"; echo "$hn_pid" > "$FZ/tasks" 2>/dev/null; }
  echo "$hn_sig" > "$ST/fakenet.sig"; echo "$hn_id" > "$ST/fakenet.netid"
  ct_sh_t 20 "ndc resolver setnetdns $hn_id '' $hn_dns" >/dev/null 2>&1
  say "network: Android default network netId $hn_id on $hn_if ($hn_cidr via $hn_gw, dns $hn_dns)"
}

# Idempotent: the main-table rule, the resolver of unmarked traffic (net id 0), and the default network agent.
# Needs netd and ConnectivityService, so it only runs after boot completed (container.sh, watchdog), never from net_start.
host_net_setup() {
  [ "$(ns_mode)" = mnt ] || return 0
  host_net_rule
  if [ ! -f "$ST/hostnet.dns" ]; then
    hn_d0=$(host_dns)
    if [ -n "$hn_d0" ] && ct_sh_t 20 "ndc resolver setnetdns 0 '' $hn_d0" >/dev/null 2>&1; then
      : > "$ST/hostnet.dns"; say "network: android dns $hn_d0 (shared Kindle network)"
    fi
  fi
  host_net_agent
}

# netd 7.1 fails addInterfaceToNetwork (uidrange rule rejected by the kernel). Once netd has created the
# fwmark rule at pref 13000, add the missing table 1004 and rules by hand. netId is read from the rule, not hardcoded.
# the container's own PATH has no ip: run the Kindle's ip inside the container's network namespace only
nip() { timeout 5 nsenter -t "$(init_pid)" -n ip "$@"; }
net_fix() {
  n=0; id=
  while [ $n -lt 120 ]; do
    [ -f "$ST/init.pid" ] || return 0
    id=$(nip rule 2>/dev/null | sed -n 's/^13000:.*fwmark 0x1\([0-9a-f]*\)\/0x1ffff lookup 1004.*/\1/p' | head -n1)
    [ -n "$id" ] && break
    n=$((n+1)); sleep 2
  done
  [ -n "$id" ] || { say "network: no pref 13000 rule after 240s, netd rules not added"; return 0; }
  nip rule 2>/dev/null | grep -q '^20000:' && return 0
  nip route add 10.0.2.0/24 dev eth0 table 1004
  nip route add default via 10.0.2.2 dev eth0 table 1004
  nip rule add pref 14000 oif eth0 lookup 1004 2>/dev/null   # a busybox ip without oif fails here: not needed
  nip rule add pref 20000 fwmark 0x$id/0xffff lookup 1004
  nip rule add pref 22000 fwmark 0x0/0xffff lookup 1004
  say "network: netd rules added by hand (netId 0x$id)"
  printf '%d\n' "0x$id" > "$ST/netid"
  sleep 3; dns_apply boot
}

# DNS servers of Android (netd), as the user chose them: DNS= in ctl/conf, comma separated IPv4, empty = what DHCP gave (slirp, 10.0.2.3).
# DHCP can put the default back, so it is applied again once the network is up ("boot": nothing to do when the user chose nothing).
dns_apply() {
  [ -s "$ST/netid" ] || return 0
  d=$(sed -n 's/^DNS=//p' "$K_CTL/conf" 2>/dev/null | head -n1 | tr -dc '0-9.,')
  [ "$1" = boot ] && [ -z "$d" ] && return 0
  [ -n "$d" ] || d=10.0.2.3
  if ct_sh_t 20 "ndc resolver setnetdns $(cat "$ST/netid") '' $(printf '%s' "$d" | tr ',' ' ')" >/dev/null 2>&1; then say "network: dns $d"; else say "network: dns $d FAILED"; fi
}
#!/system/bin/sh
# Stage 2 device hardening — the two signals that no daemon-side code can touch.
#
#   L8 Play Integrity : the game asks Play Integrity about ITS OWN package signature. A package
#                       listed in TrickyStore's target.txt with a trailing "!" gets keybox
#                       attestation (STRONG); without it, a generated leaf key (DEVICE only, or
#                       fail). This script only touches the four PUBG packages.
#                       The alwaysstrong add-on regenerates target.txt at every boot, so the edit
#                       is installed as a boot-completed.d hook (cx_target.sh) instead of being
#                       made once. Do NOT set auto_target=0 to "keep" the edit: with 0 the add-on
#                       replaces target.txt with its own eight-package list.
#   L6 root surface   : su/KernelSU module trees are readable by any app uid unless hidden. suSFS
#                       hides them per path at boot. This adds the paths and leaves the rest of
#                       the config alone.
#
# Both changes are backed up next to the original. Run:  su -c 'sh harden_device.sh', then reboot.

set -e
TS=/data/adb/tricky_store
SF=/data/adb/susfs4ksu
STAMP=$(date +%Y%m%d-%H%M%S)
HERE=$(dirname "$0")

echo "=== 1. Play Integrity: keybox attestation for the game packages ==="
if [ -f "$TS/target.txt" ]; then
  cp -f "$TS/target.txt" "$TS/target.txt.cx-bak-$STAMP"
  cp -f "$TS/target.txt" /data/local/tmp/target.new
  for pkg in com.tencent.ig com.tencent.igfit com.pubg.imobile com.pubg.krmobile; do
    if grep -qx "$pkg" /data/local/tmp/target.new; then
      sed -i "s|^$pkg\$|$pkg!|" /data/local/tmp/target.new
      echo "  $pkg -> keybox"
    elif grep -qx "$pkg!" /data/local/tmp/target.new; then
      echo "  $pkg -> already keybox"
    else
      echo "  $pkg -> not installed / not listed, skipped"
    fi
  done
  cp -f /data/local/tmp/target.new "$TS/target.txt"
  chmod 600 "$TS/target.txt"
  rm -f /data/local/tmp/target.new
  echo "  backup: $TS/target.txt.cx-bak-$STAMP"
else
  echo "  target.txt absent — TrickyStore not installed, skipped"
fi

# Install the boot-time re-apply. Source is next to this script when run from the repo copy,
# otherwise fall back to a copy already pushed beside it.
BOOT=/data/adb/boot-completed.d
mkdir -p "$BOOT"
SRC="$HERE/cx_target.sh"
[ -f "$SRC" ] || SRC=/data/local/tmp/cx_target.sh
if [ -f "$SRC" ]; then
  cp -f "$SRC" "$BOOT/cx_target.sh"
  chmod 755 "$BOOT/cx_target.sh"
  echo "  boot hook installed: $BOOT/cx_target.sh"
else
  echo "  cx_target.sh not found beside this script — push it too, then re-run"
fi

echo "=== 2. Root surface: hide the module trees from app uids ==="
if [ -f "$SF/sus_path.txt" ]; then
  cp -f "$SF/sus_path.txt" "$SF/sus_path.txt.cx-bak-$STAMP"
  for p in /data/adb/modules /data/adb/ksu /data/adb/ksud /data/adb/tricky_store \
           /data/adb/susfs4ksu /data/adb/lspd /data/adb/zygisksu /data/adb/specter; do
    if [ -e "$p" ] && ! grep -qx "$p" "$SF/sus_path.txt"; then
      echo "$p" >> "$SF/sus_path.txt"
      echo "  + $p"
    fi
  done
  echo "  backup: $SF/sus_path.txt.cx-bak-$STAMP"
else
  echo "  sus_path.txt absent — suSFS not installed, skipped"
fi

echo "=== 3. Current state ==="
echo -n "  game target entries: "; grep -E '^(com\.tencent\.ig|com\.tencent\.igfit|com\.pubg\.)' "$TS/target.txt" 2>/dev/null | tr '\n' ' '; echo
echo -n "  sus_path lines: "; grep -c . "$SF/sus_path.txt" 2>/dev/null || echo 0
echo -n "  susfs config: "; grep -E 'hide_loops|spoof_cmdline|hide_sus_mnts_for_all_or_non_su_procs' "$SF/config.sh" 2>/dev/null | tr '\n' ' '; echo

echo
echo "Reboot, then confirm in Play Integrity checker: BASIC / DEVICE / STRONG all green."
echo "If STRONG turns red or shows BANNED key, the keybox is revoked — revert with:"
echo "  cp $TS/target.txt.cx-bak-$STAMP $TS/target.txt"
echo "  rm -f $BOOT/cx_target.sh"

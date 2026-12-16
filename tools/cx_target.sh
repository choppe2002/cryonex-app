#!/system/bin/sh
# Re-applies keybox targeting for the four PUBG packages after the TrickyStore add-on rewrites
# target.txt. The add-on regenerates the file at boot (auto_target=1), which clobbers a one-shot
# edit, so this runs from /data/adb/boot-completed.d and re-checks for ten minutes. Idempotent.
TS=/data/adb/tricky_store
LOG=/data/adb/cx_target.log
PKGS="com.tencent.ig com.tencent.igfit com.pubg.imobile com.pubg.krmobile"

log() { echo "$(date '+%H:%M:%S') $*" >> "$LOG"; }

apply() {
  [ -f "$TS/target.txt" ] || return 1
  for pkg in $PKGS; do
    if grep -qx "$pkg" "$TS/target.txt"; then
      sed -i "s|^$pkg\$|$pkg!|" "$TS/target.txt"
    fi
  done
  return 0
}

mark_count() {
  grep -cE '^(com\.tencent\.ig|com\.tencent\.igfit|com\.pubg\.imobile|com\.pubg\.krmobile)!' \
    "$TS/target.txt" 2>/dev/null
}

: > "$LOG"
log "start"
i=0
while [ $i -lt 20 ]; do
  apply
  n=$(mark_count)
  log "pass $i marked=$n"
  [ "$n" -ge 4 ] && [ $i -ge 3 ] && break
  i=$((i + 1))
  sleep 30
done
log "done marked=$n"

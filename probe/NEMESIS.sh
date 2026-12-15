#!/system/bin/sh
# consent-probe - Read-only boot safety disclaimer & Auto Pass diagnostic collector for Gen5W.
# Supports BOTH plugging in before ignition AND hot-plugging on the consent screen.
# Changes NOTHING on the head unit; writes logs only to the USB drive.
# Created by Digilog-ELM

DURATION=60

USB=${0%/*}
if [ ! -w "$USB" ]; then
  for d in /storage/usb* /mnt/usb* /mnt/media_rw/* /storage/*; do
    [ -f "$d/NEMESIS.sh" ] && [ -w "$d" ] && USB=$d && break
  done
fi

if [ -f "$USB/.consent-probe.lock" ]; then
  OLDP=$(cat "$USB/.consent-probe.lock" 2>/dev/null)
  [ -n "$OLDP" ] && [ -d "/proc/$OLDP" ] && exit 0
fi
echo $$ > "$USB/.consent-probe.lock"

toast() {
  am broadcast -a com.hkmc.intent.action.TOAST \
    -e com.hkmc.intent.extra.TOAST_MESSAGE "$1" \
    --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1
}

STAMP=$(date +%Y%m%d-%H%M%S)
OUT="$USB/consent-probe-$STAMP"
mkdir -p "$OUT/hmgapi_logs"

log() { echo "$(date +%H:%M:%S) $*" >> "$OUT/00_probe_events.txt"; }

dumpsys_t() {
  ( dumpsys "$1" > "$2" 2>&1 ) &
  DP=$!
  W=0
  while [ $W -lt 5 ] && [ -d "/proc/$DP" ]; do
    sleep 1
    W=$((W + 1))
  done
  [ -d "/proc/$DP" ] && kill $DP 2>/dev/null && echo "(timeout)" >> "$2"
}

log "start usb=$USB boot_completed=$(getprop sys.boot_completed) model=$(getprop ro.product.model) product=$(getprop ro.build.product)"

# ---- 1. Start capturing logcat IMMEDIATELY (catches full boot & Auto Pass startup if plugged before ignition)
logcat -d -v threadtime -b main -b system -b events > "$OUT/19_logcat_before.txt" 2>&1
logcat -v threadtime -b main -b system -b events -f "$OUT/20_logcat_live.txt" -r 4096 -n 15 &
LOGPID=$!
log "live logcat started pid=$LOGPID"

# ---- 2. If plugged in before boot completes, wait until sys.boot_completed=1 (+3s settle)
BW=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ $BW -lt 90 ]; do
  sleep 1
  BW=$((BW + 1))
done
if [ $BW -gt 0 ]; then
  log "waited ${BW}s for sys.boot_completed=1"
  sleep 3
fi

toast "Consent Probe 수집 중 (60초): 공지화면 확인 후 동의함을 눌러주세요"
log "boot_ready confirm=$(getprop sys.boot.confirm_screen) show=$(getprop sys.boot.show_screen)"

# ---- 3. Auto Pass & HMG-API state
cp /data/local/tmp/auto-pass.log "$OUT/02_auto_pass_log_before.txt" 2>/dev/null
cp /data/local/tmp/auto-pass.log.1 "$OUT/02_auto_pass_log_old.txt" 2>/dev/null
cp /data/hmgapi/settings/auto-pass.json "$OUT/04_settings_json.txt" 2>/dev/null
cp /data/hmgapi/mods/auto-pass/mod.json "$OUT/05_mod_json.txt" 2>/dev/null
for f in /data/hmgapi/logs/auto-pass/* /data/hmgapi/logs/hmgapi/*; do
  [ -f "$f" ] && cp "$f" "$OUT/hmgapi_logs/" 2>/dev/null
done

{
  echo "=== mod dir ==="
  ls -la /data/hmgapi/mods/auto-pass 2>&1
  echo "=== settings dir ==="
  ls -la /data/hmgapi/settings 2>&1
  echo "=== tmp auto-pass ==="
  ls -la /data/local/tmp 2>&1 | grep -i -e auto -e hmg -e consent
  echo "=== pm path ==="
  pm path com.gen5w.autopass 2>&1
  echo "=== processes ==="
  ps 2>&1 | grep -i -e auto -e hmgapi -e dalvik -e consent
} > "$OUT/06_auto_pass_env.txt"

{
  echo "=== hmgapid ping ==="
  hmgapid ping 2>&1
  echo "=== hmgapid service-log auto-pass auto-pass-svc ==="
  hmgapid service-log auto-pass auto-pass-svc 2>&1
  echo "=== hmgapid setting-get auto-pass ==="
  hmgapid setting-get auto-pass 2>&1
} > "$OUT/07_hmgapid_check.txt"

# ---- 4. System properties, windows, activities, HKMC services BEFORE tapping Agree
getprop > "$OUT/01_getprop_before.txt" 2>&1
service list > "$OUT/10_services.txt" 2>&1
ls -la /system/framework > "$OUT/17_framework_list.txt" 2>&1
dumpsys_t window "$OUT/08_windows_before.txt"
dumpsys_t activity "$OUT/09_activities_before.txt"
dumpsys_t com.hkmc.micom.mode "$OUT/11_dumpsys_mode_before.txt"
dumpsys_t com.hkmc.factory "$OUT/12_dumpsys_factory_before.txt"
dumpsys_t com.hkmc.micom.pgs "$OUT/13_dumpsys_pgs_before.txt"
dumpsys_t com.hkmc.micom.power "$OUT/14_dumpsys_power_before.txt"
dumpsys_t com.hkmc.micom.system "$OUT/15_dumpsys_system_before.txt"
dumpsys_t com.hkmc.userprofile "$OUT/16_dumpsys_profile_before.txt"
log "before-snapshots done"

# ---- 5. Watch for 60s while consent screen shows and user taps Agree
T=0
SNAP=0
LAST_FOCUS=""
while [ $T -lt $DURATION ]; do
  sleep 2
  T=$((T + 2))
  CUR_FOCUS=$(dumpsys window windows 2>/dev/null | grep -i -e mCurrentFocus -e mFocusedApp)
  if [ "$CUR_FOCUS" != "$LAST_FOCUS" ]; then
    SNAP=$((SNAP + 1))
    log "focus_change #${SNAP} t=${T}s: $CUR_FOCUS"
    if [ $SNAP -le 6 ]; then
      dumpsys_t window "$OUT/18_windows_change_${SNAP}_t${T}s.txt"
    fi
    LAST_FOCUS="$CUR_FOCUS"
  fi
done

# ---- 6. Snapshots AFTER tapping Agree
getprop > "$OUT/21_getprop_after.txt" 2>&1
dumpsys_t window "$OUT/22_windows_after.txt"
dumpsys_t activity "$OUT/23_activities_after.txt"
dumpsys_t com.hkmc.micom.mode "$OUT/24_dumpsys_mode_after.txt"
dumpsys_t com.hkmc.factory "$OUT/25_dumpsys_factory_after.txt"
cp /data/local/tmp/auto-pass.log "$OUT/26_auto_pass_log_after.txt" 2>/dev/null
for f in /data/hmgapi/logs/auto-pass/*; do
  [ -f "$f" ] && cp "$f" "$OUT/hmgapi_logs/" 2>/dev/null
done

kill $LOGPID 2>/dev/null
sleep 1

# ---- 7. Filtered summary for quick analysis
{
  echo "=== BEFORE logcat filtered ==="
  grep -i -e AutoConsent -e AutoPass -e Consent -e Agree -e License -e confirm_screen -e show_screen -e ModeManager -e Factory -e hideConsent -e Disclaimer -e UserProfile -e hmgapi "$OUT/19_logcat_before.txt" 2>/dev/null
  echo "=== LIVE logcat filtered ==="
  grep -i -e AutoConsent -e AutoPass -e Consent -e Agree -e License -e confirm_screen -e show_screen -e ModeManager -e Factory -e hideConsent -e Disclaimer -e UserProfile -e hmgapi "$OUT"/20_logcat_live.txt* 2>/dev/null
} > "$OUT/27_summary_filtered.txt"

log "done duration=${DURATION}s focus_changes=$SNAP"
echo "done" > "$OUT/_done.txt"
rm "$USB/.consent-probe.lock" 2>/dev/null
sync
toast "Consent Probe 완료! USB를 빼셔도 됩니다"
exit 0

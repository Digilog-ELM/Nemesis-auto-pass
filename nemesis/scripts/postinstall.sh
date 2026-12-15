#!/system/bin/sh
# Standalone NEMESIS postinstall (full root, cwd /data/nemesis/apps/auto.pass).
# Installs AutoPass.apk directly (no HMG-API required) using the KitKat boot_completed toggle,
# migrates settings from older hmgapi.auto-pass if present, and sets permissions.
# Created by Digilog-ELM

umask 022
PKG_DIR="$PWD"
[ -f "$PKG_DIR/app/AutoPass.apk" ] || PKG_DIR=/data/nemesis/apps/auto.pass
APK="$PKG_DIR/app/AutoPass.apk"
DATA_DIR=/data/auto-pass

mkdir -p "$DATA_DIR"
rm -f "$DATA_DIR/.stopping"
chmod 755 "$PKG_DIR/bin/start.sh" "$PKG_DIR/bin/open.sh" 2>/dev/null

# Migrate previous HMG-API settings if standalone settings.json does not exist yet
if [ ! -f "$DATA_DIR/settings.json" ] && [ -f /data/hmgapi/settings/auto-pass.json ]; then
    cp /data/hmgapi/settings/auto-pass.json "$DATA_DIR/settings.json" 2>/dev/null
    echo "Migrated existing Auto Pass settings to $DATA_DIR/settings.json"
fi

# Stop any leftover daemon from a previous version cleanly before updating
if [ -f "$DATA_DIR/daemon.pid" ]; then
    old="$(cat "$DATA_DIR/daemon.pid" 2>/dev/null)"
    if [ -n "$old" ] && [ -r "/proc/$old/cmdline" ]; then
        case "$(cat "/proc/$old/cmdline" 2>/dev/null)" in
            *auto-pass-svc*|*AutoConsentDaemon*|*app_process*|*dalvikvm*) kill "$old" 2>/dev/null ;;
        esac
    fi
fi

# Install or update AutoPass.apk (KitKat OEM signer bypass: set sys.boot_completed=0 briefly)
[ -f "$APK" ] || { echo "Missing APK: $APK"; exit 1; }
prev_boot="$(getprop sys.boot_completed)"
setprop sys.boot_completed 0
out="$(pm install -r "$APK" 2>&1)"
rc=$?
if [ -n "$prev_boot" ]; then
    setprop sys.boot_completed "$prev_boot"
fi
echo "$out"
case "$out" in
    *Success*) ;;
    *)
        echo "APK install failed (rc=$rc): $out"
        exit 1 ;;
esac

echo "Auto Pass standalone installed successfully (by Digilog-ELM). Reboot to activate."
exit 0

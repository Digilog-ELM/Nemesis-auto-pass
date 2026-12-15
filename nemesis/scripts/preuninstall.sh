#!/system/bin/sh
# Standalone NEMESIS preuninstall (full root).
# Stops running Auto Pass daemon cleanly. Keeps settings & app data during an in-place update;
# removes AutoPass.apk, settings, and temporary logs on a real uninstall.
# Created by Digilog-ELM

umask 022
DATA_DIR=/data/auto-pass
STAGE=/data/local/tmp/nemesis/stage/auto.pass

# Signal supervisor to stop and terminate daemon safely
mkdir -p "$DATA_DIR" 2>/dev/null
echo 1 > "$DATA_DIR/.stopping" 2>/dev/null

for pf in "$DATA_DIR/supervisor.pid" "$DATA_DIR/daemon.pid"; do
    if [ -f "$pf" ]; then
        p="$(cat "$pf" 2>/dev/null)"
        if [ -n "$p" ] && [ -r "/proc/$p/cmdline" ]; then
            case "$(cat "/proc/$p/cmdline" 2>/dev/null)" in
                *auto-pass-svc*|*AutoConsentDaemon*|*auto.pass*|*app_process*|*dalvikvm*|*start.sh*)
                    kill "$p" 2>/dev/null ;;
            esac
        fi
        rm -f "$pf" 2>/dev/null
    fi
done

# Detect in-place update vs real uninstall (matches NEMESIS pkg.c cmd_install behavior)
caller="$(cat /proc/$PPID/cmdline 2>/dev/null)"
case "$caller" in
    *uninstall*) ;;
    *)
        if grep -q '^id=auto\.pass$' "$STAGE/NEMESIS.data" 2>/dev/null; then
            echo "Auto Pass update: keeping app data and settings"
            exit 0
        fi ;;
esac

# Real uninstall: remove companion APK, settings, and temp logs
pm uninstall com.gen5w.autopass >/dev/null 2>&1
rm -rf "$DATA_DIR" 2>/dev/null
rm -f /data/local/tmp/auto-pass.log /data/local/tmp/auto-pass.log.1 /data/local/tmp/auto-pass-svc.log 2>/dev/null
echo "Auto Pass standalone uninstalled cleanly"
exit 0

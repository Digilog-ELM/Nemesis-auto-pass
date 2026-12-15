#!/system/bin/sh
# Standalone NEMESIS boot service ([service.0], mode=background, uid=root) for Auto Pass v1.2.1.
# Uses /system/bin/app_process (AndroidRuntime) so Binder, ServiceManager, LocalServerSocket,
# and SystemProperties JNI bindings are initialized without requiring HMG-API.
# Created by Digilog-ELM

umask 022
PKG_DIR=/data/nemesis/apps/auto.pass
[ -f "$PKG_DIR/svc/auto-pass-svc.jar" ] || PKG_DIR="${0%/bin/start.sh}"
JAR="$PKG_DIR/svc/auto-pass-svc.jar"
DATA_DIR=/data/auto-pass
SUP_PID="$DATA_DIR/supervisor.pid"
DMN_PID="$DATA_DIR/daemon.pid"
STOP_FLAG="$DATA_DIR/.stopping"
SVC_LOG=/data/local/tmp/auto-pass-svc.log

mkdir -p "$DATA_DIR" "$DATA_DIR/dalvik-cache"
[ -f "$JAR" ] || exit 0
rm -f "$STOP_FLAG"

# Duplicate-start guard (checks /proc/<pid>/cmdline to avoid stale PID reuse)
if [ -f "$DMN_PID" ]; then
    old="$(cat "$DMN_PID" 2>/dev/null)"
    if [ -n "$old" ] && [ -r "/proc/$old/cmdline" ]; then
        case "$(cat "/proc/$old/cmdline" 2>/dev/null)" in
            *auto-pass-svc*|*AutoConsentDaemon*|*app_process*)
                exit 0 ;;
        esac
    fi
fi

echo $$ > "$SUP_PID"

unset LD_PRELOAD
export PATH="/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin"
export LD_LIBRARY_PATH="/vendor/lib:/system/lib"
export ANDROID_ROOT="/system"
export ANDROID_DATA="$DATA_DIR"
export CLASSPATH="$JAR"

# Populate BOOTCLASSPATH from /init.environ.rc if not inherited from init
if [ -z "$BOOTCLASSPATH" ] && [ -r /init.environ.rc ]; then
    while read k v rest; do
        if [ "$k" = "export" ] && [ "$v" = "BOOTCLASSPATH" ] && [ -n "$rest" ]; then
            export BOOTCLASSPATH="$rest"
            break
        fi
    done < /init.environ.rc
fi

echo "$(date +%H:%M:%S) start.sh launching app_process (jar=$JAR)" >>"$SVC_LOG"

# Supervisor loop (exits cleanly when STOP_FLAG is created or package is removed)
while [ -f "$JAR" ] && [ ! -f "$STOP_FLAG" ]; do
    /system/bin/app_process /system/bin \
        --nice-name=auto-pass-svc \
        com.gen5w.autoconsent.svc.AutoConsentDaemon \
        </dev/null >>"$SVC_LOG" 2>&1 &
    cpid=$!
    echo "$cpid" > "$DMN_PID"
    wait "$cpid"
    rc=$?
    echo "$(date +%H:%M:%S) auto-pass-svc exited rc=$rc" >>"$SVC_LOG"
    [ -f "$STOP_FLAG" ] && break
    [ -f "$JAR" ] || break
    sleep 3
done

rm -f "$DMN_PID" "$SUP_PID"
exit 0

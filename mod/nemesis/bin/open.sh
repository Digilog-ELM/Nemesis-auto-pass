#!/system/bin/sh
# NEMESIS Manager Launch entry: opens the Auto Pass settings & diagnostics screen.
[ "$(getprop sys.boot_completed)" = 1 ] || { echo "Android is still starting; wait a moment"; exit 1; }
case "$(pm path com.gen5w.autopass 2>/dev/null)" in
    package:*) ;;
    *)
        echo "Auto Pass APK is not installed yet; wait a few seconds or apply mods in HMG-API"
        exit 1 ;;
esac
out="$(am start -n com.gen5w.autopass/.MainActivity 2>&1)" || {
    echo "Failed to open Auto Pass settings: $out"
    exit 1
}
case "$out" in
    *Error:*|*Exception*)
        echo "Failed to open Auto Pass settings: $out"
        exit 1 ;;
esac
echo "Auto Pass settings opened"
exit 0

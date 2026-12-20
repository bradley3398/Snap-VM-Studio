#!/system/bin/sh
# SnapVM Studio arm64-v8a HWASan + UBSan Debug Launch Wrapper
# Usage (lab debug builds only):
#   1. Pass -DSNAPVM_ENABLE_HWASAN=ON to CMake.
#   2. Package this script as lib/arm64-v8a/wrap.sh in the debug APK.
#   3. Monitor `adb logcat | grep -E "HWAddressSanitizer|UndefinedBehaviorSanitizer"`.

HERE="$(cd "$(dirname "$0")" && pwd)"
export LD_HWASAN=1
export HWASAN_OPTIONS="log_to_syslog=false:abort_on_error=1:halt_on_error=1"
export UBSAN_OPTIONS="print_stacktrace=1:halt_on_error=1"

cmd=$1
shift

os_version=$(getprop ro.build.version.sdk)
if [ "$os_version" -eq "27" ]; then
  cmd="$cmd -Xrunjdwp:transport=dt_android_adb,suspend=n,server=y -Xcompiler-option --debuggable $@"
elif [ "$os_version" -eq "28" ]; then
  cmd="$cmd -XjdwpProvider:adbconnection -XjdwpOptions:suspend=n,server=y -Xcompiler-option --debuggable $@"
else
  cmd="$cmd -XjdwpProvider:adbconnection -XjdwpOptions:suspend=n,server=y $@"
fi

exec $cmd

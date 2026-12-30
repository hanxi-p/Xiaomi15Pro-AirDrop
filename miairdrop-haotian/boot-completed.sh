#!/system/bin/sh
set -eu
MODDIR=${0%/*}
. "$MODDIR/config.sh"
trap 'finish_boot_step BOOT_COMPLETED' EXIT
mkdir -p "$LOGDIR" "$STATE"
exec >>"$LOGDIR/boot-completed.log" 2>&1

boot=$(cat /proc/sys/kernel/random/boot_id)
[ "$(getprop sys.boot_completed)" = 1 ]

if [ -e "$STATE/skipped" ]; then
    printf 'BOOT_COMPLETED_SKIPPED_ANTI_BOOTLOOP boot=%s\n' "$boot"
    exit 0
fi

[ "$(cat "$STATE/source_ready")" = "$boot" ]
[ "$(cat /sys/module/firmware_class/parameters/path)" = "$FIRMWARE_PATH" ]
[ "$(sha256sum "$FIRMWARE_PATH/peach/amss20.bin" | cut -d ' ' -f 1)" = "$FW_SHA256" ]

# Confirm S26 Ultra Wonder firmware booted cleanly (fallback to dumpsys wifi if dmesg rolled)
fw_ok=0
if [ -r /data/adb/ksu/log/dmesg.log ] && grep -q 'Firmware build version *: *200c002e' /data/adb/ksu/log/dmesg.log; then
    fw_ok=1
elif dmesg | grep -q 'Firmware build version *: *200c002e'; then
    fw_ok=1
elif dumpsys wifi 2>/dev/null | grep -q '2\.0\.0\.1\.46\.17'; then
    fw_ok=1
fi
printf 'fw_ok=%s\n' "$fw_ok"
dmesg | grep -iE 'Firmware build version|MIAIRDROP_SOURCE_READY|mhi_110e' | tail -n 15 || true

rm -f "$STATE/pending"
if [ "$fw_ok" = 1 ]; then
    if reply=$(cmd wifi status 2>&1); then rc=0; else rc=$?; fi
    printf '%s\n' "$reply"
    printf 'WIFI_STATUS_EXIT=%s\n' "$rc"
    printf '%s\n' "$boot" >"$STATE/committed.new"
    mv "$STATE/committed.new" "$STATE/committed"
    sync
    printf 'BOOT_COMPLETED_COMMITTED boot=%s\n' "$boot"
else
    printf 'BOOT_COMPLETED_FW_NOT_200C002E boot=%s\n' "$boot"
    exit 1
fi

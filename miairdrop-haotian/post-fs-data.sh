#!/system/bin/sh
set -eu
umask 077
MODDIR=${0%/*}
cd "$MODDIR"
. ./config.sh
trap 'finish_boot_step POST_FS' EXIT
rm -rf "$LOGDIR"
mkdir -p "$LOGDIR" "$STATE"
chmod 700 "$LOGDIR" "$STATE"
rm -f "$STATE/attempted" "$STATE/source_ready" "$STATE/committed"
exec >"$LOGDIR/post-fs-data.log" 2>&1

boot=$(cat /proc/sys/kernel/random/boot_id)

# 1-boot anti-bootloop guard (replaces KSU preinit fw_select)
if [ -e "$STATE/pending" ]; then
    mv -f "$STATE/pending" "$STATE/skipped"
    sync
    printf 'previous boot unconfirmed; staying on stock firmware\n'
    printf '<4>MIAIRDROP_SKIPPED_STOCK boot=%s\n' "$boot" >/dev/kmsg
    exit 0
fi

check_platform
for directory in /data /data/adb /data/adb/modules "$MODDIR" "$MODDIR/firmware" "$FIRMWARE_PATH" "$FIRMWARE_PATH/peach"; do
    [ -d "$directory" ] && [ ! -L "$directory" ]
done
image=$FIRMWARE_PATH/peach/amss20.bin
[ -f "$image" ] && [ ! -L "$image" ]
[ "$(sha256sum "$image" | cut -d ' ' -f 1)" = "$FW_SHA256" ]

# Self-heal SELinux labels before firmware_class direct load
chcon u:object_r:adb_data_file:s0 "$MODDIR" "$MODDIR/firmware" 2>/dev/null || true
chcon -R u:object_r:firmware_file:s0 "$FIRMWARE_PATH"

# Write pending marker durably BEFORE changing firmware_class path
printf '%s\n' "$boot" >"$STATE/pending"
sync
printf '%s' "$FIRMWARE_PATH" >/sys/module/firmware_class/parameters/path
[ "$(cat /sys/module/firmware_class/parameters/path)" = "$FIRMWARE_PATH" ]

printf '%s\n' "$boot" >"$STATE/source_ready"
sync
printf '<6>MIAIRDROP_SOURCE_READY boot=%s path=%s\n' "$boot" "$FIRMWARE_PATH" >/dev/kmsg
printf 'POST_FS_OK boot=%s path=%s\n' "$boot" "$FIRMWARE_PATH"

#!/system/bin/sh
set -eu
MODDIR=${0%/*}
umask 077
. "$MODDIR/config.sh"
# KSU runs late_start scripts asynchronously; this child waits for boot and the
# firmware commit. No repeated polling remains once Binder is ready.
/data/adb/ksu/bin/busybox nohup /data/adb/ksu/bin/busybox sh \
    "$MODDIR/controller.sh" </dev/null >>"$LOGDIR/controller.log" 2>&1 &

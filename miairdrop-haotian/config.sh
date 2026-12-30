FIRMWARE_PATH=/data/adb/modules/miairdrop/firmware/71fc5c2eb2df048b
FW_SHA256=71fc5c2eb2df048b6c4b494564cfbef730db879a3d8b4426c31ad23b5d448860
PACKAGE=com.miui.mishare.connectivity
MISHARE_MIN_VERSION_CODE=50404
INSTANCE=com.domestic.xoscomm.IDomesticXOsComm/default
STATE=$MODDIR/state
LOGDIR=$MODDIR/logs

finish_boot_step() {
    step_exit=$?
    printf '%s_EXIT=%s\n' "$1" "$step_exit"
    if [ "$step_exit" != 0 ]; then touch "$MODDIR/disable"; fi
    sync
}

check_platform() {
    [ "$(getprop ro.hardware)" = qcom ] || {
        printf '%s\n' '仅支持高通平台（ro.hardware=qcom）。' >&2
        return 1
    }
    uname -r | grep -Eq '^6[.]6[.][0-9]+([-+].*)?$' || {
        printf '%s\n' '仅支持 6.6.x 内核。' >&2
        return 1
    }
}

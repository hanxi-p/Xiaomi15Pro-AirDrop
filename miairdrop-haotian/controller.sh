#!/system/bin/sh
# Late boot activation. Kernel ownership is never force-released.
set -eu
umask 077
MODDIR=${0%/*}
cd "$MODDIR"
. ./config.sh
exec 9>"$STATE/lock"
flock -n 9 || exit 0
BOOT=$(cat /proc/sys/kernel/random/boot_id)
phase=PRECHECK
settings_saved=false
activation_complete=false
original_retired=false
child=
phase_description() {
    case "$phase" in
        PRECHECK) printf '准备启动模块';;
        WAIT_BOOT) printf '等待系统启动完成';;
        CHECK_PLATFORM) printf '检查平台和内核';;
        WAIT_STOCK_WLAN) printf '等待原厂 WLAN 驱动初始化';;
        WAIT_SERVICE_MANAGER) printf '等待系统服务响应';;
        CHECK_EXISTING_BINDER|EXISTING_BINDER) printf '检查互传服务是否已运行';;
        WAIT_FIRMWARE_COMMIT) printf '等待固件验证完成';;
        VERIFY_FIRMWARE) printf '检查固件路径和文件';;
        WAIT_MISHARE_PACKAGE) printf '读取小米互传信息';;
        CHECK_MISHARE_VERSION) printf '检查小米互传版本';;
        RESOLVE_MISHARE_UID) printf '读取小米互传用户标识';;
        NETWORK_FACTORY) printf '检查小米互传权限';;
        WAIT_ANDROID_SETTINGS) printf '读取 Wi-Fi 设置';;
        SNAPSHOT_PREFERENCES) printf '保存 Wi-Fi 设置';;
        QUIET_WLAN) printf '停止 Wi-Fi 服务';;
        UNLOAD_STOCK) printf '卸载原厂 WLAN 驱动';;
        LOAD_PROVIDER) printf '加载 WLAN 驱动';;
        WAIT_ORDINARY_WLAN) printf '等待 WLAN 初始化完成';;
        LOAD_CONSUMER) printf '加载互传驱动';;
        PUBLISH_BINDER) printf '启动互传服务';;
        RESTORE_PREFERENCES) printf '恢复 Wi-Fi 设置';;
        READY) printf '完成互传服务启动';;
        BACKEND_EXITED) printf '运行互传服务';;
        *) printf '准备启动模块';;
    esac
}
status() {
    printf '%s phase=%s %s\n' "$(cat /proc/uptime)" "$phase" "$*"
    # Manager display failures must not interrupt activation or recovery.
    if description=$(sed -n 's/^description=//p' "$MODDIR/module.prop"); then
        if [ "$phase" = READY ]; then
            timeout 5 /data/adb/ksud module config set --temp override.description "$description" || true
        else
            timeout 5 /data/adb/ksud module config set --temp override.description "$description | $*" || true
        fi
    fi
}
# Pipe Android replies so system_server never inherits the private log FD.
android_limited() {
    android_limit=$1
    shift
    if reply=$(timeout "$android_limit" "$@" 2>&1); then rc=0; else rc=$?; fi
    printf '%s\n' "$reply"
    return "$rc"
}
android() { android_limited 25 "$@"; }
check_xos_service() {
    if service_reply=$(android_limited 5 /system/bin/service check "$INSTANCE"); then
        case "$service_reply" in
            "Service $INSTANCE: found") return 0 ;;
            "Service $INSTANCE: not found") return 1 ;;
        esac
    fi
    printf '%s\n' "$service_reply" >&2
    return 2
}
wait_for_dependency() {
    dependency_limit=$1
    dependency_message=$2
    dependency_timeout_message=$3
    shift 3
    status "$dependency_message"
    dependency_count=0
    while :; do
        if "$@"; then return 0; fi
        dependency_count=$((dependency_count+1))
        if [ "$dependency_count" = 1 ]; then
            printf 'dependency_not_ready phase=%s limit=%s interval_seconds=2\n' "$phase" "$dependency_limit"
        fi
        if [ "$dependency_count" -ge "$dependency_limit" ]; then
            status "$dependency_timeout_message"
            return 1
        fi
        sleep 2
    done
}

preferences_available() {
    saved_wifi=$(android_limited 5 /system/bin/settings get global wifi_on) || return 1
    saved_scan=$(android_limited 5 /system/bin/settings get global wifi_scan_always_enabled) || return 1
    case "$saved_wifi" in 0|3|null) saved_wifi=0;; 1|2) saved_wifi=1;; *) return 1;; esac
    case "$saved_scan" in 0|null) saved_scan=0;; 1) :;; *) return 1;; esac
    # Wi-Fi services may be absent while disabled; their state is not a gate.
    case "$(getprop init.svc.vendor.wifi_hal_legacy)" in
        running|restarting) saved_hal=running;; *) saved_hal=stopped;;
    esac
    case "$(getprop init.svc.wpa_supplicant)" in
        running|restarting) saved_wpa=running;; *) saved_wpa=stopped;;
    esac
}
boot_ready() { [ "$(getprop sys.boot_completed 2>/dev/null)" = 1 ]; }
stock_ready() { [ "$(cat /sys/module/qca_cld3_peach_v2/initstate 2>/dev/null)" = live ]; }
firmware_commit_ready() { [ -f "$STATE/committed" ]; }
service_manager_ready() {
    if check_xos_service; then
        existing_xos=true
    else
        [ "$?" = 1 ] || return 1
        existing_xos=false
    fi
}
package_available() {
    package_dump=$(android_limited 5 /system/bin/dumpsys package "$PACKAGE") || return 1
    package_listing=$(android_limited 5 /system/bin/cmd package list packages -U --user 0 "$PACKAGE") || return 1
    [ -n "$package_dump" ] && [ -n "$package_listing" ]
}

wait_service() {
    count=0
    while [ "$(getprop "init.svc.$1")" != "$2" ]; do
        count=$((count+1))
        [ "$count" -lt 25 ] || return 1
        sleep 1
    done
}
restore_preferences() {
    # Only our saved Wi-Fi/scan/service values are restored; Bluetooth is never
    # changed.
    . "$STATE/preferences"
    if [ "$saved_hal" = running ]; then /system/bin/start vendor.wifi_hal_legacy; fi
    if [ "$saved_wpa" = running ]; then /system/bin/start wpa_supplicant; fi
    if [ "$saved_scan" = 1 ]; then scan_word=enabled; else scan_word=disabled; fi
    if [ "$saved_wifi" = 1 ]; then wifi_word=enabled; else wifi_word=disabled; fi
    android /system/bin/cmd wifi set-scan-always-available "$scan_word"
    android /system/bin/cmd wifi set-wifi-enabled "$wifi_word"
}
fail() {
    failure=$?
    trap - EXIT HUP INT TERM
    # Android can terminate processes after sys.powerctl is no longer readable.
    # A completed activation must not disable the following normal boot.
    if [ "$activation_complete" = true ]; then exit "$failure"; fi
    if [ "$failure" != 0 ]; then
        touch "$MODDIR/disable"
        status "启动失败：$(phase_description)；模块已停用，重新启用并重启后可重试。" || true
        # Do not unload a candidate after an unconfirmed init/SSR/native state.
        if [ "$settings_saved" = true ] && [ -d /sys/module/qca_cld3_peach_v2 ]; then
            if [ "$original_retired" = false ] &&
               [ "$(cat /sys/module/qca_cld3_peach_v2/initstate)" = live ]; then
                restore_preferences || true
            fi
        fi
        rm -f "$STATE/preferences" "$STATE/preferences.new" "$STATE/pending"
    fi
    exit "$failure"
}
trap fail EXIT
on_signal() {
    if [ "$activation_complete" = true ]; then
        trap - EXIT HUP INT TERM
        exit 0
    fi
    exit 74
}
trap on_signal HUP INT TERM
[ "$(id -u)" = 0 ]
phase=WAIT_BOOT
wait_for_dependency 150 '等待系统启动完成…' '系统尚未启动完成，等待超时。' boot_ready
phase=CHECK_PLATFORM
check_platform
[ ! -e "$STATE/attempted" ] || exit 0
[ ! -d /sys/module/wonder ]
for iface in xos0 wonder0 wondertap0; do [ ! -d /sys/class/net/$iface ]; done
phase=WAIT_STOCK_WLAN
wait_for_dependency 60 '等待原厂 WLAN 驱动初始化…' '原厂 WLAN 驱动未完成初始化，等待超时。' stock_ready
phase=WAIT_SERVICE_MANAGER
wait_for_dependency 30 '等待系统服务响应…' '系统服务查询未成功，等待超时。' service_manager_ready
phase=CHECK_EXISTING_BINDER
if [ "$existing_xos" = true ]; then
    phase=EXISTING_BINDER
    false
fi
phase=WAIT_FIRMWARE_COMMIT
wait_for_dependency 90 '等待固件验证完成…' '固件验证未完成，等待超时。' firmware_commit_ready
[ "$(cat "$STATE/committed")" = "$BOOT" ]
phase=VERIFY_FIRMWARE
[ "$(cat /sys/module/firmware_class/parameters/path)" = "$FIRMWARE_PATH" ]
[ -s "$FIRMWARE_PATH/peach/amss20.bin" ]
phase=WAIT_MISHARE_PACKAGE
wait_for_dependency 30 '等待读取小米互传信息…' '无法读取小米互传信息，等待超时。' package_available
phase=CHECK_MISHARE_VERSION
if ! printf '%s\n' "$package_dump" | awk -v minimum="$MISHARE_MIN_VERSION_CODE" -f "$MODDIR/check-version.awk"; then
    status '互传版本过低或无法读取，请安装小米互传 5.4.4 或更新版本。'
    false
fi
phase=RESOLVE_MISHARE_UID
printf '%s\n' "$package_listing"
mishare_uid=$(printf '%s\n' "$package_listing" | awk -v package="$PACKAGE" '
    NF == 2 && $1 == "package:" package && $2 ~ /^uid:[0-9]+$/ {
        sub(/^uid:/, "", $2); print $2
    }')
case "$mishare_uid" in ''|*[!0-9]*) false;; esac
# Match the existing frontend's numeric argument range, not one phone's UID.
[ "$mishare_uid" -ge 10000 ] && [ "$mishare_uid" -le 199999 ]
phase=NETWORK_FACTORY
permission=android.permission.NETWORK_FACTORY
# Installation owns the persistent grant. Boot only verifies it.
if ! printf '%s\n' "$package_dump" | grep -Fq "$permission: granted=true"; then
    status '系统授权缺失，请重新安装本模块。'
    false
fi
prepare_vht_rx_ini() {
    ini_source=$1
    ini_dir=$2
    ini=$ini_dir/WCNSS_qcom_cfg.ini
    temporary=$ini.pending

    rm -f "$ini" "$temporary" || return 1
    [ -r "$ini_source" ] || return 1
    mkdir -p "$ini_dir" || return 1
    if ! awk '
        /^[[:space:]]*dp_rx_buffer_size[[:space:]]*=/ { next }
        /^[[:space:]]*END[[:space:]]*$/ && !written {
            print "dp_rx_buffer_size=4096"
            written=1
        }
        { print }
        END { if (!written) exit 1 }
    ' "$ini_source" >"$temporary" ||
        ! chmod 0755 "$FIRMWARE_PATH/wlan" "$FIRMWARE_PATH/wlan/qca_cld" "$ini_dir" ||
        ! chmod 0644 "$temporary" ||
        ! chcon u:object_r:firmware_file:s0 "$FIRMWARE_PATH/wlan" "$FIRMWARE_PATH/wlan/qca_cld" "$ini_dir" "$temporary" ||
        ! mv -f "$temporary" "$ini"; then
        rm -f "$temporary"
        return 1
    fi
}

XOS_AWDL_VHT_RX=0
ini_rel=wlan/qca_cld/peach_v2
if prepare_vht_rx_ini "/vendor/firmware/$ini_rel/WCNSS_qcom_cfg.ini" "$FIRMWARE_PATH/$ini_rel"; then
    XOS_AWDL_VHT_RX=1
    printf 'WLAN INI: dp_rx_buffer_size=4096 (%s)\n' "$FIRMWARE_PATH/$ini_rel"
else
    printf 'WLAN INI: stock RX settings selected\n'
fi
export XOS_AWDL_VHT_RX

phase=WAIT_ANDROID_SETTINGS
wait_for_dependency 30 '等待读取 Wi-Fi 设置…' '无法读取 Wi-Fi 设置，等待超时。' preferences_available
phase=SNAPSHOT_PREFERENCES
printf 'saved_wifi=%s\nsaved_scan=%s\nsaved_hal=%s\nsaved_wpa=%s\n' \
    "$saved_wifi" "$saved_scan" "$saved_hal" "$saved_wpa" >"$STATE/preferences.new"
mv "$STATE/preferences.new" "$STATE/preferences"
settings_saved=true
touch "$STATE/attempted"
sync
phase=QUIET_WLAN
status '正在接入原厂互传…'
android /system/bin/am force-stop "$PACKAGE"
android /system/bin/cmd wifi set-scan-always-available disabled
android /system/bin/cmd wifi set-wifi-enabled disabled
/system/bin/stop wpa_supplicant
/system/bin/stop vendor.wifi_hal_legacy
wait_service wpa_supplicant stopped
wait_service vendor.wifi_hal_legacy stopped
[ "$(cat /sys/module/qca_cld3_peach_v2/initstate)" = live ]
[ "$(cat /sys/module/qca_cld3_peach_v2/refcnt)" = 0 ]
[ -z "$(ls /sys/module/qca_cld3_peach_v2/holders)" ]
phase=UNLOAD_STOCK
/system/bin/rmmod qca_cld3_peach_v2
original_retired=true
[ ! -d /sys/module/qca_cld3_peach_v2 ]
phase=LOAD_PROVIDER
/system/bin/insmod "$MODDIR/kmod/qca_cld3_peach_v2.ko" \
    prealloc_disabled=1 qdf_log_dump_at_kernel_enable=1 wonder_allow_mcc=1 \
    wonder_idle_rearm=1 wonder_hw_rate_adaptation=1 wonder_hw_ampdu=1 wonder_hw_channel_schedule=1 wonder_ast_override=1
[ "$(cat /sys/module/qca_cld3_peach_v2/initstate)" = live ]
[ "$(cat /sys/module/qca_cld3_peach_v2/parameters/wonder_allow_mcc)" = Y ]
count=0
while [ ! -d /sys/class/net/wlan0 ]; do
    count=$((count+1))
    [ "$count" -lt 30 ]
    sleep 1
done
phase=WAIT_ORDINARY_WLAN
# Restoring the global switch only queues a framework transition. IFF_UP is
# published after ndo_open completes its WMI/service setup. Loading Wonder
# before this can fail its real GET_CAP with EOPNOTSUPP, even after insmod=0.
/system/bin/start vendor.wifi_hal_legacy
/system/bin/start wpa_supplicant
android /system/bin/cmd wifi set-wifi-enabled enabled
count=0
while :; do
    flags=$(cat /sys/class/net/wlan0/flags)
    if [ "$((flags & 1))" = 1 ]; then break; fi
    count=$((count+1))
    [ "$count" -lt 45 ]
    sleep 1
done
phase=LOAD_CONSUMER
/system/bin/insmod "$MODDIR/kmod/wonder.ko" runtime_stage=2 tx_enabled=1 physical_name=wondertap0
count=0
while [ ! -r /proc/sys/net/wonder/wonder_enable ]; do
    count=$((count+1))
    [ "$count" -lt 15 ]
    sleep 1
done
[ "$(cat /proc/sys/net/wonder/wonder_enable)" = 0 ]
printf '1\n' >/proc/sys/net/wonder/wonder_enable
[ "$(cat /proc/sys/net/wonder/wonder_enable)" = 1 ]
phase=PUBLISH_BINDER
"$MODDIR/bin/xos_bridge" --probe builtin
phase=RESTORE_PREFERENCES
restore_preferences
phase=PUBLISH_BINDER
"$MODDIR/bin/xos_bridge" --serve builtin "$mishare_uid" &
child=$!
count=0
while :; do
    kill -0 "$child"
    if check_xos_service; then break; else [ "$?" = 1 ]; fi
    count=$((count+1))
    [ "$count" -lt 12 ]
    sleep 1
done
rm "$STATE/preferences"
sync
ensure_lsposed_scope() {
    if [ -x /data/adb/lspd/cli ] && /system/bin/pm path io.github.wxxsfxyzm.miairdrop.coex >/dev/null 2>&1; then
        /data/adb/lspd/cli modules enable io.github.wxxsfxyzm.miairdrop.coex >/dev/null 2>&1 || true
        /data/adb/lspd/cli scope set io.github.wxxsfxyzm.miairdrop.coex "$PACKAGE/0" >/dev/null 2>&1 || true
        printf 'lsposed_scope_synced=1\n'
    fi
}
phase=READY
activation_complete=true
ensure_lsposed_scope || true
status '已就绪：使用小米原厂「与 Apple 设备互传」。'
# Block in wait, rather than polling or respawning a possibly quarantined stack.
# During Android shutdown init owns process teardown; no WLAN unload is attempted.
if wait "$child"; then child_rc=0; else child_rc=$?; fi
if [ -n "$(getprop sys.powerctl)" ]; then
    trap - EXIT HUP INT TERM
    exit 0
fi
phase=BACKEND_EXITED
printf 'backend_exit=%s\n' "$child_rc"
# No same-boot restart or unload: native ownership may need recovery. A fresh
# normal boot starts from stock; sys.powerctl alone is not a reliable detector
# of why a fully initialized backend exited.
status '互传服务已退出；本次开机停止接入，请重启或停用模块。'
false

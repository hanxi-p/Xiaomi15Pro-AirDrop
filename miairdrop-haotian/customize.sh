#!/system/bin/sh
[ "$KSU" = true ] || [ "$APATCH" = true ] || [ "$MAGISK_VER_CODE" -gt 0 ] 2>/dev/null || true
MODDIR=$MODPATH
. "$MODPATH/config.sh"

ui_print "*********************************************"
ui_print " 小米 15 Pro 原生隔空投送 (Wonder 极速版)"
ui_print " 版本: v3.0.0 (适配 haotian / 6.6.118)"
ui_print " 致谢: 酷安 @小白 RIDER / wxxsfxyzm / ColdLemonTea"
ui_print "*********************************************"

check_platform || abort '平台或内核不符合要求（需要高通 6.6.x）。'
DEV="$(getprop ro.product.device)"
if [ "$DEV" != "haotian" ]; then
  ui_print "警告: 当前机型为 '$DEV'（本包已在 haotian 实测），继续校验..."
fi

/system/bin/dumpsys package "$PACKAGE" 2>/dev/null | awk -v minimum="$MISHARE_MIN_VERSION_CODE" -f "$MODPATH/check-version.awk" || \
  abort '请先将「小米互传」更新至 5.4.4 或更新版本。'

if [ -f "$MODPATH/SHA256SUMS.txt" ]; then
  ui_print "- 正在校验包内文件 SHA-256..."
  (cd "$MODPATH" && sha256sum -c SHA256SUMS.txt) || abort 'SHA-256 校验失败，安装包可能已损坏！'
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
for script in post-fs-data.sh boot-completed.sh service.sh controller.sh; do
    set_perm "$MODPATH/$script" 0 0 0755
done
set_perm "$MODPATH/bin/xos_bridge" 0 0 0755
mkdir -p "$STATE" "$LOGDIR"
set_perm_recursive "$STATE" 0 0 0700 0600
set_perm_recursive "$LOGDIR" 0 0 0700 0600

# Ensure correct SELinux labels so kernel can traverse adb_data_file and read firmware_file
chcon -R u:object_r:adb_data_file:s0 "$MODPATH" 2>/dev/null || true
chcon -R u:object_r:firmware_file:s0 "$FIRMWARE_PATH" 2>/dev/null || \
  chcon -R u:object_r:firmware_file:s0 "$MODPATH/firmware/71fc5c2eb2df048b" 2>/dev/null || true

/system/bin/pm grant "$PACKAGE" android.permission.NETWORK_FACTORY || \
  abort '无法授予小米互传 NETWORK_FACTORY 权限。'

# Disable legacy Monitor-mode module if present to avoid conflicts
if [ -d /data/adb/modules/xiaomi15-airdrop ]; then
  touch /data/adb/modules/xiaomi15-airdrop/disable
  ui_print "- 已自动停用旧版 xiaomi15-airdrop 模块避免冲突"
fi

ui_print "- 安装完成！请重启手机使 Wonder 极速栈生效。"
ui_print "- 建议配合安装 MiAirDrop.5GHz_1.1.0.apk（LSPosed 勾选小米互传）"
ui_print "  以开启 5 GHz Wi-Fi 并发与后台 10 分钟所有人可见。"

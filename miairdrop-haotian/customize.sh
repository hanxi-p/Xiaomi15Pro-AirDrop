#!/system/bin/sh
[ "$KSU" = true ] || [ "$APATCH" = true ] || [ "$MAGISK_VER_CODE" -gt 0 ] 2>/dev/null || true
MODDIR=$MODPATH
. "$MODPATH/config.sh"

ui_print "*********************************************"
ui_print " 小米 15 Pro 原生隔空投送 (Wonder 极速版)"
ui_print " 版本: v3.1.0 (适配 haotian / 6.6.118)"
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

COEX_PKG=io.github.wxxsfxyzm.miairdrop.coex
COEX_APK="$MODPATH/apk/MiAirDrop.5GHz_1.2.0.apk"
if [ -f "$COEX_APK" ]; then
  ui_print "- 正在自动安装 MiAirDrop 5GHz 插件 (v1.2.0)..."
  cp "$COEX_APK" /data/local/tmp/miairdrop_5ghz.apk 2>/dev/null || true
  chmod 0644 /data/local/tmp/miairdrop_5ghz.apk 2>/dev/null || true
  if ! /system/bin/pm install -r /data/local/tmp/miairdrop_5ghz.apk >/dev/null 2>&1; then
    ui_print "  (检测到签名变化，正在卸载旧版插件后重新安装...)"
    /system/bin/pm uninstall "$COEX_PKG" >/dev/null 2>&1 || true
    /system/bin/pm install /data/local/tmp/miairdrop_5ghz.apk >/dev/null 2>&1 || \
      /system/bin/pm install "$COEX_APK" >/dev/null 2>&1 || \
      ui_print "  (提示: 自动安装 5GHz 插件失败，可重启后手动安装模块内的 apk/MiAirDrop.5GHz_1.2.0.apk)"
  fi
  rm -f /data/local/tmp/miairdrop_5ghz.apk
fi

if [ -x /data/adb/lspd/cli ] && /system/bin/pm path "$COEX_PKG" >/dev/null 2>&1; then
  ui_print "- 正在自动启用 MiAirDrop 5GHz 并设置小米互传作用域..."
  /data/adb/lspd/cli modules enable "$COEX_PKG" >/dev/null 2>&1 || true
  /data/adb/lspd/cli scope set "$COEX_PKG" "$PACKAGE/0" >/dev/null 2>&1 || true
fi

# Disable legacy Monitor-mode module if present to avoid conflicts
if [ -d /data/adb/modules/xiaomi15-airdrop ]; then
  touch /data/adb/modules/xiaomi15-airdrop/disable
  ui_print "- 已自动停用旧版 xiaomi15-airdrop 模块避免冲突"
fi

ui_print "- 安装完成！请重启手机使 Wonder 极速栈生效。"
ui_print "- 已内置 MiAirDrop 5GHz 插件 (v1.2.0) 并尝试自动启用。"
ui_print "- 可在 SukiSU / KernelSU 模块 WebUI 中开关「关闭 10 分钟自动关闭」。"

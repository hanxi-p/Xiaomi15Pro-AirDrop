# Xiaomi 15 Pro (`haotian`) Native AirDrop

**基于 [`Th0rgal/qualcomm-airdrop`](https://github.com/Th0rgal/qualcomm-airdrop) 与 [`DarkXonline/qualcomm-airdrop`](https://github.com/DarkXonline/qualcomm-airdrop) 深度定制的小米 15 Pro (`haotian`) 原生苹果隔空投送（AWDL）一键刷入模块。**

- **纯内存热加载**：不修改 `/vendor`、`/vendor_dlkm` 或 `/boot`，开机默认不替换官方驱动，支持一键还原小米原版 Wi-Fi 驱动。
- **单一 APK 融合**：App + HyperOS 超级岛 LSPosed Hook + Magisk / SukiSU / KernelSU 模块打包为单个一键刷入 `.zip`。
- **配套内核 CI 仓库**：[`hanxi-p/Xiaomi15Pro-AirDrop-Kernel`](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop-Kernel)（`v8-ndi-rx-bridge`，13/13 ABI PASS）。

---

## 上游开源组件与致谢（我们使用了哪些人的什么）

本项目站在以下开源社区工作的肩膀上构建，特此明确列出各组件来源与用途：

| 项目 / 作者 | 本项目使用的内容 |
|---|---|
| **[CodeLinaro / Qualcomm](https://git.codelinaro.org/clo/la/platform/vendor/qcom-opensource/wlan/qcacld-3.0)** (`qcacld-3.0`, `qca-wifi-host-cmn`, `fw-api` @ `WLAN.LA.1.0.r1-07500/07800-pakala.0`) | SM8750 / FastConnect 7900 (`peach_v2`) 开源 Wi-Fi 内核驱动基底。 |
| **[SEEMOO Lab](https://github.com/seemoo-lab/opendrop)** (`opendrop` & `owl`) | Apple AWDL / AirDrop 协议逆向研究成果与开源奠基。 |
| **`omdrop` / `owly`** | Rust 编写的用户态 AWDL 协议栈（`awdl0` TAP 虚拟网卡、mDNS `_airdrop._tcp` 广播、HTTPS/TLS `8771/8770` 传输引擎）。 |
| **[`Th0rgal/qualcomm-airdrop`](https://github.com/Th0rgal/qualcomm-airdrop)** | 高通 `qcacld-3.0` 并发 NDI + Monitor AWDL 补丁架构、Android 伴侣 App（Compose UI / Share Sheet / QS Tile / BLE Continuity `0x05` 唤醒）与 Magisk 模块框架。 |
| **[`DarkXonline/qualcomm-airdrop`](https://github.com/DarkXonline/qualcomm-airdrop)** (`dada` `v1.1.0`–`v1.9.1`) | SM8750 `peach_v2` 纯内存热加载与防无限重启守卫、HyperOS 超级岛基础适配、Live Photo (`.pvt`) ↔ 小米动态照片 (`MVIMG_*.jpg`) 双向互转、传输历史/取消与按需守护进程 `airdropd`。 |
| **LSPosed / Xposed API** | HyperOS SystemUI 超级岛原生外观 Hook 接口。 |

---

## 本项目自主完成的工作（我们自己做了什么）

1. **小米 15 Pro (`haotian`) + HyperOS 4 (`OS4.0.100.1.XEQCNXM`, `6.6.118`) 完整移植与 13/13 ABI 云端 CI**
   - 建立 [`hanxi-p/Xiaomi15Pro-AirDrop-Kernel`](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop-Kernel) GitHub Actions 自动编译与 13 项 ABI 校验流水线（vermagic / 符号 / CRC / CFI / `cfg80211_ops` 尺寸严格对齐）。
2. **内核驱动 v1 → v8 深度优化与固件边界实测**
   - `peach_v2` 双 LMAC 与 `RXDMA_BUF` 过滤器保留、5 GHz 80 MHz（VHT 2SS + 多包 A-MSDU）、移除会触发 TQM SSR 的危险 `to_fw=0` 模式，以及 NDI Peer / `peer_assoc` / REO ADDBA / NDI RX 桥接源码审计与真机验证。
3. **默认 5 GHz Ch 149 / 80 MHz（稳定优先）+ 自动 Wi-Fi 恢复**
   - 彻底去掉 2.4 GHz 默认退回与每 10 秒 2.5 秒的跳频黑洞；锁定经真机验证最稳的 `VHT MCS 7 2SS`、`awdl_attempts=4`（消除 `tx_st=3` TLS 握手重传）。
   - 开启隔空投送自动独占 5 GHz 射频；关闭或任意启动失败路径都会自动恢复并重连 `wlan0` Wi-Fi。
4. **修复安卓 → iPhone 发送超时**
   - 在 `AirDropTransferService` 全程保活 BLE-5 Continuity `0x05` 唤醒脉冲，防止关闭分享面板后唤醒中断。
   - 在 `airdropctl send` 前预写目标设备 EUI-64 IPv6 邻居缓存（`seed_awdl_neigh`），省去 ICMPv6 NS 广播等待，从 30 秒超时修复为秒级弹框发送。
5. **稳定性守护（`airdropd` + `airdropctl`）**
   - 生产模式强制归零所有实验性 v8 NDI 开关，防止误触导致无法发现。
   - 在 `airdropd` 中加入 `check_owly_watchdog()` 自动自愈：检测到 `owly standalone` 或 `owly receive` 异常退出时自动拉起恢复。
6. **单 APK 融合 + HyperOS 超级岛与界面重构**
   - 将独立 LSPosed 模块合并进单一 APK（支持 `zygisk_vector` CLI 开机自动启用 `com.android.systemui/0` 作用域）。
   - 重构超级岛 OLED 纯黑 / 浅色高对比度配色、居中圆点图标、圆形 `×` 取消按键、后台就绪胶囊（`id=8774`）、驱动切换与一键还原二合一。
7. **`haotian` 专属一键刷入包（`v2.0.0`）**
   - 修正 `customize.sh` 机型与原版驱动 SHA-256 校验，整合 v8 `.ko` + 最新 Release APK + `owly` + 全量 LF-only `SHA256SUMS.txt`。

---

## 支持机型

| 机型 | SoC / Wi-Fi 芯片 | 系统 / 内核 | 状态 |
|---|---|---|---|
| **Xiaomi 15 Pro (`haotian`)** | SM8750 / FastConnect 7900 (`peach_v2`) | HyperOS 4 (`OS4.0.100.1.XEQCNXM`, `6.6.118`) | ✅ 可用（[Release v2.0.0](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop/releases/tag/v2.0.0)） |
| Xiaomi 15 (`dada`) | SM8750 / WCN7851 (`peach_v2`) | HyperOS 3 (`OS3.0.307.0.WOCCNXM`, `6.6.118`) | 上游 `v1.9.1`（见 `upstream` 分支） |

> **注意**：`v2.0.0` 一键包内含的 `qca_cld3_peach_v2-awdl.ko` 严格匹配 `haotian` + `OS4.0.100.1.XEQCNXM` + `6.6.118` 原版驱动 SHA-256（`c7eecbb8518bd7e95173ff5b7f9838fe9c732dc3f294d6fa9cd327ea7b309f4d`）。安装脚本与 `airdropctl preflight` 会强制校验，ROM 不一致会自动拒绝加载。

---

## 一键安装（SukiSU / KernelSU / Magisk）

1. 前往 [Releases](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop/releases/tag/v2.0.0) 下载：
   - `xiaomi15pro-haotian-airdrop-v2.0.0-OS4.0.100.1-k6.6.118.zip`
   - `xiaomi15pro-haotian-airdrop-v2.0.0-OS4.0.100.1-k6.6.118.zip.sha256`
2. 在 **SukiSU Ultra / KernelSU / Magisk** 中直接刷入 `.zip` 并重启。
   - 模块会自动校验包内文件 `SHA256SUMS.txt`、自动安装配套 App（`xiaomi15-airdrop.apk`）；若存在 `zygisk_vector` CLI，开机还会自动启用超级岛作用域 `com.android.systemui/0`。
3. 打开「**隔空投送**」App，授予 **Root**、**通知**、**附近设备（含蓝牙广播）** 权限即可使用。
4. iPhone 端保持亮屏并设为「**隔空投送 → 所有人（10 分钟）**」。

---

## 实际速度说明（诚实边界）

受限于高通 FastConnect 7900（`peach_v2`）闭源 Wi-Fi 固件硬件签名校验（未开放原生 AWDL 固件支持，无 NAN NDP 会话时不放行硬件 64 帧 Block-Ack / TQM 突发）：
- **默认 5 GHz Ch 149 / 80 MHz**：实测约 `0.8 ~ 3.6 MB/s`（峰值 `6.8 MB/s`），与开源社区 `owly` / `omdrop` 在 Linux 网卡上的实测水平一致，适合照片、实况图与中小视频。
- **大视频（数百 MB / GB 级）极速传输**：建议使用走标准 Wi-Fi 硬件 Block-Ack 的工具（如 LocalSend，可跑满 60–90 MB/s）。

> 内核 v8 实验性开关（`awdl_ndi_raw_rx` / `awdl_ndi_rx_bridge` / `awdl_auto_peer` / `awdl_peer_assoc`）均已内置且在生产模式下默认强制归零（`0`），仅作研究参考。

---

## 常用 Root CLI

```sh
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl preflight"
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl status"
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl start auto"
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl stop"          # 自动恢复 wlan0
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl restore-stock" # 一键还原官方原版驱动
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl browse 5"
su -c "/data/adb/modules/xiaomi15-airdrop/bin/airdropctl send --mac AA:BB:CC:DD:EE:FF -- /sdcard/Download/photo.jpg"
```

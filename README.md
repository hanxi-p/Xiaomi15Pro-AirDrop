# 小米 15 Pro 原生隔空投送 (AirDrop)

面向 **小米 15 Pro (`haotian`)** · **HyperOS 4 (`OS4.0.100.1.XEQCNXM`)** · **内核 `6.6.118`** 的原生 Apple AirDrop（AWDL）KernelSU / SukiSU Ultra / Magisk 一键刷入模块。

- **纯内存热加载**：不修改 `/vendor`、`/vendor_dlkm` 或 `/boot`，开机默认走小米原版 Wi-Fi 驱动，支持一键还原。
- **单 APK 融合**：配套伴侣 App 与 HyperOS 超级岛 Hook 模块合并为同一个 APK，无需额外安装第二个模块。
- **默认 5 GHz Ch 149 / 80 MHz**：关闭隔空投送或遇到异常时自动恢复并重连 `wlan0`。
- **后台保活与超级岛**：`AirDropWakeService` 前台保活 BLE-5 唤醒广播（`TX_POWER_HIGH` / 8 秒轮换），后台与连续传输均可稳定弹出超级岛。

> **配套内核驱动 CI 仓库**：[`hanxi-p/Xiaomi15Pro-AirDrop-Kernel`](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop-Kernel)（标签 `v8-ndi-rx-bridge`，13/13 ABI 校验通过）

---

## 一、适用环境与安全校验

| 项目 | 要求 |
| :--- | :--- |
| **机型代号** | `haotian`（Xiaomi 15 Pro） |
| **系统版本** | HyperOS 4 (`OS4.0.100.1.XEQCNXM`) |
| **内核版本** | GKI `6.6.118` |
| **原版驱动 SHA-256** | `c7eecbb8518bd7e95173ff5b7f9838fe9c732dc3f294d6fa9cd327ea7b309f4d` |
| **Root 管理器** | SukiSU Ultra / KernelSU / Magisk |
| **超级岛 Hook 环境** | Vector（推荐，自动配置作用域）或其他 LSPosed 分支 |

> **安全提示**：安装脚本会强制核对 `ro.product.device == haotian`、系统原版 `qca_cld3_peach_v2.ko` 的 SHA-256 以及包内 `SHA256SUMS.txt`，任一项不匹配会自动中止刷入，避免 ABI 不一致导致死机或无限重启。

---

## 二、一键安装步骤

1. 前往 [Releases](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop/releases/latest) 下载 **`v2.1.0.zip`**（可选同时下载 `v2.1.0.zip.sha256` 校验完整性）。
2. 打开 **KernelSU / SukiSU Ultra / Magisk → 模块 → 从本地安装**，选择 `v2.1.0.zip` 直接刷入。
3. 刷入完成后**重启手机**。
   - 安装过程会自动安装内置的 `xiaomi15-airdrop.apk`；
   - 若设备已安装 `zygisk_vector` CLI，开机 `service.sh` 会自动启用本模块对 `系统界面 (com.android.systemui)` 的作用域。

---

## 三、首次配置清单

重启后按顺序完成以下配置，只需做一次：

1. **打开「隔空投送」App 并授予权限**
   - **Root 权限**：在 SukiSU Ultra / KernelSU / Magisk 弹窗中允许「隔空投送」（`com.th0rgal.razrairdrop`）。
   - **通知权限**：允许通知，用于显示常驻就绪胶囊、接收请求与传输进度。
   - **附近设备 / 蓝牙权限**：允许 `BLUETOOTH_ADVERTISE` / `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT`（关键！用于发送 Apple Continuity `0x05` 蓝牙唤醒包，苹果才能搜到小米）。
2. **确认超级岛 Hook 作用域（LSPosed / Vector）**
   - 如果使用的是 `zygisk_vector`，开机已自动勾选。
   - 如果使用的是其他 LSPosed 分支，请打开管理器 → **模块 → 隔空投送 → 勾选「系统界面 (`com.android.systemui`)」**，然后重启系统界面或重启手机。
3. **App 内偏好配置**
   - **接收模式**：可选择「询问接收（Ask）」或「自动接收（Auto）」。
   - **超级岛外观**：默认「深色（纯 OLED 黑）」，也可切换为「浅色」高对比度样式；支持在 App 内开关超级岛。
   - **后台策略**：首次开启时模块脚本会自动将 App 加入 `deviceidle whitelist` 以及 `RUN_ANY_IN_BACKGROUND` / `START_FOREGROUND` 白名单。如仍被手机管家限制，可在「应用信息 → 省电策略」中改为**无限制**并打开**自启动**。
4. **控制中心快捷磁贴**
   - 下拉控制中心 → 编辑磁贴 → 把 **「隔空投送」** 拖出来，日后点一下即可开启/关闭。
5. **iPhone / iPad / Mac 端设置**
   - 保持设备**亮屏解锁**。
   - 打开 **设置 → 通用 → 隔空投送**（或控制中心长按网络面板）→ 选择 **「所有人（10 分钟）」**。
   - 确保 iPhone 蓝牙与 Wi-Fi 均处于开启状态。

---

## 四、日常使用教程

### 1. 苹果 → 小米 15 Pro（接收）
1. 在小米控制中心点击 **「隔空投送」磁贴**（或在 App 内打开开关）。
   - 开启后状态栏/超级岛会出现静默的 **「隔空投送已就绪」**（`id=8774`）；
   - 同时 `AirDropWakeService` 在后台持续发送 BLE-5 唤醒广播，**无需一直停留在 App 界面**。
2. 在 iPhone 上选中照片、视频或文件 → 分享 → 隔空投送 → 选择 **Xiaomi 15 Pro**。
3. **询问模式**：小米后台自动弹出超级岛询问卡片（`id=8771`），点击圆形 **✓** 接受或 **×** 拒绝。
   **自动模式**：直接弹出接收进度超级岛，完成后显示保存结果。
4. **文件保存位置**：
   - 照片 / 视频 → **相册 · `AirDrop` 相册**（自动调用 MediaScanner 刷新）；
   - 其他文件 → **`/sdcard/Download/AirDrop/`**；
   - **Live Photo (`.pvt`)**：自动转换为小米相册原生支持的动态照片（`MVIMG_*.jpg`）。

### 2. 小米 15 Pro → 苹果（发送）
1. 在相册、文件管理器等任意应用中选中文件 → 点击 **「分享」** → 选择 **「隔空投送」**。
2. 保持附近的 iPhone 亮屏且设为「所有人（10 分钟）」。
3. 列表中出现目标 Apple 设备后点击发送；发送过程中 `AirDropTransferService` 全程保活 BLE-5 唤醒并预写目标 EUI-64 IPv6 邻居缓存，iPhone 端通常 **1 秒内**弹出接收确认框。
4. 点击 iPhone「接受」后即可看到实时进度与完成状态。

### 3. 关闭与一键还原小米原版驱动
- **日常关闭**：点击控制中心 **「隔空投送」磁贴** 或 App 内关闭开关 → 自动停止 `owly` / `AirDropWakeService`、清除常驻胶囊，并**自动恢复重连 `wlan0` Wi-Fi**。
- **彻底还原原版 Wi-Fi 驱动**：在 App 内点击还原驱动，或直接**重启手机**（默认开机不替换驱动）。
- **卸载**：在 KernelSU / SukiSU Ultra / Magisk 中卸载模块并重启即可完全移除。

---

## 五、我们做了什么

1. **完整移植至小米 15 Pro (`haotian`) + HyperOS 4 + `6.6.118`**
   - 搭建云端 CI 自动编译 `qca_cld3_peach_v2-awdl.ko`（v1 → v8），通过 **13/13 ABI 校验**。
2. **默认 5 GHz Ch 149 / 80 MHz 稳定策略 + Wi-Fi 自动恢复**
   - 去掉 2.4 GHz 默认退回与每 10 秒 2.5 秒跳频黑洞；
   - 锁定高稳定性参数 **`VHT MCS 7 2SS`、`awdl_attempts=4`**（修复 `MCS 9` 引发的 `tx_st=3` TLS 握手重传问题）；
   - 开启时独占 5 GHz，关闭或任何失败路径均自动恢复并重连 `wlan0`。
3. **修复安卓 → iPhone 发送 30 秒超时**
   - `AirDropTransferService` 全程保活 BLE-5 唤醒脉冲；
   - `airdropctl send` 预写目标 EUI-64 IPv6 邻居缓存（`seed_awdl_neigh`），显著缩短苹果弹窗等待时间。
4. **后台发现与唤醒保活加固 (`v2.1.0`)**
   - 修复 `AirDropWakeService`（`connectedDevice` 前台服务）此前从未被调用且通道被删除的问题，统一接入接收器 / 磁贴 / 主界面 / 分享页并复用静默通道 `airdrop_bg_min`；
   - `AirDropBleWake` 升级为 `ADVERTISE_TX_POWER_HIGH`、8 秒 BLE-5 tag 轮换，并在 `onStartFailure` 后 2 秒自动重试；
   - `airdropctl start` 首次启动自动配置 HyperOS `deviceidle` 与 `appops` 后台白名单；
   - `airdropd` 新增 `check_owly_watchdog()`，`owly` 异常退出时自动重启。
5. **后台超级岛弹窗加固 + 单 APK 融合 (`v2.1.0`)**
   - 合并独立 LSPosed 模块到单一 APK，重构深色纯黑 / 浅色高对比度超级岛、居中圆点图标、圆形 `×` 取消键与常驻就绪胶囊（`id=8774`）；
   - 优化 `showAsk` / `showReceiving` / `showReceived` 在冷启动、连续传输及极速完成时的 `enableFloat` / `islandFirstFloat` / `setOnlyAlertOnce` 逻辑，保证后台稳定弹出且进度更新不抖动。
6. **内核 v1 → v8 实测与生产边界保护**
   - 完成双 LMAC、`RXDMA_BUF` 过滤器保留、5 GHz 80 MHz VHT 2SS、多包 A-MSDU、NDI Peer / `peer_assoc` / REO ADDBA / NDI RX 桥接实机验证；
   - 移除会触发固件 TQM SSR 的危险 `to_fw=0` 模式，并在生产模式中强制归零实验性 v8 NDI 开关。

---

## 六、目前不能做什么 & 为什么没做

| 限制项 | 为什么没做 / 底层技术原因 |
| :--- | :--- |
| **速度无法达到 60–90 MB/s**（实测默认 5 GHz Ch 149 / 80 MHz 约 `0.8 ~ 3.6 MB/s`，峰值 `6.8 MB/s`） | 小米 15 Pro 搭载的高通 **FastConnect 7900 (`peach_v2`)** Wi-Fi 固件采用硬件熔丝（efuse）+ TrustZone RSA 签名校验，**无法自制或修改开源固件**。我们在 **v8 内核实测**中验证：即使强制注册 NDI Peer、`peer_assoc`、`REO ADDBA win=64`（固件均返回 `status=0`），**在没有真实 NAN NDP 会话调度的情况下，闭源固件不会向 NDI REO 交付任何帧（`ndi_rx=0/0`）并会吞掉 `awdl_dp_tx=1` 单播帧**。`0.8 ~ 3.6 MB/s` 已是监听+注入路径下与社区 `owly`/`omdrop` 一致的稳定水平。百 MB / GB 级大视频建议使用基于标准 Wi-Fi 的 **LocalSend**。 |
| **开启隔空投送期间无法同时保持 5 GHz `wlan0` 上网** | 在缺乏原生 AWDL 固件时隙调度的情况下，5 GHz `wlan0` 与 `awdlmon0` 并发会产生严重信道争抢与丢包，既拖慢速度又导致 Wi-Fi 断流。因此主动选择独占 5 GHz + 关闭/失败自动重连 `wlan0` 以优先保障稳定性。 |
| **不支持苹果「仅限联系人」模式** | 该模式依赖苹果私有 iCloud 密文联系人哈希鉴权，目前无法在非苹果设备上离线校验，因此需要 iPhone 端设为「所有人（10 分钟）」。 |
| **不支持其他机型或其他系统/内核混刷** | GKI / `qcacld-3.0` 内核模块与厂商驱动强耦合，ABI 偏移不一致会直接引发内核崩溃。因此安装脚本强制校验 `haotian` 与原版 `.ko` SHA-256。 |
| **不直接修改 `/vendor` 或 `/vendor_dlkm` 分区** | 直接改分区会影响 OTA 并存在无法开机风险。坚持纯内存热加载 + 开机默认原版驱动，实现零分区改动、零变砖风险。 |

---

## 七、常见问题排查（FAQ）

- **iPhone 搜不到小米 15 Pro？**
  1. 确认 iPhone 已亮屏解锁、Wi-Fi 和蓝牙已开启、隔空投送设为「所有人（10 分钟）」；
  2. 确认小米端「隔空投送」已开启且状态栏/超级岛有 **「隔空投送已就绪」**；
  3. 检查 App 的 **附近设备（蓝牙广播）** 权限是否已授予；
  4. 可在小米控制中心关闭再打开一次「隔空投送」重新触发 BLE-5 唤醒广播。
- **没有显示超级岛，只显示普通通知？**
  1. 打开 Vector / LSPosed 管理器，确认「隔空投送」模块已启用并勾选 **「系统界面 (`com.android.systemui`)」**；
  2. 检查 App 内是否关闭了「超级岛」开关；
  3. 勾选作用域后重启一次系统界面或重启手机。
- **关闭隔空投送后 Wi-Fi 没立刻连上？**
  - 一般 2–5 秒内会自动重连；如长时间未连，在控制中心重新点亮一次 Wi-Fi 即可。
- **刷入时提示机型或 SHA-256 不匹配？**
  - 说明当前系统版本或内核与 `OS4.0.100.1.XEQCNXM / k6.6.118` 不一致，**请勿强行跳过校验刷入**，以免导致无法加载驱动或内核崩溃。

---

## 八、上游开源组件与致谢

本项目基于以下优秀开源工作进行适配与开发，在此致谢：

- **[CodeLinaro / Qualcomm](https://git.codelinaro.org/clo/la/platform/vendor/qcom-opensource/wlan/qcacld-3.0)**（`qcacld-3.0`、`qca-wifi-host-cmn`、`fw-api` @ `WLAN.LA.1.0.r1-07500/07800-pakala.0`）— SM8750 / FastConnect 7900 (`peach_v2`) 开源 Wi-Fi 内核驱动基底。
- **[SEEMOO Lab](https://github.com/seemoo-lab/opendrop)**（`opendrop` & `owl`）— Apple AWDL / AirDrop 协议逆向研究成果与开源奠基。
- **`omdrop` / `owly`** — Rust 实现的用户态 AWDL 协议栈（`awdl0` TAP、mDNS、HTTPS/TLS `8771/8770`）。
- **[`Th0rgal/qualcomm-airdrop`](https://github.com/Th0rgal/qualcomm-airdrop)** — 高通 `qcacld-3.0` 并发 NDI + Monitor AWDL 补丁架构、Android 伴侣 App（UI / Share Sheet / QS Tile / BLE `0x05` 唤醒）与模块框架。
- **[`DarkXonline/qualcomm-airdrop`](https://github.com/DarkXonline/qualcomm-airdrop)**（`dada` `v1.1.0`–`v1.9.1`）— SM8750 `peach_v2` 纯内存热加载与防无限重启守卫、HyperOS 超级岛基础适配、Live Photo (`.pvt`) ↔ 动态照片 (`MVIMG_*.jpg`) 双向互转、传输历史/取消与按需守护进程 `airdropd`。
- **LSPosed / Xposed API** — HyperOS SystemUI 超级岛原生外观 Hook 接口。

---

## 九、当前版本校验（`v2.1.0`）

- 安装包：**`v2.1.0.zip`**（`20,421,203 bytes`）
- `v2.1.0.zip` SHA-256：`de60e7d17707d032f7c1247a74b4620d5f4872687092e318f98437b5998e66d7`
- 内置 `qca_cld3_peach_v2-awdl.ko` SHA-256：`ebe636a354855ac63ec2e671fcf62e4459e1cef5e90c774553c1e7445d32e5ac`（13/13 ABI PASS）

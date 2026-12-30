# 小米 15 Pro 原生隔空投送 (AirDrop)

面向 **小米 15 Pro (`haotian`)** · **HyperOS 4 (`OS4.0.100.1.XEQCNXM`)** · **内核 `6.6.118`** · **SukiSU Ultra / KernelSU** 的原生 Apple AirDrop（Wonder + PASSTHRU）一键刷入模块。

> **当前主力版本：`v3.1.0`（Wonder 极速原厂互传版 + WebUI 永久所有人开关）**  
> 直接接入小米原厂 **「小米互传 → 与 Apple 设备互传」**，启用硬件 **TX A-MPDU + 4K RX 缓冲 + 硬件 Block-Ack + 5 GHz Wi-Fi 并发不断网**，新增 **模块 WebUI「关闭 10 分钟自动关闭」开关** 与 **自动启用/勾选 Vector 作用域**。

---

## 特别致谢（开源与社区）

本项目能走通极速原生路线，离不开以下开源作者与社区研究者的工作：

- **特别致谢 酷安 `@小白 RIDER`** — 提供 `Aurora AirDrop` 实机研究样本（三星同芯片 `PASSTHRU / EZIF` 固件热加载 + `wonder.ko` + `A-MPDU` + `TX A-MSDU` + 5 GHz 并发思路），直接帮我们打破了旧 Monitor 路线的速度瓶颈。
- **[`wxxsfxyzm/MiAirDrop`](https://github.com/wxxsfxyzm/MiAirDrop)** — 提供完整的 `peach_v2` Wonder PASSTHRU 开源架构、`xos_bridge`、S26 Ultra `amss20.bin` 固件路线及 `MiAirDrop 5GHz` LSPosed 插件。
- **[`ColdLemonTea/MiAirDrop-6.6`](https://github.com/ColdLemonTea/MiAirDrop-6.6)** — 完成 Qualcomm `6.6.118` 内核端口适配（`qca_cld3_peach_v2.ko`、`wonder.ko`、`xos_bridge`，在同平台 `dada` 实测 **46.41 MB/s 发 / 36.83 MB/s 收**）。
- **[`Wilsonclick/MiAirDrop-dada`](https://github.com/Wilsonclick/MiAirDrop-dada)** — 提供 `6.6.118` `BTF_MODULES` ABI 对齐、`miairdrop15-wonder-provider` 与 HyperOS 4 适配经验。
- **[SEEMOO Lab](https://github.com/seemoo-lab/opendrop)** (`opendrop` & `owl`) — Apple AWDL / AirDrop 协议逆向奠基。
- **AOSP [`wonder`](https://android.googlesource.com/kernel/common/+/refs/heads/android-mainline/drivers/android/wonder/) 驱动**、`radiotap-library`、`libev`、`DexKit`、`libxposed`。
- **早期 `v2.1.0` 归档分支**：[`Th0rgal/qualcomm-airdrop`](https://github.com/Th0rgal/qualcomm-airdrop)、[`DarkXonline/qualcomm-airdrop`](https://github.com/DarkXonline/qualcomm-airdrop)、CodeLinaro `qcacld-3.0`。

---

## 一、我们做了什么（`v3.0.0` `haotian` 适配）

1. **完整离线 ABI & 符号 CRC 校验（`haotian` vs `MiAirDrop-6.6`）**
   - 核验 `qca_cld3_peach_v2.ko`：`this_module` 大小 `0x600`、`init/exit` 偏移 `0x188/0x5b8` 完全一致，**`579 / 579` 公共符号 CRC 零冲突**；
   - 核验 `wonder.ko`：与 `haotian` 原厂 `mac80211`/`cfg80211`/`cnss2` **`84 / 84` 符号 CRC 零冲突**。
2. **定位并解决 `mhi_fw_load_handler` 热切硬重启根因**
   - 通过 `temp/last_kmsg` 精确抓到崩溃栈：`pc: __memcpy+0xa8/0x250 ← lr: mhi_fw_load_handler+0x6b8/0x9dc`；
   - 根因：开机后原厂 `amss20.bin`（`6.93 MB`）已缓存 DMA 向量表，热替换成更大的 S26 Ultra `amss20.bin`（`7.36 MB`）必然越界写穿内核内存；
   - 方案：利用 `haotian` `mhi` 首次读固件晚于 `post-fs-data.sh` 的窗口，在开机早期冷启动切换路径，一次按 `7.36 MB` 分配成功，**零崩溃、零硬重启**。
3. **免 KSU `preinit` 适配 SukiSU Ultra + 单次防无限重启守卫**
   - 用带 `pending → skipped` 标记的 `post-fs-data.sh` 替代官方 KernelSU `preinit`，兼容当前 **SukiSU Ultra (`ksud 4.1.2`)**；
   - 启动前自动修复 SELinux 标签（模块目录 `adb_data_file`、固件目录 `firmware_file`），彻底消除 `error -13`；
   - `boot-completed.sh` 自动校验 `Firmware build version : 200c002e`（支持 `dumpsys wifi` 回退避免 `dmesg` 滚屏误判），确认后提交 `committed`。
4. **实机验证全部点亮（`dfc063ef`，`OS4.0.100.1.XEQCNXM` / `6.6.118`）**
   - `Firmware build version : 200c002e`
   - `WLAN INI: dp_rx_buffer_size=4096`
   - `miairdrop15-wonder bound miairdrop15-wonder-provider`
   - `wonder_enable = 1`、`wonder_ready: true`、`provider_query_errno: 0`
   - `Service com.domestic.xoscomm.IDomesticXOsComm/default: found`
   - `phase=READY`，`wlan0` 正常上网 0% 丢包。
5. **单包合一与 `SHA256SUMS.txt` 全量校验**
   - 源码目录 [`miairdrop-haotian/`](miairdrop-haotian/) 仅保留纯文本脚本与 WebUI（不向 Git 提交闭源二进制固件）；[`lsposed/`](lsposed/) 为增强版 `MiAirDrop 5GHz v1.2.0` 源码。`MiAirDrop.5GHz_1.2.0.apk` 已直接内置到 `v3.1.0.zip` 并在刷入时自动安装与配置作用域（见 [Releases](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop/releases/tag/v3.1.0)）。
6. **`v3.1.0` 新增：WebUI「关闭 10 分钟自动关闭」与自动启用作用域**
   - 新增 **SukiSU Ultra / KernelSU 模块 WebUI**（[`miairdrop-haotian/webroot/index.html`](miairdrop-haotian/webroot/index.html)），支持 OLED 纯黑深色与高对比浅色主题，提供 **「关闭 10 分钟自动关闭」** 开关、状态检查与一键修复重启小米互传；
   - 增强版 **`MiAirDrop 5GHz v1.2.0`**：通过 DexKit 动态定位小米互传 `AutoClose` 类（`stopAdvertAllDelay` / `stopAdvertAll`），当开关开启时仅拦截 10 分钟自动退回，**手动关闭依然生效**；
   - 模块刷入 (`customize.sh`) 与启动就绪 (`controller.sh`) 时若检测到 `/data/adb/lspd/cli`，自动启用 `io.github.wxxsfxyzm.miairdrop.coex` 并设置作用域 `com.miui.mishare.connectivity/0`。

---

## 二、一键安装与配置教程

### 适用环境
- **机型**：Xiaomi 15 Pro (`haotian`)
- **系统 / 内核**：HyperOS 4 (`OS4.0.100.1.XEQCNXM`) / GKI `6.6.118`（高通 `6.6.x`）
- **小米互传**：`versionCode >= 50404`（如 `5.5.1` / `5.5.2`）
- **Root 管理器**：SukiSU Ultra / KernelSU（**无需 `preinit`**）

### 安装步骤
1. 前往 [Release `v3.1.0`](https://github.com/hanxi-p/Xiaomi15Pro-AirDrop/releases/tag/v3.1.0) 下载 **`v3.1.0.zip`**（`9.7 MB`，已内置 `MiAirDrop.5GHz_1.2.0.apk` 与模块 WebUI）。
2. 打开 **SukiSU Ultra / KernelSU → 模块 → 从本地安装**，刷入 `v3.1.0.zip`。
   - 脚本会自动校验 `SHA256SUMS.txt`、设置 SELinux 标签、授予小米互传 `NETWORK_FACTORY` 权限、**自动安装内置的 `MiAirDrop 5GHz v1.2.0` 插件**（若旧版签名不同会自动替换）、自动通过 Vector CLI 启用并勾选小米互传作用域，并自动停用旧版 `xiaomi15-airdrop` 模块。
3. **重启手机**，等待开机后约 20–30 秒完成自动初始化。
4. （可选）在 **SukiSU Ultra / KernelSU → 模块 → 小米 15 Pro 原生隔空投送 → 打开（WebUI）**，即可随时切换 **「关闭 10 分钟自动关闭」** 或查看状态、一键修复。

---

## 三、日常使用方式

- **未安装 LSPosed 插件时**：
  - 打开 **设置 → 更多连接 → 小米互传 → 与 Apple 设备互传**，保持在接收页面即可被 iPhone / iPad / Mac 发现并互传。
- **已安装并启用 `MiAirDrop 5GHz` 插件时（推荐）**：
  - 下拉控制中心打开 **「小米互传」**（设为所有人可见 10 分钟），**后台也能稳定被苹果发现**，且传输期间 **5 GHz Wi-Fi 不断网**。
- **发送文件**：在相册、文件管理器等任意应用中点击「分享」→ 小米互传 → 选择 Apple 设备。
- **测速小贴士**：从/向 Mac 传大文件时，请先关闭 Mac「系统设置 → Wi-Fi」页面（打开时会每 ~16 秒切离信道扫描，影响速度）。
- **关闭 / 卸载**：在 SukiSU Ultra / KernelSU 中停用或卸载 `miairdrop` 模块并重启，即完全恢复原厂驱动与固件（**不修改 `/vendor` 或 `/boot`**）。

---

## 四、已知限制说明
- 仅支持高通 `6.6.x` 且与小米 15 Pro (`haotian`) ABI 匹配的内核，请勿在其他代际芯片/内核上强刷。
- 暂不支持 Apple 私有 iCloud「仅限联系人」模式，iPhone / Mac 端需保持亮屏并设为 **「所有人（10 分钟）」**。
- 早期基于 Monitor 注入的自研 UI 版本（`v2.1.0`）已作为历史版本保留在 Releases 与仓库历史提交中。

---

## 五、文件校验（`v3.1.0`）
- `v3.1.0.zip`：`10,158,630 bytes`（已内置 `apk/MiAirDrop.5GHz_1.2.0.apk` 与 `webroot/index.html`）
  - SHA-256：`0f3acf3d421653f2f64f148ff7fe1470e1571a6e76456906e3e012be615a5c6f`
- 内置组件 SHA-256：
  - `apk/MiAirDrop.5GHz_1.2.0.apk`：`f5ab4b9448dbd2253a408f2b25bdc34231f72fdb6eb36ac43c0ba1794bb1c3a4`
  - `firmware/71fc5c2eb2df048b/peach/amss20.bin`：`71fc5c2eb2df048b6c4b494564cfbef730db879a3d8b4426c31ad23b5d448860`
  - `kmod/qca_cld3_peach_v2.ko`：`a578b6f1484f1cb9cc819eda27aec9fb1222d40d5e2548aa52121a919c14af7e`
  - `kmod/wonder.ko`：`7b153bfec18f27ae180f9bd9d912d7ac4db06061755cedb287f688eec91d0b71`

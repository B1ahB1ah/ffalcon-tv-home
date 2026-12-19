# 雷鸟电视免 Root 极简桌面 & 小米全屋智能：从零实战指南

> **开源仓库**：[B1ahB1ah/ffalcon-tv-home](https://github.com/B1ahB1ah/ffalcon-tv-home)（完全脱敏、MIT 开源）

> **适用对象**：想去掉国产 Android 电视（以雷鸟/TCL `tcl_m7642` / Android 9 为例）的广告桌面、接管 Home 键，并在电视大屏上控制小米全屋智能设备（灯光、温湿度、空调、风扇、电压力锅）的玩家与开发者。  
> **设计原则**：免 Root、不卸载原厂桌面、不破坏原有电视功能（如投屏/HDMI 采集），所有组件解耦、可单独停用和回滚。

---

## 0. 先看懂整体架构（4 个核心模块）

不要把所有东西都塞进电视 APK 里。整套系统拆成 **4 个职责清晰的小模块**：

| 模块 | 跑在哪里 | 作用 | 如果你家没有 R2S 怎么替代 |
| :--- | :--- | :--- | :--- |
| **1. 电视端桌面 App** | 电视（Android 9+） | 极简桌面 UI、本地 SVG 户型图、4K 壁纸直连轮换、无障碍监听 Home 键 | 通用，所有 Android 电视均可参考 |
| **2. 小米设备接入层** | 局域网常开主机 | 对接米家 OAuth / MIoT 协议，读取和批量控制全屋设备 | **内存 ≥ 2GB 推荐 Home Assistant + 官方 `ha_xiaomi_home`**；小内存软路由用轻量 `xiaomi-cloud-bridge` v2 |
| **3. 安全网关 BFF** | 局域网常开主机 | 只对电视 IP 开放 HTTPS + Token 接口，做白名单校验、情景编排与「还原上次」快照 | 可和接入层放同一台机器，绝不直接把云桥暴露给局域网 |
| **4. Home 秒切加速（可选）** | 局域网常开主机 | 通过 ADB shell 破除 Android 9 的 5 秒 `stopAppSwitches()` 限制，让 Home 键 `~0.35s` 秒切 | 没有常开主机也能用，只是按 Home 键会多等约 5 秒 |

```mermaid
flowchart LR
    subgraph EXT["外部公开接口"]
        WH["Wallhaven 公开 API\n(4K 16:9 壁纸)"]
        MI["小米云端 MIoT API\n(OAuth / 设备状态 / 写控制)"]
    end

    subgraph HOST["局域网常开主机 (如 NanoPi R2S / 树莓派 / NAS)"]
        ADAPT["小米设备接入层\n路线 A: Home Assistant + ha_xiaomi_home\n路线 B: xiaomi-cloud-bridge v2 (127.0.0.1:8788)"]
        BFF["tv-home-bff 安全网关\nLAN_IP:8790 (HTTPS + Bearer Token)"]
        ASS["tv-home-assist 秒切加速 (可选)\nADB 订阅事件快速拉起桌面"]
        BFF <-->|"本机回环调用"| ADAPT
    end

    subgraph TV["雷鸟 Android 9 电视"]
        SHELL["原生壳 (无 category.HOME)\n无障碍 HomeService + 原生 HTTPS + 壁纸缓存"]
        UI["本地 WebView 66 (离线 HTML/CSS/JS/SVG)\n主桌面 + ha-hauspanel 面板"]
        SHELL <--> UI
    end

    ADAPT <--> MI
    SHELL <-->|"HTTPS + Token"| BFF
    ASS -->|"~0.35s 拉起"| SHELL
    SHELL <-->|"直连 4K 缓存 (60MB 上限)"| WH
```

---

## 1. 前期准备：电视体检与「保护清单」怎么来的？

在改任何东西前，**必须先做一次只读体检**，避免误伤电视原有功能（尤其是如果你之前装过投屏、抓屏、HDMI 采集或灯光同步工具）。

### 1.1 开启电视 ADB 调试并连接
1. 雷鸟电视进入：`设置 → 通用/系统 → 本机信息`，按遥控器方向键 **`上 下 左 右`** 打开隐藏的 **ADB 调试**。
2. 在同一局域网电脑上连接：
   ```bash
   adb connect <TV_IP>:5555
   adb devices
   ```

### 1.2 收集关键平台基线
```bash
# 1. 系统版本、架构、分辨率
adb shell getprop ro.build.version.release
adb shell getprop ro.product.cpu.abilist
adb shell wm size

# 2. 内置 WebView 内核版本（非常重要！老电视往往只有 Chrome 66，决定前端能不能用新 CSS）
adb shell dumpsys webviewupdate | head -n 15

# 3. 当前默认 HOME 桌面和系统设置入口（很多国产电视没有 com.android.settings！）
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
adb shell cmd package resolve-activity --brief -a android.settings.SETTINGS
```
在本次雷鸟 `tcl_m7642` 上的实测结果：
- **Android 9 / API 28**，UI 逻辑画布 **`1920×1080`**，WebView 仅 **`66.0.3359.158`**（不支持 `backdrop-filter` 毛玻璃）；
- 唯一默认 HOME 是 **`com.tcl.cyberui/.MainActivity`**；
- **没有标准 `com.android.settings`**，系统设置实际是 **`com.tcl.settings/.ui.MainActivity`**；
- 切换 HDMI 1（如 PS5）没有标准 passthrough URI，通过显式调用 **`com.tcl.tv/.TVActivity`** 并传整型 extra **`targetSourceId=8`** 实现（具体枚举值需根据自己电视型号核对）。

### 1.3 怎么排查电视里不能动的「画面采集 / 系统核心组件」？
很多人家里电视曾装过屏幕抓取、PS5 HDMI 采集推流（如本文环境里的 `<your.capture.app>` / `CaptureService`）、投屏、蓝牙遥控或语音助手。**动手前务必跑一遍只读筛查，生成 `protected_packages.txt`：**

```bash
# 1. 导出全部已安装包（含路径、UID，特别留意共享 UID 1000 的系统包）
adb shell pm list packages -f -U --user 0

# 2. 查找当前运行中的录屏/音视频/厂商采集相关进程与 HAL 服务
adb shell ps -A | grep -iE "screen|record|capture|media|audio|surface|tv"
adb shell lshal 2>/dev/null | grep -iE "screen|record|audio"
adb shell dumpsys media_projection

# 3. 备份当前已启用的无障碍服务（后面接管 Home 键时绝对不能覆盖清空！）
adb shell settings --user 0 get secure enabled_accessibility_services
```
**判断原则**：
- 凡是**自研/第三方采集 App**、**厂商录屏 HAL**（如 `vendor.mediatek.tv.screenrecord`）、**原厂桌面**、**系统设置/信源/输入法/蓝牙配对/WebView/更新器**，以及**所有共享 UID `1000` 的系统包**，全部写入 `protected_packages.txt`，全程严禁禁用、强杀或卸载。
- 顺便提醒：如果你以后想验证新桌面会不会干扰 HDMI 采集，要在**有真实采集流**时切回新桌面再切回 HDMI，确认音画是否中断。

### 1.4 能不能直接 Root？
只读检查一下即可，**不要盲目刷机**：
```bash
adb shell getprop ro.build.type ro.debuggable ro.secure ro.boot.verifiedbootstate
adb shell getenforce
adb shell which su || echo "no su"
```
在本次雷鸟 `tcl_m7642` 上，虽然 `ro.boot.verifiedbootstate=orange`，但属于 `user / dev-keys`、`debuggable=0`、`SELinux=Enforcing`，且**没有可靠的官方救砖固件**。因此社区（恩山、酷安、GitHub `aerial-tv`）一致采用**免 Root 方案**。

---

## 2. 电视端核心难题：怎么绕过「禁止安装第三方桌面」和「5 秒延迟」？

### 2.1 绕过安装拦截与签名锁
雷鸟固件有两个拦截：
1. **常规 `adb install` 拦截**：若遇到 `persist.tcl.debug.installapk` 拦住命令行安装，改用 Android `PackageInstaller` 会话 + `pm install-commit` 安装。
2. **第三方 `HOME` 签名锁**：只要 APK Manifest 声明了 `android.intent.category.HOME`，安装阶段直接报：
   ```text
   Failure [INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES: disable install launcher app not signature by tcl]
   ```

**免 Root 标准解法**（和开源项目 `aerial-tv` 思路一致）：
1. APK **完全不声明 `category.HOME`**，只声明 `android.intent.category.LEANBACK_LAUNCHER`，就能合法安装；
2. 注册一个轻量的 **`AccessibilityService`（`HomeService`）**，仅监听 `com.tcl.cyberui` 的 `TYPE_WINDOW_STATE_CHANGED` 事件；
3. 当检测到用户进入 `com.tcl.cyberui/.MainActivity` 且不在「临时放行 30 秒」冷却期内，立即用 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_SINGLE_TOP` 拉起我们自己的桌面；
4. 界面上保留「**临时回原厂桌面（30 秒不拦截）**」按钮，防止误锁死。

> [!WARNING]
> 启用无障碍服务时，**必须把你的服务名用冒号 `:` 追加到原有 `enabled_accessibility_services` 末尾**，绝不能直接覆盖，否则会弄丢电视原有的语音/系统无障碍服务！

### 2.2 破除 Android 9 的 5 秒 `stopAppSwitches()` 延迟
只靠电视自己的无障碍服务时，实测 `HomeService` 在 **5~6 ms** 内就发出了启动请求，但实际画面要等 **`~4.97 秒`** 才切过来——这是 Android 9 `PhoneWindowManager.stopAppSwitches()` 防劫持保护窗造成的。

**提速解法（可选，部署 `tv-home-assist` 到常开主机）**：
- ADB shell 启动 Activity 不受 5 秒保护窗限制。
- 在常开主机（如 R2S）上跑一个极轻量的 Python 常驻脚本（约 `9.9 MiB` RSS），通过已授权的 ADB 密钥建立长连接，监听电视端 `HomeService` 发出的单向 `request=home` 事件，立刻通过 ADB 触发 `am start` 拉起新桌面。
- 实测从原厂窗口出现到新桌面获焦，延迟直接从 `4.97s` 压到 **`343~434 ms`**。
- **双保险**：就算 R2S 断电或停掉 `tv-home-assist`，电视自带的无障碍服务依然会在约 5 秒后兜底跳回新桌面。

---

## 3. 小米智能设备接入层：两条路线从零搭建

这是整个教程最关键的一块——**把家里的米家设备变成局域网内稳定可调的 API**。请按你家常开设备的内存二选一：

### 路线 A：家里有 NAS / 树莓派 / Mac（内存 ≥ 2GB，最省心）
直接部署 **Home Assistant + 小米官方 `ha_xiaomi_home` 集成**：
1. 用 Docker Compose 启动 Home Assistant Container；
2. 安装官方 `ha_xiaomi_home` 集成，浏览器扫码授权登录米家账号；
3. 在 HA 用户头像页生成 **Long-Lived Access Token**；
4. 让后续的 `tv-home-bff` 对接 HA REST API（`/api/states`、`/api/services/...`）即可。优点是零协议开发成本、设备兼容性最全。

### 路线 B：只有小内存软路由（如 NanoPi R2S，968MB 无 Swap）—— 从零搭建 `xiaomi-cloud-bridge` v2
R2S 跑 Docker + HA 极易 OOM，因此改用一个**纯 Python 标准库编写、仅占 ~22MB 内存、只监听回环 `127.0.0.1:8788`** 的轻量适配器 **`xiaomi-cloud-bridge` v2**。

**它到底是怎么工作的？（核心 5 步设计，照着写就能从零复现）**：

1. **OAuth 登录与凭证原子保存（`0600` 权限）**
   - 使用小米官方 OAuth 客户端流程完成一次性授权，得到 `access_token`、`refresh_token` 和过期时间，写入 `/etc/xiaomi-cloud-bridge/config.json`（目录 `0700`、文件 `0600`、仅 `root` 可读）。
   - 刷新凭证时采用**写临时文件 → `os.replace()` 原子替换**，防止断电写坏配置；按有效期 70% 提前刷新。
2. **只读枚举家庭全部设备与 MIoT 规格**
   - 调用小米云端 `v2/homeroom/gethome` 和 `v2/home/device_list_page` 拉取账号下所有设备的 `name`、`model`、`did`、`isOnline`。
   - 对需要接入的设备，查询其 **MIoT-Spec**（确认每项功能对应的 `siid` 服务 ID、`piid` 属性 ID、`aiid` 动作 ID），只把你真正要控的属性写入白名单配置：
     * 灯光开关：通常是 `(siid, piid)`，如 `(2, 1)` / `(3, 1)` / `(4, 1)`
     * 温湿度计（如 `miaomiaoce.sensor_ht.t2`）：温度 `(2, 1)`、湿度 `(2, 2)`（**只读，绝不放进可写集合**）
     * 空调 / 循环扇 / 电压力锅：按各自 spec 枚举开关、温度（限定 `16~30°C`）、模式、档位、摇头、烹饪控制（**加热动作必须单独标出，UI 强制二次确认**）
3. **后台 60 秒轮询 + 12 秒 `WRITE_GUARD` 写保护窗口（防回弹核心！）**
   - **坑点**：刚关掉一盏灯，米家云端缓存可能几秒后才同步；如果后台轮询恰好拉到旧值，界面上的灯会瞬间“弹回开启”。
   - **v2 解决方式**：每次成功写入某设备后，立即更新本地内存缓存并在 **`WRITE_GUARD[id] = now + 12.0`** 记录 12 秒保护窗；轮询合并状态时自动跳过仍在保护期内的设备。
4. **`ThreadingHTTPServer` 并发 + `POST /batch` 批量合并**
   - 多盏灯同时开关（比如「全屋关灯」「游戏模式」）如果逐条发 HTTP 请求，耗时要 5~10 秒且容易排队超时。
   - **v2 解决方式**：改用多线程 `ThreadingHTTPServer`，并提供 **`POST /batch`** 端点——把多路目标状态合并成**一次**小米云端 `v2/miotspec/prop/set` 批量写入，实测约 **0.5 秒**完成全部灯光切换，同时逐项返回 `ok`/`total` 便于上层发现部分失败。
5. **只监听本机回环 + 内部校验头**
   - 严格绑定 **`127.0.0.1:8788`**，要求所有写请求带内部校验头（如 `X-Cloud-Action`）。**绝不直接把 8788 暴露到局域网。**

> [!TIP]
> 在 R2S 上用 OpenWrt 原生 `procd`（`/etc/init.d/xiaomi-cloud-bridge`）托管开机自启，并设置 `respawn 3600 15 3` 防止崩溃死循环。

---

## 4. 安全网关层：`tv-home-bff`（把设备安全暴露给电视）

为了让电视端安全、简洁地调用设备，在 `xiaomi-cloud-bridge` 前面加一层极薄的 **`tv-home-bff`**（同样零依赖 Python 标准库，实测 RSS 约 **`20 MiB`**，两服务合计仅 **`~42.5 MiB`**）：

1. **最小权限隔离**：新建独立系统用户 `tvbff` 运行 BFF，无权读取 `/etc/xiaomi-cloud-bridge/config.json`。
2. **严格监听与防火墙**：
   - **只绑定 `<ROUTER_LAN_IP>:8790`**（禁止 `0.0.0.0`）；
   - 在 OpenWrt `fw4/nftables` 添加 `INPUT` 规则，**只允许来自 `br-lan` 且源 IP 为 `<TV_IP>` 的流量访问 `8790`**，拒绝 WAN、访客网和其他局域网设备。
3. **HTTPS + 可撤销 Bearer Token**：
   - 自动生成随机 64 位 Token 和独立自签证书，私钥 `0600` 存放在 R2S；
   - **禁止把 Token 写进 APK 或前端 JS**，由电视原生层私有 `0600` 文件保管，且 HTTPS 严格校验证书有效期、主机名和叶证书指纹（**禁止 `TrustAll`**）。
4. **简洁 REST 接口（第一版不用 WebSocket，更稳更轻）**：
   - `GET /api/state`：聚合返回全部灯光、温湿度、空调/风扇/电压力锅状态与快照可用性（电视面板可见时每 15 秒轮询一次，收起即降频/停止）
   - `POST /api/action`：按逻辑 ID 白名单校验动作与参数范围，严禁透传任意 MIoT 参数
   - `POST /api/scene/{id}`：执行情景模式（如 `movie` 仅开沙发灯、`game` 沙发+电视灯、`dining` 岛台+厨房灯、`night` 踢脚线灯、`all_on`、`all_off`），执行前记录轻量灯光快照
   - `POST /api/restore`：按快照恢复（带有效期限制，防止过期快照覆盖你随后用米家 App 或小爱做的手动调整）
5. **配置三层解耦**：
   - `devices.json`（仅放网关端）：逻辑 ID → 真实设备 `did`/`siid`/`piid` 与动作白名单
   - `home_layout.json`（放电视端）：房间、显示名、图标、情景、SVG 坐标（不含任何敏感凭证）
   - 凭证：独立 `0600` 文件

---

## 5. 电视端 UI 与 4K 壁纸直连同步

### 5.1 为什么选「极薄原生壳 + 本地 WebView 66」？
- 写 SVG 精修户型图、卡片排版、焦点缩放动画，Web 技术效率远高于 Android 9 原生 XML；
- 所有前端资源构建为纯离线静态包（目标 `chrome66` / `ES2017`），通过原生壳本地加载，**断网也能打开桌面、启动 App、进系统设置和切 PS5**；
- 原生层通过白名单 JS Bridge 提供 `launchApp`、`openPs5`、`openSettings`、`getHomeState`、`sendHomeAction`、`sendHomeScene`、`sendHomeRestore`；
- **原生保底故障界面**：万一 WebView 渲染崩溃或白屏，自动弹出原生按钮让你进设置、回原厂桌面或切 HDMI。

### 5.2 UI 设计关键经验
- **主桌面**：去掉拥挤灰框 Dock 托盘，保留 4 个大气宽圆角矩形原版图标（`288×166` / 面板态 `256×132`，提取电视已装 App 原版图标、零多余文字），搭配左上大时钟、右上温湿度胶囊和右下快捷情景。
- **智能家居面板**：借鉴开源项目 **`ha-hauspanel`** 的现代暗色三列布局（左列 6 大情景卡片 / 中栏 2D 精修建筑平面图 + 圆形灯位状态胶囊 / 右栏纯黑环境大卡 + 3 台可控家电列表卡）。
- **单一焦点框**：电视端严禁依赖鼠标点击思维，整个面板统一一套二维 D-Pad 焦点状态机，刷新状态时按稳定 ID 保留焦点。

### 5.3 电视自己直连 Wallhaven 同步 4K 壁纸
电视 `/data` 空间通常很宽裕（本机剩 34G），**不必非得依赖路由器存壁纸**：
1. 在原生层 `WallpaperStore.kt` 中直连 Wallhaven 公开 API：
   ```text
   https://wallhaven.cc/api/v1/search?categories=100&purity=100&sorting=favorites&order=desc&atleast=3840x2160&ratios=16x9&q=sci-fi
   ```
2. **防 OOM 保护**：老电视只有 3GB 内存，绝不能把 4K 原图整张解码进内存校验。使用 `BitmapFactory.Options.inJustDecodeBounds = true` 只读尺寸头文件校验，单张限 `4MB`、私有缓存池总上限 **`60MB`**、每 **6 小时** 更新一次并自动淘汰旧图，渲染时按 1080p 采样显示。
3. **固定开机首图 + 5 分钟轮换**：将你最喜欢的壁纸（例如国风孙悟空 × 蜘蛛侠 `wallhaven-9d8j98`）独立内置进 APK 作为第 0 张固定启动首图（不被自动更新淘汰），每次冷启动先显示它，**5 分钟（`300000 ms`）** 后平滑淡入轮换其余 4K 壁纸。

---

## 6. 编译打包、安装与一键回滚

### 6.1 轻量构建（无需安装 Android Studio）
准备 `JDK 17` + 最小 Android SDK（`platforms;android-28`、`build-tools;34.0.0`），使用 `aapt2` → `javac` / `kotlinc` → `d8` → `zipalign` → `apksigner` 即可产出几 MB 以内的精简签名 APK。

### 6.2 推荐的验收清单（每次升级后必查）
1. 原有 `protected_packages.txt` 里所有包的状态前后完全一致；
2. 关键采集/系统进程 PID 未被杀死或异常变更；
3. `HomeService` 绑定为 `bound=true`，原有系统无障碍服务全部保留；
4. R2S 上现有业务（如 `tv-bridge:8787`）PID 不变、`MemAvailable` 充足；
5. 电视端无 Token 访问 BFF 返回 `401`，非法设备 ID 返回 `400/404`。

### 6.3 常用一键回滚命令
- **撤销无障碍 Home 接管**（恢复成普通 App）：
  ```bash
  adb shell settings --user 0 put secure enabled_accessibility_services "<操作前备份的原始列表>"
  ```
- **停用 R2S Home 秒切加速**：
  ```bash
  ssh root@<ROUTER_LAN_IP> '/etc/init.d/tv-home-assist disable && /etc/init.d/tv-home-assist stop'
  ```
- **停用 BFF 与云桥并移除防火墙规则**：
  ```bash
  sh r2s-bff/rollback.sh
  ```
- **卸载自制桌面**（原厂桌面始终保留）：
  ```bash
  adb uninstall <你的包名>
  ```

---

## 7. 安全与隐私提示

- 开源或分享配置前，务必移除 `.secrets/`、签名私钥 `*.keystore`、真实米家 `did`、OAuth 凭证、家庭局域网 IP/MAC、实拍户型照片及第三方有版权的壁纸/提取图标。
- 电压力锅等加热类设备**必须**做好状态检查和 UI 二次确认，切勿盲目自动触发加热。

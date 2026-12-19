# 星夜桌面 · FFalcon TV Home

**用遥控器按一次 Home，回到时钟、四个常用入口和一整页灯光控制。**

A remote-first Android TV dashboard with an offline WebView, optional OpenWrt integration and a reversible Home shortcut. No root required.

星夜桌面是为雷鸟电视写的独立 Leanback 应用。默认聚焦智能家居，按确定打开面板，返回键回到桌面。只想换个清爽的电视首页，可以单独使用电视端。

- **离线可用**　时钟、视频、音乐、HDMI 1 和智能家居入口使用本地 HTML 与内联 SVG。无图时自动显示渐变背景。
- **遥控器优先**　方向键移动焦点，菜单键调整设置，可临时回原厂桌面 30 秒。
- **可选全屋控制**　10 路示例灯位、6 组情景、15 分钟内还原上次情景。可接温湿度、空调、风扇和电压力锅状态。云桥不可达时显示未知。
- **可选 Home 加速**　R2S 走已授权的 ADB 通道。路由器掉线时，电视本地无障碍服务仍会尝试切换。

## 架构

```mermaid
flowchart LR
    Stock[原厂桌面进入前台] --> Service[HomeService]
    Service -->|本机启动| App[Android TV 应用]
    Service -->|单向事件| Assist[R2S Assist]
    Assist -->|核对焦点后通过 ADB 启动| App
    App <--> View[离线 WebView 和 SVG]
    App <-->|HTTPS 8790| BFF[R2S BFF]
    BFF <-->|回环 8788| Bridge[用户自备的兼容云桥]
    Bridge <--> Devices[米家设备]
```

### 免 Root 和 R2S 秒切是怎么做的？

部分雷鸟固件会拒绝带 `category.HOME` 的第三方应用。这里保留原厂启动器，用 `LEANBACK_LAUNCHER` 安装。用户启用无障碍后，`HomeService` 仅关注原厂主窗口的状态变化，无需读取页面内容。

Android 9 在 Home 后可能延迟后台应用跳转。可选的 Assist 订阅本机事件，核对用户、固件、事件时效和窗口焦点后，通过已授权的 ADB 连接执行固定启动命令。实际耗时取决于固件与网络。另两个常见坑是旧 WebView 缺少实时模糊，以及 HDMI 编号由厂商定义。详见[复现教程](TUTORIAL.md)。

## 兼容范围

| 组件 | 参考环境与限制 |
| --- | --- |
| 电视 | 雷鸟 `tcl_m7642`，Android 9 / API 28，WebView 66，1920 × 1080 逻辑画布。其他机型需核对原厂包名、设置入口与信源映射 |
| HDMI 与 Assist | 针对特定 TVOS 固件做版本检查，版本不匹配时停止自动操作 |
| R2S（可选） | NanoPi R2S 或同类 OpenWrt 主机，Python 3.10+、procd、fw4/nftables。Assist 另需 OpenSSL 命令行 |
| 开发机 | 当前构建脚本面向 macOS，需 JDK 17、Maven、Node.js 18+、npm、OpenSSL 和解压工具。测试需本机 Chrome |

## 快速开始 · 5 步

1. **准备源码**　进入仓库根目录。默认读取 `config/*.example.json`，无需设备凭证。
2. **预览桌面**　运行 `(cd web-ui && npm ci && npm test)`，然后用 Chrome 打开 `web-ui/dist/index.html`。方向键移动，Enter 确认，Esc 返回，M 打开菜单。
3. **选择素材**　可直接用渐变和 SVG，或在 `web-ui/wallpapers/` 放入自己有权使用的 `1.jpg` 至 `6.jpg`，运行 `(cd web-ui && npm run build)`。图标可在 `web-ui/icons.js` 中自行绘制。
4. **构建电视端**　运行 `./tv-app/build.sh`。首次会准备 Android 工具链并生成本地签名。无自备图片时可执行 `python3 scripts/verify_apk.py` 检查默认包。
5. **安装和试用**　在自己授权的电视上安装 `tv-app/ffalcon-leanback-probe.apk`，先手动打开，再按需启用无障碍。[配置指南](config/README.md)说明如何接入 BFF 与 Assist，两者可独立选择。

## 仓库导览

| 路径 | 内容 |
| --- | --- |
| `tv-app/` | Android 壳、无障碍、启动逻辑、HTTPS 客户端、壁纸缓存与构建脚本 |
| `web-ui/` | 前端、SVG、通用灯位面板与离线浏览器测试 |
| `r2s-bff/` | 电视专用 HTTPS 接口、服务脚本、输入过滤模板、停用脚本 |
| `r2s-assist/` | 可选的 Home 切换辅助服务 |
| `config/` · `scripts/` | 示例配置、接入说明和本地检查工具 |

## 安全与授权

- 仓库不包含米家 OAuth、云桥实现、实机配置、壁纸、商业应用图标或可安装包。智能控制需自备兼容云桥。远程启动电压力锅加热已禁用。
- APK 内的界面和自备图片可以被提取。凭证仅保存在部署端。不要公开 ADB、BFF 或云桥端口，不要把部署文件、真实户型或截图放入版本库。
- 默认关闭联网壁纸。自备图片和可选第三方图源的使用权由使用者核实。项目与雷鸟、TCL、小米及各应用厂商无隶属关系。

## 致谢与许可

感谢 Android、OpenWrt、Kotlin、esbuild 和 Playwright 社区。面板布局受 ha-hauspanel 启发。感谢 Wallhaven 提供可选的壁纸检索服务。

原创代码按 [MIT License](LICENSE) 发布。第三方商标、软件和图片各自遵循原有权利与许可。

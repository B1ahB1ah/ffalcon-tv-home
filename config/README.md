# 从示例到本地部署

桌面可独立工作。以下步骤只用于需要真实设备控制或 Home 加速的环境。所有尖括号字段均为占位符，先在仓库外准备部署文件。

## 界面和灯光

在根目录执行以下命令，可创建已被 Git 忽略的两个本地文件。已有配置时跳过这一步。

```sh
cp -n config/devices.example.json config/devices.json
cp -n config/home_layout.example.json config/home_layout.json
```

- `home_layout.json` 决定显示名称与情景点亮列表。保留 `lamp01` 至 `lamp10` 的顺序及 6 个情景 ID。`label` 最多 12 字，建议 2 至 5 字。`plan.js` 绘制通用开关阵列。
- `devices.json` 里的 `bridgeId` 是自备云桥使用的唯一别名，只接受 1 至 64 位字母、数字、下划线或短横线。示例中的 `<BRIDGE_ID_01>` 等占位符会阻止 BFF 启动。真实设备标识及授权只由云桥持有。
- 每个情景必须列出所有灯位的布尔目标，和界面的 `on` 数组一致。运行 `(cd web-ui && npm run build)` 检查。仅标签、逻辑 ID 和场景开关表会编入 JS。自定义标签也可能泄露隐私。
- 壁纸仅支持 `web-ui/wallpapers/1.jpg` 至 `6.jpg`，每张不超过 4 MB，建议 1920 × 1080，事先移除照片元数据。不要提交素材或带素材的构建结果。图标直接使用 `icons.js` 的线条 SVG，修改时只使用原创或获授权的路径。

## 自备云桥接口

BFF 仅连接 `127.0.0.1:8788`。下列约定摘自 `r2s-bff/server.py`，并非直接调用米家公开 API。先在自己的桥上实现或适配这些接口。写接口使用 JSON，携带 `X-Cloud-Action: light-control`。

| 接口 | 请求与成功响应 |
| --- | --- |
| `GET /device/<alias>` | 返回 `{"on":true}`，取值必须为布尔型 |
| `POST /device/<alias>` | 传入 `{"on":false}`，返回 `{"accepted":true}` |
| `POST /batch` | 传入 `{"devices":["demo_a"],"on":true}`，返回 `{"accepted":true,"total":1,"ok":["demo_a"]}` |
| `GET /environment` | 温湿度字段 `living_temp` 和 `living_humidity`，可附带 `appliances` 对象，使用 `ac`、`fan`、`cooker` 与各自的 `online` 字段 |
| `POST /appliance` | 另需 `X-Appliance-Key`。请求如 `{"command":"fan_off"}`，返回 `{"accepted":true}`。由桥按型号和状态验证命令 |

桥接端应自行执行动作白名单与状态检查。BFF 的 `physicalConfirmed=false` 表示只收到桥接回执，仍需核对实际设备。

## BFF 部署清单

1. 在 OpenWrt 创建独立的 `tvbff` 用户和组，禁止交互登录。该用户不能读取云桥授权文件。将 `server.py` 放到 `/usr/lib/tv-home-bff/`，将 init 文件安装为 `/etc/init.d/tv-home-bff`。脚本由管理员持有。
2. 在 `/etc/tv-home-bff/` 放置 `devices.json`、`router.ip`、`tv.ip`、`server.crt`、`server.key`、`token`。两个地址文件各一行，分别填写 `<ROUTER_LAN_IP>` 与 `<TV_IP>`。启用家电功能还需与桥一致的 `appliance.key`。限制目录和文件权限，仅服务用户与管理员可读。
3. 使用本地生成的独立 TLS 叶证书，IP SAN 必须与 `router.ip` 一致。令牌用 `openssl rand -hex 32` 在受保护目录生成并去掉末尾换行。电视端只接收叶证书、路由地址和专用令牌，绝不复制私钥或云端授权。
4. 在仓库外复制 `25-tv-home-bff.nft`，替换两个 IP 占位符并核对 `br-lan`。按本机 fw4 规则放入 `/etc/nftables.d/`。先执行 `fw4 check`，确认没有冲突后再应用。核对 `nft list chain inet fw4 tv_home_input` 和其他链的策略，仅授权电视可连端口 8790，随后启动服务。
5. 在电视应用私有目录 `files/` 中放置 `router.ip`、`tv-home.crt`、`tv-home.token`，权限均为 `0600`。后者是 64 位小写十六进制文本。校验设备时间和证书有效期。`GET /health` 仅表示服务可响应，`GET /api/state` 才会核对令牌并读取状态。

### 首次配置电视应用

仅在受控环境的全新安装使用临时调试包。先构建正式包，再运行 `PROVISION_ONLY=1 ./tv-app/build.sh` 生成低版本号的 `tv-app/.build/provision-only.apk`。两者使用同一份本地签名。安装临时包后，通过已授权的 ADB 使用 `run-as dev.ffalcon.home.probe` 将上述三个文件写入私有目录。以下示例假设已设置 `TV_SERIAL` 和指向本地受保护目录的 `PRIVATE_DIR`。

```bash
set -eu
adb -s "$TV_SERIAL" install tv-app/.build/provision-only.apk
for name in router.ip tv-home.crt tv-home.token; do
  adb -s "$TV_SERIAL" shell -T "run-as dev.ffalcon.home.probe sh -c 'umask 077 && mkdir -p files && cat > files/$name && chmod 600 files/$name'" < "$PRIVATE_DIR/$name"
done
adb -s "$TV_SERIAL" install -r tv-app/ffalcon-leanback-probe.apk
```

立刻确认正式包已覆盖、`run-as` 无法继续访问。若中途失败，在恢复正常使用前完成覆盖或移除临时包并轮换令牌。已安装高版本时不要强制降级。默认无需 `online-walls` 文件，只有主动在私有 `files/` 创建该标记，重启后才会请求 Wallhaven。

## 可选 Assist

使用单独的 `tvassist` 用户和组。将脚本放在 `/usr/lib/tv-home-assist/tv_home_assist.py`，服务文件安装为 `/etc/init.d/tv-home-assist`。`/etc/tv-home-assist/` 下需要 `tv.ip` 和仅该服务可读的、已获电视授权的独立 `adbkey`。不要复用个人电脑主密钥。

先以该用户运行 `python3 -I -B /usr/lib/tv-home-assist/tv_home_assist.py --probe` 检查授权和固件。仅在隔离可信网络、用户 0、原厂窗口与固件均匹配时考虑启用。无需加速时关闭该服务并撤销相应 ADB 授权。

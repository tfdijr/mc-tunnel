#MC隧道v1.1.0-Bedrock TCP+UDP over TCP/Cloudflare WSS

把 Minecraft 基岩版使用的 **TCP + UDP** 流量封装进 **TCP 或 WebSocket**，让安卓手机通过一个 TCP/HTTPS 入口加入 Windows 上的基岩版服务器。附带 Windows 桌面端和 Android 端，两端都有可视化界面。

> 基岩版的 NetherNet 会先用 **TCP 19132** 做信令，再用 **UDP 19132** 传输游戏数据；本工具现在两条通道都转发。

![Windows 主界面](Dist/screenshots/windows-main.png)

## 运行效果

服务端监听（同一 TCP 端口兼容普通 TCP 与 Cloudflare WSS）：

![Windows 服务端](Dist/screenshots/windows-server.png)

客户端经真实 Cloudflare Quick Tunnel + WSS 连接，并转发 12 个 Minecraft 大小的 UDP 测试包：

![Cloudflare WSS 已连接](Dist/screenshots/windows-cloudflare-wss.png)

## 已构建文件

| 平台 | 文件 | 说明 |
| --- | --- | --- |
|Windows10/11x64| [`Dist/MC-Tunnel-Windows-x64.zip`](Dist/MC-Tunnel-Windows-x64.zip) | 解压后双击 `MC-Tunnel.exe`，免安装 |
|Android7.0+| [`Dist/MC-Tunnel-Android.apk`](Dist/MC-Tunnel-Android.apk) | 自签名调试 APK，需允许“安装未知应用” |

Windows 包已内置精简 Java 运行时（约 48 MB），不需要另装 Java。Android APK 使用 `minSdk24`、`targetSdk35`。

## Linux 版（.deb）

支持 Debian / Ubuntu / Kali 等。deb 不内置 Java 运行时，需要 Java 17 或更高版本。

1. 下载 [`MC-Tunnel-Linux-all.deb`](https://github.com/tfdijr/mc-tunnel/raw/main/dist/MC-Tunnel-Linux-all.deb)。
2. 在下载文件所在目录执行：

   ```bash
   sudo apt install ./MC-Tunnel-Linux-all.deb
   ```

3. 启动：

   ```bash
   mc-tunnel
   ```

   也可以从应用菜单打开“MC 隧道”。

首次作为服务端监听前，请放行 TCP 9000：

```bash
sudo ufw allow 9000/tcp
```

配置保存在用户主目录的 `.udp2tcp` 下；deb 已内置中文字体，不需要额外安装字体。

> Linux 版与 Windows 版使用同一套协议；P2P 失败会自动回退中继。

## 为什么适合 Minecraft 基岩版

- 基岩版使用 **NetherNet**：TCP 19132 信令 + UDP 19132 游戏数据。本工具在 Windows 侧同时连接这两个端口，并把两条流复用进一个 TCP/WSS 隧道。
- **只需要放行 TCP 端口**，不用把 UDP 19132 暴露到公网。
- 每个安卓玩家的本地 TCP/UDP 来源会成为一个独立会话，服务端分别转发到 `127.0.0.1:19132`，所以多个玩家可以同时进同一个基岩版服务器。
- 支持 **Cloudflare Tunnel 的 WSS**：Cloudflare 免费 HTTP 隧道通常只转发 HTTP/WebSocket，本工具会把隧道帧装进 WebSocket 二进制消息，因此可以直接走 `WSS://你的域名/隧道`。
- 安卓端使用前台服务 + 运行期 CPU/Wi-Fi 唤醒锁，并提供“后台保活设置”按钮，切换到 Minecraft 后尽量保持隧道。

## P2P 直连（v1.1.0 新增，独立“实验功能”卡片） P2P 直连（v1.1.0 新增，独立“实验功能”卡片） P2P 直连（v1.1.0 新增，独立“实验功能”卡片） P2P 直连（v1.1.0 新增，独立“实验功能”卡片）

Windows 和 Android 都有独立的 **P2P 直连加速** 卡片，带“实用功能”标识和两个开关：

- **P2P UDP**：Minecraft 的 UDP 游戏数据尝试走直连；
- **P2P TCP**：NetherNet 的 TCP 信令尝试走同一条可靠 UDP 直连通道。

工作方式：

```文本
先建立 Cloudflare WSS 中继
        ↓
通过中继交换 STUN 候选地址
        ↓
UDP 打洞 / 直连探测
        ↓
成功：UDP直连；TCP可走靠UDP通道
失败：自动继续走中继，不影响游戏
```

注意：

- **建议优先使用 Wi-Fi 连接，不建议用手机数据流量。** 移动数据通常是 CGNAT/对称 NAT，P2P 打洞成功率低，而且流量消耗更大；失败会自动回退中继。
- 默认关闭，两端都要打开对应开关才会尝试。
- 需要双方网络允许 UDP 打洞；同为 CGNAT/对称 NAT 时可能失败，失败会自动回退。
- 没有公网 IPv4/IPv6 且不在同一局域网时，成功率取决于路由器 NAT 类型，不能保证直连。
- 失败原因会写入运行日志，并输出到控制台（Windows 的 stdout/stderr、Android 的 logcat）。
- 失败诊断会显示：对端候选数量、本端是否有公网候选、已发探测、收到对方探测、收到探测回应、收到加密包数量，用于区分防火墙/CGNAT 与候选交换问题。
- 直连流量仍然使用由中继握手派生的 AES-GCM 密钥加密。

## 推荐拓扑：Windows 服务器 + Cloudflare Tunnel + 安卓玩家

```文本
安卓 Minecraft
   │ TCP 19132（NetherNet 信令）+ UDP 19132（游戏数据）
   ▼
安卓 MC 隧道（客户端，同时监听 TCP/UDP 19132）
│WSS wss://mc.example.com/tunnel:443(AES-256-GCM)
   ▼
Cloudflare 边缘 / Tunnel（HTTP 类型路由）
│HTTP+WebSocket升级
   ▼
本地的Windows ── 127.0.0.1:9000
                              │
                        MC 隧道（服务端）
│ TCP + UDP 127.0.0.1:19132 │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │ │
                              ▼
                    Minecraft 基岩版服务器（1.26+）
```

### 1. Windows 服务端

1. 先启动 Minecraft 基岩版服务器 的 BDS 会监听 **接口是 TCP 19132 + UDP 19132**。
2. 在 `server.properties` 中确认/加入：
   ```属性
   server-port=19132
   server-public-ip=127.0.0.1
   server-udp-ports=19132
   ```
修改后重启BDS.`server-public-ip=127.0.0.1` 让服务端把客户端指回本机隧道。
3. 解压 `MC-Tunnel-Windows-x64.zip`，双击 `MC-Tunnel.exe`。
4. 模式选 **服务端**：
   - TCP 监听：`0.0.0.0` / `9000`
   - TCP/UDP 目标：`127.0.0.1` / `19132`
   - 共享密钥：建议填写一串足够长的随机字符（可留空，但不加密）。
5. 点击 **启动隧道**，状态变为“监听中”。

> 如果是旧版 BDS（RakNet 纯 UDP），同样填 19132，工具会继续兼容 UDP-only 服务端。

###2.CloudFlare隧道

在 Windows 上安装 `云焰的` 后，最简单的临时测试：

```PowerShell
cloudflared tunnel --url http://127.0.0.1:9000
```

它会输出一个 `https://xxxx.trycloudflare.com` 地址。这个地址可以直接作为安卓端的 WSS 服务器地址。

正式使用建议创建命名 Tunnel，在 Cloudflare 控制台把公共主机名指向本地 HTTP 服务：

```yaml
tunnel: <你的 tunnel id>
credentials-file: C:\Users\你\.cloudflared\<id>.json
ingress:
  - hostname: mc.example.com
    service: http://127.0.0.1:9000
  - service: http_status:404
```

```powershell
cloudflared tunnel run <tunnel-name>
```

Cloudflare 控制台的该主机名需要是 **HTTP 类型**路由（服务填 `http://127.0.0.1:9000`），并开启 **WebSockets**（默认开启）。不要填 `tcp://localhost:9000`，那是给 `cloudflared access tcp` 用的，不能直接给 `wss://` 用。不需要在路由器上映射 UDP 19132，也不需要开放 9000 到公网。

> 本工具的服务端在同一个 TCP 9000 端口上自动识别两种连接：
> - 普通 TCP 隧道（直接连 9000）
> - HTTP WebSocket Upgrade（Cloudflare 转发过来）
>
> 因此不需要为 Cloudflare 单独再开一个端口。

### 3. 安卓客户端

1. 安装 `MC-Tunnel-Android.apk`，允许通知权限（Android 13+）。
2. 模式选 **客户端**：
   - 本地 TCP/UDP 监听：`127.0.0.1` / `19132`
   - 远程地址：`mc.example.com`（或 `xxxx.trycloudflare.com`）
   - 端口：`443`
   - 连接方式：**Cloudflare WSS**
   - 共享密钥：与 Windows 服务端完全一致
3. 点击 **启动隧道**，状态变为“已连接”。
4. 建议在系统电池设置中允许本应用后台运行。
5. 如果切换到 Minecraft 后断线，点 App 里的 **“后台保活设置”**，允许忽略电池优化；Vivo/iQOO 还需要在 i 管家/系统设置里允许 **自启动、后台运行、后台高耗电**，并在最近任务里锁定本应用。

### 4. Minecraft 里添加服务器

在 Minecraft 基岩版“服务器”页添加：

- 地址：`127.0.0.1`
- 端口：`19132`

注意：地址和端口是**两个输入框**，不要把 `127.0.0.1:19132` 整串填进地址栏；也不要把 Cloudflare 域名填进 Minecraft。

Minecraft 发出的 TCP 信令和 UDP 数据会先到本机 `127.0.0.1:19132` 的 MC 隧道，再经 WSS 到 Windows，最后分别转发给真正的基岩版服务器。

## 普通 TCP 直连（不用 Cloudflare）

如果服务器有公网 IP，或者用其他 TCP 端口映射：

1. Windows 服务端保持 `TCP 9000`，防火墙放行 TCP 9000。
2. 路由器把公网 `TCP 9000` 映射到 Windows 主机。
3. 安卓客户端连接方式选 **普通 TCP**，地址填公网 IP/域名，端口 `9000`。
4. 共享密钥两端一致。

不需要映射 UDP 19132。

## 界面与功能

- 服务端 / 客户端切换，配置自动保存（共享密钥不保存）。
- 实时状态、上行/下行速率、累计流量、包数、活动会话、运行时间。
- 彩色运行日志，可复制、清空。
- 可选共享密钥：
  - HMAC-SHA256 握手认证
  - HKDF-SHA256 派生密钥
  - 每帧 AES-256-GCM 加密
- WebSocket 传输：RFC 6455 二进制帧，客户端掩码，服务端自动握手。
- 心跳：15 秒应用层 PING，45 秒无响应自动重连，适配 Cloudflare 的空闲超时。
- 多会话：一个 TCP/WSS 连接内用 32 位 session id 复用多个本地 TCP/UDP 来源。
- 空闲会话 120 秒自动回收，单连接最多 256 个会话，最多 64 个隧道客户端。

## 安全说明

- **填写共享密钥时**：隧道帧经过 AES-256-GCM 加密，握手用 HMAC 认证；Cloudflare WSS 本身还有 TLS。
- **留空密钥时**：只有传输层保护（WSS 有 TLS；普通 TCP 没有），隧道内容不加密。公网使用强烈建议填写密钥。
- 共享密钥不会写入磁盘；安卓应用被系统回收后如果检测到上次使用了密钥，会拒绝自动明文重连，要求重新打开应用输入。
- Android APK 使用本地调试证书签名，不是应用商店签名；仅自行安装使用。

## 从源码构建

要求：

- JDK 17
- Android SDK：`platforms/android-35`、`build-tools/35.0.1`
- Windows 10/11 x64，.NET Framework 4.8（系统自带，用于编译启动器）
- Python + Pillow（仅重新生成图标时需要）

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts\build-windows.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts\build-android.ps1
```

Windows 构建流程：`javac → jar → jlink 精简运行时 → C# 原生启动器 → zip`。  
Android 构建流程：`aapt2 → javac → d8 → zipalign → apksigner`。

### 运行协议测试

```powershell
$j = "C:\Users\ID\.jdks\openjdk-26"
$out = "build\test-classes"
New-Item -ItemType Directory -Force $out | Out-Null
$src = Get-ChildItem shared\src,tests\src -Recurse -Filter *.java | % FullName
& "$j\bin\javac.exe" --release 17 -encoding UTF-8 -d $out $src
& "$j\bin\java.exe" -cp $out io.udp2tcp.core.TunnelIntegrationTest
& "$j\bin\java.exe" -cp $out io.udp2tcp.core.TcpTunnelTest
```

测试覆盖：普通 TCP、WebSocket 明文/加密、60 KB UDP 大包、40 KB TCP 流、多个本地来源、错误密钥、HTTP 健康检查、Bedrock NetherNet TCP 信令。

Cloudflare 真实链路验证：

```powershell
cloudflared tunnel --url http://127.0.0.1:9000
& "$j\bin\java.exe" -cp $out io.udp2tcp.core.WssSmoke <xxxx>.trycloudflare.com 443 19134 <密钥>
```

已实测 Cloudflare Quick Tunnel + WSS + AES-256-GCM 的端到端回显。

## 目录

```text
shared/src/         两端共用的隧道协议、UDP 中继、WebSocket/TLS 传输
windows/src/        Swing 桌面界面、配置、Windows 启动器
android/src/        Android 界面、前台服务、通知
android/res/        Android 主题、图标
tests/src/          无依赖集成测试与演示工具
scripts/            构建脚本、图标生成
dist/               已构建 Windows ZIP、Android APK、截图
```

## 已知限制

- 这是把 TCP/UDP 复用到一条 TCP/WSS 连接上，TCP 的队头阻塞会带来额外延迟；对基岩版联机可用，但不适合对延迟极敏感的竞技场景。
- 不支持 UDP 广播/组播；Minecraft 里需要手动添加服务器，不能依赖局域网自动发现。
- 服务端固定转发到一个 TCP/UDP 目标（默认 `127.0.0.1:19132`），不提供多目标路由。
- Cloudflare Quick Tunnel 地址每次重启都会变化，且没有可用性保证；长期使用请用命名 Tunnel。
- 安卓端需要保持前台服务运行；部分国产系统的省电策略可能仍需手动允许自启动/后台运行，否则仍可能被 OEM 清理。
- 没有实现 UDP 包重传/排序以外的可靠性增强；Minecraft 自己的协议会处理丢包/乱序。

## 许可证

仅供个人联机使用。Minecraft 是 Mojang / Microsoft 的商标，本项目与官方无关。

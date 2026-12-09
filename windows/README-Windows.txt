MC 隧道 1.0.0（Windows）
================================

启动
----
双击 MC-Tunnel.exe。
如果系统拦截或缺少 .NET Framework，可双击 Start-MC-Tunnel.bat。

用途
----
把 Minecraft 基岩版使用的 TCP + UDP 流量封装进 TCP / WebSocket，
适合 Windows 开基岩版服务器、安卓手机加入联机。
基岩版 1.26+ 的 NetherNet 会先用 TCP 19132 信令，再用 UDP 19132 传数据；
本工具两条通道都会转发。
支持两种连接方式：
  1. 普通 TCP 直连（服务器有公网 TCP 端口时）
  2. Cloudflare WSS（Cloudflare Tunnel 免费 HTTP 隧道）

快速开始（Windows 作为服务端）
------------------------------
1. 在 BDS 的 server.properties 中加入：
   server-public-ip=127.0.0.1
   server-udp-ports=19132
   然后重启服务器。
2. 打开 MC-Tunnel.exe，选择“服务端”。
3. TCP 监听：0.0.0.0:9000
   TCP/UDP 目标：127.0.0.1:19132
4. 如需加密，填写共享密钥；安卓端必须填写同一个密钥。
5. 点击“启动隧道”。

Cloudflare Tunnel 方式
----------------------
1. 在本机运行 cloudflared，把 HTTP 类型的公共主机名指向 http://127.0.0.1:9000。
   不要用 tcp://localhost:9000，那个只能给 cloudflared access tcp 用。
   例如：
     cloudflared tunnel --url http://127.0.0.1:9000
   会得到一个 https://xxxx.trycloudflare.com 地址。
2. 安卓端“连接方式”选择 Cloudflare WSS。
   服务器地址填 xxxx.trycloudflare.com，端口填 443。
3. 同一 TCP 端口同时兼容普通 TCP 与 WebSocket，无需改服务端。

普通 TCP 方式
-------------
1. 路由器/防火墙把 TCP 9000 映射到 Windows 主机。
2. 安卓端选择“普通 TCP”，填公网 IP/域名和 9000。

安卓端与 Minecraft
-------------------
1. 安装 MC-Tunnel-Android.apk，打开后选择“客户端”。
2. 本地 TCP/UDP 监听保持 127.0.0.1:19132。
3. 填服务器地址、端口和共享密钥，启动隧道。
4. 在 Minecraft 中添加服务器：地址填 127.0.0.1，端口填 19132（两个输入框分开填）。
5. 安卓端会常驻前台服务，切换到 Minecraft 不会断开。

P2P 直连（可选）
----------------
Windows 和安卓端都有“P2P 直连”的 UDP/TCP 开关，默认关闭。
打开后会在中继连接成功之后尝试 STUN + UDP 打洞：
- UDP 游戏数据优先走直连；
- TCP 信令走可靠的 UDP 直连通道；
- 打洞失败自动继续走 Cloudflare 中继，不会断开现有游戏。
无公网 IP、不同局域网时成功率取决于路由器 NAT；CGNAT/对称 NAT 很可能失败。

注意
----
- 仅需放行/映射 TCP 端口，不需要把 UDP 19132 暴露到公网。
- 共享密钥不会保存；重新打开应用需要再次输入。
- 如果手机系统清理后台，请在电池设置中允许本应用后台运行。
- Windows 首次监听时如弹出防火墙提示，请选择“允许访问”。

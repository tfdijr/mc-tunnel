MC 隧道 Linux 版
=================

安装
----
sudo apt install ./MC-Tunnel-Linux-all.deb

安装后可以从应用菜单打开 “MC 隧道”，或在终端运行：

    mc-tunnel

依赖
----
需要 Java 17 或更高版本（默认安装 default-jre）。
deb 包不内置 Java 运行时，以减少体积；但已内置 Noto Sans SC 中文字体。

使用
----
- Linux 作为服务端：选择“服务端”，本地监听 0.0.0.0:9000，目标 127.0.0.1:19132。
- Linux 也可以作为客户端：选择“客户端”，填远程 TCP/WSS 地址和本地端口。
- 首次作为服务端监听前，请放行 TCP 9000，例如：

    sudo ufw allow 9000/tcp

- 如果用 Cloudflare Tunnel，隧道地址必须是 http://localhost:9000（不是 tcp://）。
- P2P 直连为可选功能，失败会自动回退中继。
- 建议优先使用 Wi-Fi，不建议用手机移动数据做 P2P。

配置文件
--------
保存在 ~/.udp2tcp/settings.properties。
共享密钥不会保存。

日志
----
P2P 诊断会输出到终端，同时显示在应用“运行日志”中。
如果通过应用菜单启动，可在终端运行 mc-tunnel 查看实时日志。

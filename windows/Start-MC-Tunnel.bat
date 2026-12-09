@echo off
start "" "%~dp0runtime\bin\javaw.exe" -Dfile.encoding=UTF-8 -Xmx256m -cp "%~dp0app\mc-tunnel.jar" io.udp2tcp.win.WindowsApp

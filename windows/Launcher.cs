using System;
using System.Diagnostics;
using System.IO;
using System.Windows.Forms;

internal static class Launcher
{
    [STAThread]
    private static void Main()
    {
        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string java = Path.Combine(baseDir, "runtime", "bin", "javaw.exe");
        string jar = Path.Combine(baseDir, "app", "mc-tunnel.jar");
        if (!File.Exists(java) || !File.Exists(jar))
        {
            MessageBox.Show("运行时文件缺失，请重新解压完整的 MC-Tunnel 文件夹。",
                "MC 隧道", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return;
        }
        try
        {
            ProcessStartInfo info = new ProcessStartInfo();
            info.FileName = java;
            info.Arguments = "-Dfile.encoding=UTF-8 -Xmx256m -cp \"" + jar + "\" io.udp2tcp.win.WindowsApp";
            info.WorkingDirectory = baseDir;
            info.UseShellExecute = false;
            info.CreateNoWindow = true;
            Process.Start(info);
        }
        catch (Exception error)
        {
            MessageBox.Show("启动失败：" + error.Message,
                "MC 隧道", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}

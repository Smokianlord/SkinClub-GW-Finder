using System;
using Microsoft.Win32;

namespace SkinClubGiveawayDesktop
{
    // "Start with Windows": one value in the Run key of the signed-in user, so no admin rights are needed. Windows
    // then starts the app hidden in the tray. It can also be switched off in Task Manager > Startup apps.
    internal static class Autostart
    {
        public const string TrayArgument = "--tray";
        private const string ValueName = "SkinClubGWFinder";
        internal static string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

        internal static string Command(string exePath)
        {
            return "\"" + exePath + "\" " + TrayArgument;
        }

        // Called at every start too: the app is a single file that may have been moved since the last time.
        public static void Apply(bool on, string exePath)
        {
            try
            {
                using (RegistryKey key = Registry.CurrentUser.CreateSubKey(RunKey))
                {
                    if (key == null) return;
                    string saved = key.GetValue(ValueName) as string;
                    if (!on) { if (saved != null) key.DeleteValue(ValueName, false); }
                    else if (saved != Command(exePath)) key.SetValue(ValueName, Command(exePath));
                }
            }
            catch (Exception ex) { Diag.Swallow("Setting \"Start with Windows\"", ex); }
        }
    }
}

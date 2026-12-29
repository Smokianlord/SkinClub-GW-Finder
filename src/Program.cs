using System;
using System.Reflection;
using System.Threading;
using System.Windows.Forms;

[assembly: AssemblyTitle("SkinClub GW Finder")]
[assembly: AssemblyProduct("SkinClub GW Finder")]
[assembly: AssemblyDescription("SkinClub creator giveaway monitor")]
[assembly: AssemblyVersion("2.6.0.0")]
[assembly: AssemblyFileVersion("2.6.0.0")]
[assembly: AssemblyInformationalVersion("2.6.0")]

namespace SkinClubGiveawayDesktop
{
    static class Program
    {
        internal static readonly string DisplayTitle = "SkinClub GW Finder v" + typeof(Program).Assembly.GetName().Version.ToString(3);

        private const string MutexName = @"Local\SkinClubGWFinder.SingleInstance";
        private const string ShowEventName = @"Local\SkinClubGWFinder.ShowWindow";

        // The app's own taskbar identity. Without it, Windows groups the window by the exe's path and shows
        // the icon it cached for that path, which can be an old icon long after the exe was updated. With
        // it, the taskbar shows the icon the window itself supplies.
        private const string AppUserModelId = "Smokianlord.SkinClubGWFinder";

        [System.Runtime.InteropServices.DllImport("shell32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
        private static extern int SetCurrentProcessExplicitAppUserModelID(string appId);

        public const string NotificationDisplayName = "SkinClub GW Finder";

        // Windows labels notifications (and lists the app under Settings > Notifications) by the
        // display name registered for the app's taskbar identity. With none registered it shows the raw
        // identity, "Smokianlord.SkinClubGWFinder". This per-user key needs no admin rights.
        internal static void RegisterNotificationIdentity()
        {
            try
            {
                string iconPath = System.IO.Path.Combine(DataStore.DataDir, "notification-icon.png");
                if (!System.IO.File.Exists(iconPath))
                {
                    System.IO.Directory.CreateDirectory(DataStore.DataDir);
                    // Not disposed: AppIconSized can hand back the shared app icon.
                    System.Drawing.Icon icon = Ui.AppIconSized(256);
                    using (System.Drawing.Bitmap bmp = icon.ToBitmap())
                        bmp.Save(iconPath, System.Drawing.Imaging.ImageFormat.Png);
                }
                using (Microsoft.Win32.RegistryKey key = Microsoft.Win32.Registry.CurrentUser.CreateSubKey(
                    @"Software\Classes\AppUserModelId\" + AppUserModelId))
                {
                    if (key == null) return;
                    key.SetValue("DisplayName", NotificationDisplayName);
                    key.SetValue("IconUri", iconPath);
                }
            }
            catch (Exception ex) { Diag.Swallow("Registering the notification name", ex); }
        }

        [STAThread]
        static void Main(string[] args)
        {
            bool inTray = Array.IndexOf(args, Autostart.TrayArgument) >= 0;
            try { SetCurrentProcessExplicitAppUserModelID(AppUserModelId); }
            catch (Exception ex) { Diag.Swallow("Setting the taskbar identity", ex); }
            RegisterNotificationIdentity();
            // Only one copy may run: two copies would write data.json and launch browsers at the
            // same time. A second launch just asks the running copy to come to the front.
            bool firstInstance;
            using (Mutex mutex = new Mutex(true, MutexName, out firstInstance))
            {
                if (!firstInstance)
                {
                    if (inTray) return; // started by Windows while it already runs: nothing to show
                    try { using (EventWaitHandle existing = EventWaitHandle.OpenExisting(ShowEventName)) existing.Set(); }
                    catch (Exception ex) { Diag.Swallow("Signalling the running copy", ex); }
                    return;
                }

                // Unhandled errors are written to crash.log (next to data.json) instead of vanishing.
                Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
                Application.ThreadException += delegate(object s, ThreadExceptionEventArgs e)
                {
                    Diag.ReportCrash("UI thread", e.Exception);
                    MessageBox.Show("Something went wrong, but the app is still running.\n\n" + e.Exception.Message +
                        "\n\nDetails were saved to:\n" + Diag.CrashFile, DisplayTitle, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                };
                AppDomain.CurrentDomain.UnhandledException += delegate(object s, UnhandledExceptionEventArgs e)
                {
                    Diag.ReportCrash("Background thread", e.ExceptionObject as Exception);
                    BrowserProcessManager.Shutdown();
                };

                // Two independent shutdown hooks plus the Job Object itself make browser
                // cleanup reliable for normal close, managed shutdown, and most crashes.
                Application.ApplicationExit += delegate { BrowserProcessManager.Shutdown(); };
                AppDomain.CurrentDomain.ProcessExit += delegate { BrowserProcessManager.Shutdown(); ActivityLog.SaveFile(); };
                ActivityLog.StartFile(System.IO.Path.Combine(DataStore.DataDir, "logs", "activity.log"));
                Autostart.Apply(AppSettings.Current.StartWithWindows, Application.ExecutablePath);
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);

                using (EventWaitHandle showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName))
                {
                    try
                    {
                        MainForm form;
                        try { form = new MainForm(inTray); }
                        catch (Exception ex)
                        {
                            // The saved list is there but another program keeps it locked. Starting without it
                            // would replace it, so stop here.
                            if (!(ex is System.IO.IOException || ex is UnauthorizedAccessException)) throw;
                            Diag.ReportCrash("Opening the saved list", ex);
                            MessageBox.Show("Your saved list could not be opened. Another program may be using it. Nothing was changed; please try again in a moment.\n\n" + ex.Message,
                                DisplayTitle, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                            return;
                        }
                        RegisteredWaitHandle wait = ThreadPool.RegisterWaitForSingleObject(showEvent, delegate
                        {
                            try { if (!form.IsDisposed && form.IsHandleCreated) form.BeginInvoke(new Action(form.BringToFrontFromTray)); }
                            catch (Exception ex) { Diag.Swallow("Restoring the window", ex); }
                        }, null, Timeout.Infinite, false);
                        try { Application.Run(form); }
                        finally { wait.Unregister(null); }
                    }
                    finally
                    {
                        BrowserProcessManager.Shutdown();
                    }
                }
            }
        }
    }
}

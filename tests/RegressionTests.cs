using System;
using System.Collections.Generic;
using System.IO;
using System.Drawing;
using System.Reflection;
using System.Windows.Forms;
using System.Net;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
using System.Linq;
using SkinClubGiveawayDesktop;

static class RegressionTests
{
    sealed class RedirectHandler : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) {
                RequestMessage = new HttpRequestMessage(HttpMethod.Get, "https://alpha.club/"),
                Content = new StringContent("homepage") });
        }
    }
    sealed class FixedPageHandler : HttpMessageHandler
    {
        readonly string body;
        public FixedPageHandler(string body) { this.body = body; }
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { RequestMessage = request, Content = new StringContent(body) });
        }
    }
    // Fails the first N requests (by throwing, or with a status code), then serves the page.
    sealed class FlakyHandler : HttpMessageHandler
    {
        readonly string body;
        readonly HttpStatusCode? failureStatus;
        int failuresLeft;
        public int Calls;
        public FlakyHandler(int failures, HttpStatusCode? failureStatus, string body) { failuresLeft = failures; this.failureStatus = failureStatus; this.body = body; }
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            Interlocked.Increment(ref Calls);
            if (failuresLeft > 0)
            {
                failuresLeft--;
                if (failureStatus.HasValue) return Task.FromResult(new HttpResponseMessage(failureStatus.Value) { RequestMessage = request });
                throw new HttpRequestException("simulated connection reset");
            }
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { RequestMessage = request, Content = new StringContent(body) });
        }
    }
    static int checks;
    static void Check(bool value, string message)
    {
        if (!value) throw new Exception(message);
        checks++;
        Console.WriteLine("PASS " + message);
    }
    // Layout checks only mean something when the screen can hold the app's minimum window;
    // on a smaller screen (a 1024x768 build server) Windows shrinks the window, and lowers its MinimumSize with it,
    // so the window is compared with the app's designed minimum (MainForm: 1290x720) and the check is skipped with a note.
    static readonly Size DesignedMinimum = new Size(1290, 720);
    static void CheckLayout(Form form, bool value, string message)
    {
        if (form.Width < DesignedMinimum.Width || form.Height < DesignedMinimum.Height)
        {
            Size screen = Screen.FromControl(form).Bounds.Size;
            Console.WriteLine("SKIP " + message + " (window shrunk to " + form.Width + "x" + form.Height + " on a " + screen.Width + "x" + screen.Height +
                " screen; it needs " + DesignedMinimum.Width + "x" + DesignedMinimum.Height + ")");
            return;
        }
        Check(value, message);
    }
    static object Field(object target, string name)
    { return target.GetType().GetField(name, BindingFlags.NonPublic | BindingFlags.Instance).GetValue(target); }
    static object Call(object target, string name, params object[] args)
    { return target.GetType().GetMethod(name, BindingFlags.NonPublic | BindingFlags.Instance).Invoke(target, args); }
    // No two controls may overlap, none may leave the window, and wrapped text must fit its label.
    static void CheckDialogLayout(Form form, string name)
    {
        using (form)
        {
            form.StartPosition = FormStartPosition.Manual;
            form.Location = new Point(-3000, -3000);
            form.Show();
            Application.DoEvents();
            System.Collections.Generic.List<Control> controls = form.Controls.Cast<Control>().Where(c => c.Visible).ToList();
            string problem = null;
            for (int i = 0; i < controls.Count && problem == null; i++)
            {
                Control a = controls[i];
                if (!form.ClientRectangle.Contains(a.Bounds)) problem = Describe(a) + " leaves the window";
                for (int j = i + 1; j < controls.Count && problem == null; j++)
                    if (a.Bounds.IntersectsWith(controls[j].Bounds)) problem = Describe(a) + " overlaps " + Describe(controls[j]);
                Label label = a as Label;
                if (problem == null && label != null && !label.AutoSize &&
                    TextRenderer.MeasureText(label.Text, label.Font, new Size(label.Width, 0), TextFormatFlags.WordBreak).Height > label.Height)
                    problem = Describe(a) + " is cut off";
            }
            Check(problem == null, name + " has no overlapping, clipped or off-screen controls" + (problem == null ? "" : ": " + problem));
            form.Close();
        }
    }
    static string Describe(Control c) { return c.GetType().Name + " '" + (c.Text.Length > 30 ? c.Text.Substring(0, 30) : c.Text) + "'"; }

    // A crash or power cut can leave data.json or settings.json cut short or full of zeros.
    static void CheckDamagedFiles(string folder)
    {
        string file = DataStore.DataFile, bak = file + ".bak";
        AppData mine = new AppData();
        for (int n = 1; n <= 6; n++)
            mine.Items.Add(new GiveawayItem { Creator = "Mine" + n, Url = "https://mine" + n + ".club/010926/", Status = "ended", MinimumDeposit = "10$", Joined = n == 1, WonPrize = n == 2 ? "AK-47" : null });
        foreach (string damage in new[] { "zeros", "half", "missing" })
        {
            File.Delete(file);
            File.Delete(bak);
            DataStore.Save(mine);
            DataStore.Save(mine);
            byte[] good = File.ReadAllBytes(file);
            if (damage == "zeros") File.WriteAllBytes(file, new byte[good.Length]);
            else if (damage == "half") File.WriteAllBytes(file, good.Take(good.Length / 2).ToArray());
            else File.Delete(file);
            AppData back = DataStore.Load();
            Check(back.Items.Count == 6 && back.Items[0].Joined && back.Items[1].WonPrize == "AK-47" && DataStore.RestoreNote != null,
                "A " + damage + " data file is restored from the backup with joined and won entries");
            Check(File.ReadAllBytes(bak).SequenceEqual(good) && File.ReadAllBytes(file).SequenceEqual(good), "The good backup is still there afterwards (" + damage + ")");
            Check(DataStore.Load().Items.Count == 6 && DataStore.RestoreNote == null, "The next start reads the restored list normally (" + damage + ")");
        }
        // The file is damaged while the app runs: the next save must not turn the damaged file into the backup.
        byte[] whole = File.ReadAllBytes(bak);
        File.WriteAllBytes(file, new byte[whole.Length]);
        DataStore.Save(mine);
        Check(File.ReadAllBytes(bak).SequenceEqual(whole) && File.ReadAllBytes(file).SequenceEqual(whole), "Saving over a damaged file keeps the good backup");
        // Both damaged: the newest copy made before a sync is used.
        string copies = Path.Combine(folder, "backups");
        Directory.CreateDirectory(copies);
        File.WriteAllBytes(Path.Combine(copies, "data.json.sync-20261201-000000.bak"), whole);
        File.WriteAllBytes(file, new byte[50]);
        File.WriteAllBytes(bak, new byte[50]);
        Check(DataStore.Load().Items.Count == 6, "With the backup damaged too, the copy made before a sync is restored");
        // Locked by another program is not damaged.
        using (new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.None))
        {
            bool refused = false;
            try { DataStore.Load(); } catch (IOException) { refused = true; }
            Check(refused, "A data file locked by another program is never replaced");
        }
        Check(DataStore.Load().Items.Count == 6, "The list is read again once the file is free");

        PropertyInfo currentSettings = typeof(AppSettings).GetProperty("Current");
        FieldInfo loadedSettings = typeof(AppSettings).GetField("current", BindingFlags.NonPublic | BindingFlags.Static);
        AppSettings mySettings = new AppSettings { SteamIdentity = "https://steamcommunity.com/profiles/76561190000000042", RefreshMinutes = 25 };
        mySettings.Save();
        mySettings.Save();
        File.WriteAllBytes(AppSettings.SettingsFile, new byte[300]);
        loadedSettings.SetValue(null, null);
        AppSettings read = AppSettings.Current;
        Check(read.RefreshMinutes == 25 && read.SteamIdentity.EndsWith("0042"), "Damaged settings are restored from their backup, Steam profile included");
        File.Delete(AppSettings.SettingsFile);
        File.Delete(AppSettings.SettingsFile + ".bak");
        foreach (string kept in Directory.GetFiles(folder, "settings.json.corrupt-*")) File.Delete(kept);
        AppSettings.Current = new AppSettings();

        string log = Path.Combine(folder, "logs", "activity.log");
        ActivityLog.StartFile(log);
        ActivityLog.Write("ERROR", "kept for later");
        ActivityLog.Write("CHECK", "https://probe.club/030127/");
        ActivityLog.Write("RESULT", "https://probe.club/030127/ \u2014 unknown");
        ActivityLog.Write("RESULT", "https://real.club/030127/ \u2014 active");
        ActivityLog.SaveFile();
        string saved = File.ReadAllText(log);
        Check(saved.Contains("kept for later") && saved.Contains("real.club") && !saved.Contains("probe.club"), "The activity log is saved to a file, without links that do not exist");
        typeof(ActivityLog).GetField("logFile", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null, null);
    }

    // Opening a tab with wider columns must not show the table's bottom scroll bar, not even for a moment.
    static void CheckTableScrollBars()
    {
        AppData many = new AppData();
        for (int n = 0; n < 30; n++)
        {
            many.Items.Add(new GiveawayItem { Creator = "C" + n, Url = "https://c" + n + ".club/011226/", Status = n < 15 ? "active" : "ended", WonPrize = n > 25 ? "AK-47" : null });
            many.Quizzes.Add(new GiveawayItem { Creator = "Quiz " + n, Url = "https://community.skin.club/en/quizzes/q" + n, Status = "active", PrizePool = "Knife" });
        }
        using (MainForm form = new MainForm(many, false))
        {
            form.Size = form.MinimumSize;
            form.Show();
            Application.DoEvents();
            DataGridView grid = (DataGridView)Field(form, "grid");
            string flashed = "", tab = "";
            grid.Controls.OfType<HScrollBar>().First().VisibleChanged += delegate(object bar, EventArgs e) { if (((Control)bar).Visible) flashed += tab + " "; };
            string[] tabs = { "active", "quizzes", "joined", "quizzes", "history", "quizzes", "won", "quizzes", "active", "won", "joined", "won", "history", "won", "active" };
            foreach (string next in tabs)
            {
                tab = next;
                ((Button)Field(form, next + "Button")).PerformClick();
                Application.DoEvents();
            }
            Check(flashed == "", "The table's bottom scroll bar does not flash when the tab changes" + (flashed == "" ? "" : ": " + flashed));
            ((Button)Field(form, "quizzesButton")).PerformClick();
            Application.DoEvents();
            VScrollBar side = grid.Controls.OfType<VScrollBar>().First();
            using (Bitmap picture = new Bitmap(form.Width, form.Height))
            {
                form.DrawToBitmap(picture, new Rectangle(Point.Empty, form.Size));
                Point corner = form.PointToClient(side.PointToScreen(new Point(3, side.Height * 3 / 4)));
                Point frame = form.PointToScreen(Point.Empty);
                Color colour = picture.GetPixel(corner.X + frame.X - form.Left, corner.Y + frame.Y - form.Top);
                Check(side.Visible && colour.GetBrightness() < 0.3f, "The table's side scroll bar is dark (" + colour.Name + ")");
            }
        }
    }

    // Answers every link with the winners page saved for it.
    sealed class WinnersHandler : HttpMessageHandler
    {
        public readonly Dictionary<string, string> Pages = new Dictionary<string, string>();
        public int Asked;
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            Interlocked.Increment(ref Asked);
            return Task.FromResult(new HttpResponseMessage(System.Net.HttpStatusCode.OK) { RequestMessage = request, Content = new StringContent(Pages[request.RequestUri.Host], System.Text.Encoding.UTF8, "text/html") });
        }
    }

    static string WonRow(string id, string type, string name)
    {
        return "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">4</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/" + id + "\"><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div>" +
            "<div class=\"club-table__cell\"><div class=\"club-skin-in-table\"><img src=\"/a.webp\"></div><div class=\"club-text-14-medium club-dotted-1\">" + type + "</div><div class=\"club-text-14-600 club-dotted-1\">" + name + "</div></div><div class=\"club-table__cell\"></div></div>";
    }

    static string PrizeCard(string type, string name, string condition)
    {
        return "<li><p class=\"club-h4-title\">" + type + "</p> <h3 class=\"club-h4-title\"><span class=\"club-dotted-2\">" + name + "</span></h3> " +
            (condition == null ? "" : "<p class=\"club-text-16-caps-xbold club-hidden-sm\">" + condition + "</p>") + "</li>";
    }

    // The winners table names the skin only; its condition is in the page's prize list.
    static void CheckSkinConditions()
    {
        const string me = "76561190000000042", other = "76561190000000077";
        string page = WonRow(me, "M4A1-S", "Glitched Paint") + WonRow(other, "AK-47", "Redline") + WonRow(other, "★ Talon Knife", "Doppler (Factory New) Phase 2") + WonRow(other, "Glock-18", "Neo-Noir") +
            "<ul>" + PrizeCard("M4A1-S", "Glitched Paint", "Minimal Wear") + PrizeCard("AK-47", "Redline", "Field-Tested") + PrizeCard("AK-47", "Redline", "Well-Worn") + PrizeCard("★ Talon Knife", "Doppler (Factory New) Phase 2", "Factory New") + "</ul>";
        Check(string.Join("; ", Scanner.ParseWinners(page).Select(w => w.Prize)) == "M4A1-S | Glitched Paint (Minimal Wear); AK-47 | Redline; ★ Talon Knife | Doppler (Factory New) Phase 2; Glock-18 | Neo-Noir",
            "Wins: the skin's condition is read from the prize list, and never guessed between two");
        DateTime now = new DateTime(2026, 12, 29, 12, 0, 0, DateTimeKind.Utc);
        Func<string, string, bool> missing = (prize, read) => Scanner.ConditionMissing(new GiveawayItem { WonPrize = prize, ResultsCheckedAt = read }, now);
        Check(missing("AK-47 | Redline", "2026-12-24T15:06:07.4888242Z") && !missing("AK-47 | Redline", "2026-12-29T02:00:00Z") && !missing("AK-47 | Redline (Field-Tested)", "2026-12-24T00:00:00Z") &&
              !missing("500 free coins", "2026-12-24T00:00:00Z") && !missing("", "2026-12-24T00:00:00Z") && missing("AK-47 | Redline (Field-Tested); AWP | Fade", "2026-12-24T00:00:00Z"),
            "Wins: only a skin saved without its condition is looked up again, once a day");

        Func<string, string, string, GiveawayItem> win = (url, prize, ended) => new GiveawayItem { Creator = "Someone", Url = "https://" + url + "/", Status = "ended", WonPrize = prize, HistorySince = ended };
        GiveawayItem october = win("a.club/011026", "AWP | Fade (Factory New)", "2026-10-31T00:00:00Z"), december = win("b.club/011126", "M4A1-S | Glitched Paint (Minimal Wear); AK-47 | Redline (Field-Tested)", "2026-12-01T00:00:00Z"),
            sameDay = win("c.club/011226", "Glock-18 | Neo-Noir (Well-Worn)", "2026-12-01T00:00:00Z");
        Check(GiveawayInfo.LatestPrize(new[] { october }) == "AWP | Fade (Factory New)" && GiveawayInfo.LatestPrize(new[] { october, december }) == "M4A1-S | Glitched Paint (Minimal Wear)" &&
              GiveawayInfo.LatestPrize(new[] { december, october }) == "M4A1-S | Glitched Paint (Minimal Wear)" && GiveawayInfo.LatestPrize(new[] { december, sameDay, october }) == "Glock-18 | Neo-Noir (Well-Worn)",
            "Win notification: shows the latest prize won, without the creator");

        FieldInfo client = typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static);
        object before = client.GetValue(null);
        AppSettings settings = AppSettings.Current;
        try
        {
            WinnersHandler web = new WinnersHandler();
            web.Pages["mine.club"] = page;
            web.Pages["gone.club"] = WonRow(other, "AWP", "Fade") + PrizeCard("AWP", "Fade", "Factory New");
            client.SetValue(null, new HttpClient(web));
            AppSettings.Current = new AppSettings { SteamIdentity = me };
            Func<string, string, GiveawayItem> won = (host, prize) => new GiveawayItem { Creator = host, Url = "https://" + host + "/011026/", Status = "ended", WonPrize = prize, ResultsCheckedAt = "2026-01-01T00:00:00Z", WinIdentity = Scanner.IdentityWithLearnedId("id:" + me, null) };
            AppData d = new AppData();
            d.Items.Add(won("mine.club", "M4A1-S | Glitched Paint"));
            d.Items.Add(won("gone.club", "AWP | Fade"));
            d.Items.Add(won("other.club", null));
            Task<int> check = Task.Run(() => Scanner.CheckWinsAsync(d));
            Check(check.GetAwaiter().GetResult() == 0 && d.Items[0].WonPrize == "M4A1-S | Glitched Paint (Minimal Wear)", "Wins: a prize saved without its condition gets it, and is not announced again");
            Check(d.Items[1].WonPrize == "AWP | Fade", "Wins: looking up the condition never removes a saved win");
            int asked = web.Asked;
            Task.Run(() => Scanner.CheckWinsAsync(d)).GetAwaiter().GetResult();
            Check(asked == 2 && web.Asked == 2, "Wins: only those pages are read, and not again the same day (" + asked + ", " + web.Asked + ")");
        }
        finally { client.SetValue(null, before); AppSettings.Current = settings; }
    }

    // A wide window shares its spare room between the Won tab's columns, with the copy buttons next to the text.
    static void CheckWonColumns()
    {
        AppData d = new AppData();
        d.Items.Add(new GiveawayItem { Creator = "Vitokng", Url = "https://vitokng.club/011026/", Status = "ended", Ticket = "150 / 200", WonPrize = "M4A1-S | Glitched Paint (Minimal Wear)" });
        d.Items.Add(new GiveawayItem { Creator = "Alpha", Url = "https://alpha.club/010926/", Status = "active" });
        using (MainForm form = new MainForm(d, false))
        {
            form.Show();
            form.Size = new Size(1920, 1040);
            Application.DoEvents();
            DataGridView grid = (DataGridView)Field(form, "grid");
            string flashed = "";
            grid.Controls.OfType<HScrollBar>().First().VisibleChanged += delegate(object bar, EventArgs e) { if (((Control)bar).Visible) flashed += form.Width + " "; };
            ((Button)Field(form, "wonButton")).PerformClick();
            Application.DoEvents();
            Func<string, int> width = name => grid.Columns[name].Width;
            int all = grid.Columns.Cast<DataGridViewColumn>().Where(c => c.Visible).Sum(c => c.Width);
            Check(grid.Width > 1700 && width("Link") < all * 0.3 && width("PrizePool") < all * 0.4 && width("Link") > 200 && all <= grid.ClientSize.Width,
                "Won tab: a wide window has no big gap after the links (" + string.Join(", ", grid.Columns.Cast<DataGridViewColumn>().Where(c => c.Visible).Select(c => c.Name + " " + c.Width)) + ")");
            MethodInfo copy = typeof(MainForm).GetMethod("CopyButtonRect", BindingFlags.NonPublic | BindingFlags.Instance);
            Rectangle cell = grid.GetCellDisplayRectangle(grid.Columns["Link"].Index, 0, false);
            Rectangle button = (Rectangle)copy.Invoke(form, new object[] { cell, "Link" });
            int text = 0;
            using (Font font = new Font("Segoe UI", 10F)) text = TextRenderer.MeasureText("vitokng.club/011026", font, new Size(4000, 60), TextFormatFlags.NoPadding).Width;
            Check(cell.Contains(button) && button.Left >= cell.Left + 16 + text && button.Left < cell.Left + 16 + text + 60, "Won tab: the copy button is right after the link");
            foreach (int w in new[] { 1500, form.MinimumSize.Width, 1920, form.MinimumSize.Width, 1300 }) { form.Width = w; Application.DoEvents(); }
            Check(flashed == "", "Won tab: no bottom scroll bar while the window changes size" + (flashed == "" ? "" : ": " + flashed));
            ((Button)Field(form, "activeButton")).PerformClick();
            Application.DoEvents();
            Check(width("Creator") == 180 && width("PrizePool") == 116 && width("Ticket") == 128 && width("Deadline") == 128 && flashed == "", "Leaving the Won tab gives the other tabs their own column widths");
        }
    }

    // Started by Windows: only the tray icon shows, everything works, and the window opens when asked for.
    static void CheckStartWithWindows()
    {
        const string testKey = @"Software\SkinClubGWFinder-tests";
        string realKey = Autostart.RunKey;
        Autostart.RunKey = testKey;
        try
        {
            Func<string> saved = () => { using (Microsoft.Win32.RegistryKey k = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(testKey)) return k == null ? null : (string)k.GetValue("SkinClubGWFinder"); };
            Autostart.Apply(true, @"C:\My Apps\SkinClubGWFinder.exe");
            string first = saved();
            Autostart.Apply(true, @"D:\Moved\SkinClubGWFinder.exe");
            string moved = saved();
            Autostart.Apply(false, @"D:\Moved\SkinClubGWFinder.exe");
            Autostart.Apply(false, @"D:\Moved\SkinClubGWFinder.exe");
            Check(first == "\"C:\\My Apps\\SkinClubGWFinder.exe\" --tray" && moved == "\"D:\\Moved\\SkinClubGWFinder.exe\" --tray" && saved() == null, "Start with Windows is added, follows a moved app and is removed again");
        }
        finally { Autostart.RunKey = realKey; Microsoft.Win32.Registry.CurrentUser.DeleteSubKeyTree(testKey, false); }
        Check(!new AppSettings().StartWithWindows, "Start with Windows is off until you turn it on");

        MainForm form = new MainForm(new AppData(), false, true);
        int shown = 0;
        form.Shown += delegate { shown++; };
        form.Visible = true; // what Application.Run does
        Application.DoEvents();
        bool hidden = !form.Visible && form.IsHandleCreated && shown == 0;
        bool reached = false;
        form.BeginInvoke(new Action(delegate { reached = true; }));
        Application.DoEvents();
        form.BringToFrontFromTray();
        Application.DoEvents();
        Check(hidden && reached && form.Visible && shown == 1, "A start in the tray shows no window until it is opened");
        form.Dispose();

        MainForm unopened = new MainForm(new AppData(), false, true);
        unopened.Visible = true;
        Application.DoEvents();
        Call(unopened, "ExitApp");
        Application.DoEvents();
        Check(unopened.IsDisposed, "Exit works when the window was never opened");
    }

    // Counts requests per site. Creator links do not exist; YouTube and Bing refuse.
    sealed class RefusingWebHandler : HttpMessageHandler
    {
        public readonly System.Collections.Concurrent.ConcurrentDictionary<string, int> Asked = new System.Collections.Concurrent.ConcurrentDictionary<string, int>();
        public int Of(string host) { int n; return Asked.TryGetValue(host, out n) ? n : 0; }
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken token)
        {
            string host = request.RequestUri.Host;
            Asked.AddOrUpdate(host, 1, delegate(string k, int n) { return n + 1; });
            bool refuses = host.EndsWith("youtube.com") || host.EndsWith("bing.com");
            return Task.FromResult(new HttpResponseMessage(refuses ? System.Net.HttpStatusCode.Forbidden : System.Net.HttpStatusCode.NotFound) { RequestMessage = request, Content = new StringContent("") });
        }
    }

    static void CheckWebSearchSchedule()
    {
        DateTime now = new DateTime(2026, 12, 29, 12, 0, 0, DateTimeKind.Utc);
        Check(Scanner.WebSearchDue(null, now) && Scanner.WebSearchDue("2026-12-28T11:00:00Z", now) && !Scanner.WebSearchDue("2026-12-28T13:00:00Z", now) && Scanner.WebSearchDue("2027-02-01T00:00:00Z", now),
            "The automatic Deep Search includes the web search once a day");
        FieldInfo client = typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static);
        object before = client.GetValue(null);
        try
        {
            RefusingWebHandler light = new RefusingWebHandler();
            client.SetValue(null, new HttpClient(light));
            AppData d = new AppData { LastWebSearch = "2026-12-29T01:00:00Z" };
            Task.Run(() => Scanner.DeepScanAsync(d, false)).GetAwaiter().GetResult();
            Check(light.Of("www.youtube.com") == 0 && light.Of("www.bing.com") == 0 && light.Of("t.me") == 2 && light.Of("mojoonpc.club") == 12 && d.LastWebSearch == "2026-12-29T01:00:00Z" && d.LastDeepScan != null,
                "The hourly Deep Search reads creator sites and Telegram only");
            RefusingWebHandler full = new RefusingWebHandler();
            client.SetValue(null, new HttpClient(full));
            Task.Run(() => Scanner.DeepScanAsync(d)).GetAwaiter().GetResult();
            int tube = full.Of("www.youtube.com"), bing = full.Of("www.bing.com");
            Check(tube >= 5 && tube <= 12 && bing >= 5 && bing <= 16 && d.LastWebSearch == d.LastDeepScan, "A web search that is refused stops early (" + tube + " and " + bing + " requests)");
        }
        finally { client.SetValue(null, before); }
    }

    [STAThread]
    static void Main()
    {
        string folder = Path.Combine(Path.GetTempPath(), "SkinClub-tests-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(folder);
        // Framework test process only: never read or write the user's saved data.
        typeof(DataStore).GetField("DataDir").SetValue(null, folder);
        typeof(DataStore).GetField("DataFile").SetValue(null, Path.Combine(folder, "data.json"));
        AppSettings.Current = new AppSettings();
        AppData data = new AppData();
        data.Items.Add(new GiveawayItem { Creator = "Alpha", Url = "https://alpha.club/010926/", Status = "active", Ticket = "12 / 100", MinimumDeposit = "$10" });
        data.Items.Add(new GiveawayItem { Creator = "Beta", Url = "https://beta.club/010926/", Status = "active", Ticket = "2 / 100", MinimumDeposit = "$2" });
        data.Items.Add(new GiveawayItem { Creator = "Old", Url = "https://old.club/010926/", Status = "ended", Joined = true, HistorySince = DateTime.UtcNow.AddYears(-1).ToString("o") });
        DataStore.Save(data);
        DataStore.Save(data);
        Check(File.Exists(DataStore.DataFile + ".bak"), "Atomic save keeps a backup");
        Check(DataStore.Load().Items.Count == 3, "Saved items and old joined items survive reload");
        Check(DataStore.Load().Items.First(i => i.Creator == "Alpha").MinimumDeposit == "10$", "Saved deposits like $10 are shown as 10$ after loading");
        File.WriteAllText(DataStore.DataFile, "{\"Items\":[null,{\"Url\":null},{\"Url\":\"https://alpha.club/010926/\",\"Status\":\"active\"}]}");
        Check(DataStore.Load().Items.Count == 1, "Invalid saved entries are removed safely");
        File.WriteAllText(DataStore.DataFile, "broken json");
        DataStore.Load();
        Check(Directory.GetFiles(folder, "*.corrupt-*").Length == 1, "Unreadable data is preserved for recovery");
        CheckDamagedFiles(folder);
        AppData history = new AppData();
        DateTime historyStart = DateTime.UtcNow.AddYears(-1);
        for (int n = 0; n < 35; n++)
            history.Items.Add(new GiveawayItem { Url = "https://history.club/" + n, Status = "ended", HistorySince = historyStart.AddDays(n).ToString("o") });
        history.Items.Add(new GiveawayItem { Url = "https://legacy.club/", Status = "ended", LastChecked = historyStart.AddDays(36).ToString("o") });
        history.Items.Add(data.Items[0]);
        history.Items.Add(data.Items[2]);
        DataStore.Save(history);
        Check(history.Items.Count == 38, "Saving never removes history, active or joined entries");
        Check(DataStore.Load().Items.Count == 38, "Every history entry is still there after reload");
        history.Items.Add(new GiveawayItem { Url = "https://newest.club/", Status = "ended", HistorySince = DateTime.UtcNow.ToString("o") });
        File.WriteAllText(DataStore.DataFile, new System.Web.Script.Serialization.JavaScriptSerializer().Serialize(history));
        Check(DataStore.Load().Items.Count == 39 && File.ReadAllText(DataStore.DataFile).Contains("https://history.club/0\""), "Loading a large history keeps every entry");
        AppSettings tuned = new AppSettings { RefreshMinutes = 0, HistoryLimit = 100000, HttpTimeoutSeconds = -5 };
        AppSettings.Current = tuned;
        Check(tuned.RefreshMinutes == 1 && tuned.HistoryLimit == 500 && tuned.HttpTimeoutSeconds == 3, "Settings values are clamped to safe ranges");
        tuned.HistoryLimit = 44;
        tuned.Save();
        Check(File.ReadAllText(AppSettings.SettingsFile).Contains("\"RefreshMinutes\": 1"), "Settings are saved as readable JSON");
        typeof(AppSettings).GetField("current", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null, null);
        Check(AppSettings.Current.HistoryLimit == 44, "Saved settings load back");
        // A settings.json written by an older version still has BrowserPath and ExtraCreators.
        File.WriteAllText(AppSettings.SettingsFile, "{\"RefreshMinutes\": 7, \"BrowserPath\": \"C:\\\\x\\\\chrome.exe\", \"ExtraCreators\": {\"Someone\": \"someone.club\"}}");
        typeof(AppSettings).GetField("current", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null, null);
        Check(AppSettings.Current.RefreshMinutes == 7, "An older settings.json with removed options still loads");
        File.WriteAllText(AppSettings.SettingsFile, "{ not json");
        typeof(AppSettings).GetField("current", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null, null);
        Check(AppSettings.Current.HistoryLimit == 30, "Broken settings.json falls back to defaults");
        AppSettings.Current = new AppSettings();

        HttpResponseMessage big = new HttpResponseMessage(HttpStatusCode.OK) { Content = new StringContent(new string('x', 3 * 1024 * 1024)) };
        string capped = ((Task<string>)typeof(Scanner).GetMethod("ReadBodyCappedAsync", BindingFlags.NonPublic | BindingFlags.Static).Invoke(null, new object[] { big, 1024 * 1024 })).GetAwaiter().GetResult();
        Check(capped.Length == 1024 * 1024, "Downloaded page bodies are capped in memory");

        Check(GiveawayInfo.IsEntryCodeFor("LP-KRYOZ-010926", "https://kryoz.club/010926/") &&
              !GiveawayInfo.IsEntryCodeFor("LP-XTVFAGX7QP9W", "https://kryoz.club/010926/") &&
              !GiveawayInfo.IsEntryCodeFor("-", "https://kryoz.club/010926/"), "A dated code is an entry code; an undated one is not");
        // Real pages whose code date differs from the link date (November 2026).
        Check(GiveawayInfo.IsEntryCodeFor("LP-JOISPOI24-011126", "https://joispoi.club/021126/") &&
              GiveawayInfo.IsEntryCodeFor("LP-ASYLUM-011226", "https://theasylum.club/011126/"), "An entry code dated differently from its link is still accepted");
        ParseResult otherDate = Scanner.ParsePage("<html><body><p>PASO 2 Recarga tu saldo desde $5 con el código promocional LP-ASYLUM-011226 <a href=\"https://skin.club/en?utm_promo=LP-ASYLUM-011226\">USAR</a> <a href=\"https://skin.club/en?utm_promo=LP-79RGPHDSZ44S\">x</a></p><div>Tickets restantes: 750 / 750</div></body></html>");
        Check(GiveawayInfo.EntryCodeOrDash(otherDate.PromoCode, "https://theasylum.club/011126/") == "LP-ASYLUM-011226" && otherDate.MinimumDeposit == "5$",
            "Code and deposit are read from a page whose code date differs from its link");

        AppData codes = new AppData();
        codes.Items.Add(new GiveawayItem { Creator = "Kryoz", Url = "https://kryoz.club/010926/", Status = "ended", PromoCode = "LP-KRYOZ-010926", MinimumDeposit = "$10" });
        codes.Items.Add(new GiveawayItem { Creator = "Kryoz", Url = "https://kryoz.club/010826/", Status = "ended", PromoCode = "LP-XTVFAGX7QP9W", MinimumDeposit = "$5" });
        codes.Items.Add(new GiveawayItem { Creator = "Yumi", Url = "https://tooyumi.club/010826/", Status = "ended", PromoCode = "LP-ABCDEF123456", MinimumDeposit = "-" });
        codes.Items.Add(new GiveawayItem { Creator = "Kryoz", Url = "https://kryoz.club/020926/", Status = "ended", PromoCode = "LP-KRYOZ-010826", MinimumDeposit = "$3" });
        Check(GiveawayInfo.RepairEntryCodes(codes), "Bad entry codes are detected on load");
        Check(codes.Items[1].PromoCode == "LP-KRYOZ-010826" && codes.Items[1].MinimumDeposit == "$5", "A discount code left by an ended page is rebuilt from the creator's code pattern, keeping the deposit");
        Check(codes.Items[2].PromoCode == "-", "A bad code with no known pattern is cleared instead of guessed");
        Check(codes.Items[3].PromoCode == "LP-KRYOZ-010826" && codes.Items[3].MinimumDeposit == "$3", "A dated code that differs from the link date is kept, with its deposit");
        Check(codes.Items[0].PromoCode == "LP-KRYOZ-010926" && codes.Items[0].MinimumDeposit == "$10", "A correct saved code and deposit are left alone");

        AppData latest = new AppData();
        latest.Items.Add(new GiveawayItem { Creator = "Jon", Url = "https://jonsandman.club/010926/", Status = "ended", HistorySince = DateTime.UtcNow.ToString("o") });
        latest.Items.Add(new GiveawayItem { Creator = "Jon", Url = "https://jonsandman.club/020926/", Status = "ended", HistorySince = DateTime.UtcNow.AddDays(-5).ToString("o") });
        latest.Items.Add(new GiveawayItem { Creator = "Jon", Url = "https://jonsandman.club/010826/", Status = "ended", HistorySince = DateTime.UtcNow.AddDays(-9).ToString("o") });
        latest.Items.Add(new GiveawayItem { Creator = "Blarg", Url = "https://blarg.club/010826/", Status = "ended" });
        System.Collections.Generic.List<GiveawayItem> newest = GiveawayInfo.LatestPerCreator(latest.Items);
        Check(newest.Count == 2 && newest.Any(i => i.Url == "https://jonsandman.club/020926/"), "Latest per creator picks the newest dated link, not the newest saved");

        AppData pruned = new AppData();
        pruned.Items.Add(new GiveawayItem { Creator = "Old", Url = "https://oldcreator.club/010926/", Status = "ended", HistorySince = DateTime.UtcNow.AddYears(-1).ToString("o") });
        for (int n = 0; n < 40; n++)
            pruned.Items.Add(new GiveawayItem { Creator = "Busy", Url = "https://busy.club/01" + (n % 12 + 1).ToString("00") + "26/?n=" + n, Status = "ended", HistorySince = DateTime.UtcNow.AddMinutes(-n).ToString("o") });
        AppSettings.Current = new AppSettings { HistoryLimit = 5 };
        DataStore.Save(pruned);
        AppData reloaded = DataStore.Load();
        Check(pruned.Items.Count == 41 && reloaded.Items.Count == 41, "History keeps every ended giveaway: nothing is deleted on save or load");
        AppSettings.Current = new AppSettings();

        // The old-giveaway search goes back to a fixed month (December 2024): the 1st-3rd of every
        // month from this one back to it, newest first, and nothing older.
        System.Collections.Generic.List<string> archive = Scanner.ArchiveSlugs();
        DateTime thisMonth = new DateTime(DateTime.Now.Year, DateTime.Now.Month, 1);
        int months = (thisMonth.Year - 2024) * 12 + thisMonth.Month - 12 + 1;
        Check(Scanner.ArchiveStart == new DateTime(2024, 12, 1) && archive.Count == months * 3 && archive[0] == thisMonth.ToString("ddMMyy") &&
              archive.Contains("011224") && archive.Contains("031224") && !archive.Contains("011124"),
            "The old-giveaway search covers the 1st to 3rd of every month back to December 2024 and no further");
        System.Collections.Generic.Dictionary<string, string> started = new System.Collections.Generic.Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        System.Collections.Generic.List<Candidate> probes = Scanner.ArchiveCandidates(new[] {
            new Candidate("Mc", "https://mcnasty.club/011126/", "saved"), new Candidate("Mc", "https://www.mcnasty.club/011226/", "saved"),
            new Candidate("Done", "https://done.club/011126/", "saved"), new Candidate("Tg", "https://t.me/skinclubcs2", "telegram") },
            new System.Collections.Generic.List<string> { "done.club" }, started);
        Check(started.Count == 1 && probes.Count == archive.Count && probes.Any(c => c.Url == "https://mcnasty.club/" + thisMonth.AddMonths(-5).ToString("ddMMyy") + "/"),
            "Each creator site is searched for old giveaways once; sites already done are skipped");
        AppData pendingData = new AppData();
        pendingData.Items.Add(new GiveawayItem { Creator = "Mc", Url = "https://mcnasty.club/011126/", Status = "active" });
        pendingData.Items.Add(new GiveawayItem { Creator = "New", Url = "https://brandnewsite.club/011126/", Status = "active" });
        pendingData.ArchivedHosts.Add("mcnasty.club");
        System.Collections.Generic.Dictionary<string, string> pendingSites = Scanner.PendingArchiveSites(pendingData);
        Check(!pendingSites.ContainsKey("mcnasty.club") && pendingSites.ContainsKey("brandnewsite.club") && pendingSites.ContainsKey("thewindoh.club") && pendingSites.ContainsKey("nerdzito.club"),
            "Sites still to search for old giveaways: new and built-in sites, not ones already done");
        DateTime nowUtc = new DateTime(2026, 12, 11, 0, 0, 0, DateTimeKind.Utc);
        Check(GiveawayInfo.FirstSeenEnded("https://mcnasty.club/010726/", nowUtc) == new DateTime(2026, 8, 1, 0, 0, 0, DateTimeKind.Utc) &&
              GiveawayInfo.FirstSeenEnded("https://x.club/011226/", nowUtc) == nowUtc,
            "An old giveaway found already over is placed in History by its date, not as ended today");

        typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null,
            new HttpClient(new FixedPageHandler("<html><body>Tickets left: 0 / 500 <a href=\"https://skin.club/?promocode=LP-XTVFAGX7QP9W\">go</a></body></html>")));
        GiveawayItem endedPage = Scanner.ValidateAsync(new Candidate("Kryoz", "https://kryoz.club/010826/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(endedPage.Status == "ended" && endedPage.PromoCode == "-", "An ended page's unrelated code is not taken as the entry code");

        // "Time remaining: END" in other languages must still mean the giveaway is over, even with tickets left.
        foreach (string word in new string[] { "FIM", "FIN", "ENDED", "Encerrado", "Terminé", "Завершено" })
        {
            ParseResult over = Scanner.ParsePage("<html><body><div>Bilhetes restantes: 436 / 625</div><div>Tempo restante: " + word + "</div></body></html>");
            Check(over.Status == "ended" && over.Deadline == "Ended", "A page showing '" + word + "' as the time remaining is classified as ended");
        }
        ParseResult live = Scanner.ParsePage("<html><body><div>Bilhetes restantes: 436 / 625</div><div>Tempo restante: 12h 30m 5s</div></body></html>");
        Check(live.Status == "active", "A running countdown still means active");
        foreach (string word in new string[] { "BİTİŞ", "Bitiş", "النهاية" })
        {
            ParseResult over = Scanner.ParsePage("<html><body><div>Bilhetes restantes: 436 / 625</div><div>Tempo restante: " + word + "</div></body></html>");
            Check(over.Status == "ended", "The Turkish/Arabic ended word '" + word + "' means the giveaway is over");
        }

        // Current creator pages, in any language, carry their end date in the HTML (no browser needed).
        System.Globalization.CultureInfo inv = System.Globalization.CultureInfo.InvariantCulture;
        string soon = DateTime.Now.AddDays(5).ToString("dd.MM.yyyy", inv);
        string soonShown = DateTime.Now.AddDays(5).ToString("MMM d, yyyy", inv).ToUpperInvariant();
        string past = DateTime.Now.AddDays(-3).ToString("dd.MM.yyyy", inv);
        Func<string, string, string, string> page = delegate(string label, string body, string date)
        {
            return "<html><body><div>" + body + "</div><p>" + label + " <b class=\"giveaway-timecomplete\" data-giveaway-complete-date=\"" + date +
                "\" data-giveaway-complete-time=\"23:59\"></b></p><script>var t = { countdownEnd: \"END\" };</script></body></html>";
        };
        ParseResult arabic = Scanner.ParsePage(page("الوقت المتبقي حتى النهاية:", "التذاكر المتبقية: 974 / 1000", soon));
        Check(arabic.Status == "active" && arabic.Ticket == "974 / 1000" && arabic.Deadline == soonShown, "An Arabic page is read: tickets, deadline and active status");
        ParseResult turkish = Scanner.ParsePage(page("Bitişe kalan süre:", "ADIM 2 Bakiyenizi en az 5$ yükleyin ve LP-WTCN-011026 promosyon kodunu kullanın <a href=\"https://skin.club/en?utm_promo=LP-WTCN-011026\">KODU KULLAN</a>", soon));
        Check(turkish.Status == "active" && turkish.Deadline == soonShown, "A Turkish leaderboard page without tickets is active until its end date");
        Check(turkish.PromoCode == "LP-WTCN-011026" && turkish.MinimumDeposit == "5$", "A Turkish page's promocode and minimum deposit are read");
        ParseResult spanishOver = Scanner.ParsePage(page("Tiempo restante:", "Tickets restantes: 461 / 625", past));
        Check(spanishOver.Status == "ended" && spanishOver.Deadline == "Ended", "A page whose end date has passed is ended, even with tickets left");
        ParseResult otherLanguage = Scanner.ParsePage(page("Czas do końca:", "Pozostałe losy: 12 / 50", soon));
        Check(otherLanguage.Ticket == "12 / 50" && otherLanguage.Status == "active", "Tickets are read from a page in a language the app has no words for");
        string todayDeadline; bool todayEnded;
        Check(Scanner.TryCompleteDate("data-giveaway-complete-date=\"" + DateTime.Now.ToString("dd.MM.yyyy", inv) + "\"", DateTime.Now.Date, out todayDeadline, out todayEnded) && !todayEnded,
            "A giveaway ending today is still active today");

        // Prize pools are read from the page in any language and shown as USD with thousands grouped.
        Func<string, string, string> poolPage = delegate(string label, string amount)
        {
            return "<html><body><div class=\"prize\"><p class=\"red-label red-label_small\">" + label + "</p>\n  <p class=\"red-label\">" + amount + "</p></div><p>1st place: AK-47</p></body></html>";
        };
        Check(Scanner.PrizePoolFromHtml(poolPage("total prize pool", "$500")) == "500$" &&
              Scanner.PrizePoolFromHtml(poolPage("pool total de premios", "$1,000")) == "1,000$" &&
              Scanner.PrizePoolFromHtml(poolPage("toplam ödül havuzu", "$1,000")) == "1,000$" &&
              Scanner.PrizePoolFromHtml(poolPage("إجمالي قيمة الجوائز", "$2,000")) == "2,000$" &&
              Scanner.ParsePage(poolPage("total prize pool", "$3,000")).PrizePool == "3,000$",
            "Prize pool is read in English, Spanish, Turkish and Arabic");
        Check(Scanner.PrizePoolFromHtml("<html><body>Total prize pool: $750</body></html>") == "750$" &&
              Scanner.PrizePoolFromHtml("<html><body>Tickets left: 5 / 10</body></html>") == "-", "Prize pool falls back to the page text, and is blank when absent");
        decimal thousand, cents;
        Check(Scanner.TryUsdValue("1,000$", out thousand) && thousand == 1000m && Scanner.TryUsdValue("7.50$", out cents) && cents == 7.5m &&
              !Scanner.TryUsdValue("-", out cents), "Amounts like 1,000$ are read back as numbers for sorting");

        // Quizzes are read from the community quizzes page: one card per quiz.
        DateTime quizNow = new DateTime(2026, 11, 12, 10, 0, 0, DateTimeKind.Utc);
        Func<string, string, string, string, string> quizCard = delegate(string slug, string quizTitle, string peopleCount, string timeCell)
        {
            return "<div class=\"club-col-4\"><article class=\"club-gap-y-2xl\"><header><figure><a class=\"club-hover-connect\" href=\"https://community.skin.club/en/quizzes/" + slug + "\"><picture></picture>" +
                "<div class=\"club-giveaway-ticket-info club-giveaway-ticket-info--" + (timeCell.StartsWith("data") ? "open" : "closed") + " club-eq-height-by-row\"><div class=\"club-giveaway-ticket-info__col\"><div class=\"club-text-14-medium\">People</div> <div class=\"club-text-14-extra\">" + peopleCount + "</div></div>" +
                "<div class=\"club-giveaway-ticket-info__col\"><div class=\"club-text-14-medium\">time</div> <div class=\"club-text-14-extra club-countdown-ticket\"" + (timeCell.StartsWith("data") ? " " + timeCell + "></div>" : ">end</div>") + "</div></div></a></figure></header>" +
                "<ul class=\"club-tag-list\"><li><a class=\"club-tag club-tag--status-live\" href=\"https://community.skin.club/en/quizzes/" + slug + "\">live</a></li><li><a class=\"club-tag\" href=\"https://community.skin.club/en/quizzes\">Quizzes</a></li><li><div class=\"club-tag club-tag--date\">Nov 05</div></li></ul>" +
                // The site wraps the title in <h2> on some cards and in a <div> on others.
                (slug.StartsWith("road") ? "<div class=\"club-h5-title-mod-xs\"> <a class=\"club-link-primary\" href=\"https://community.skin.club/en/quizzes/" + slug + "\">" + quizTitle + "</a> </div>"
                    : "<h2 class=\"club-h5\"> <a class=\"club-hover-connect\" href=\"https://community.skin.club/en/quizzes/" + slug + "\">" + quizTitle + "</a> </h2>") + "</article></div>";
        };
        string quizPage = "<html><body><a href=\"https://community.skin.club/en/quizzes/road-to-singapore-major\">Quiz</a><main>" +
            quizCard("road-to-singapore-major", "Road to Singapore Major Quiz", "126", "data-countdown-ticket=\"2026-12-13T23:59:00Z\"") +
            quizCard("gamerlegion-prove-youre-a-fan", "GamerLegion: Prove You&#8217;re a Fan", "1,492", "data-countdown-ticket=\"2026-11-11T23:59:00Z\"") +
            quizCard("are-you-a-true-shox-fan", "Are You a True SHOX Fan?", "810", "end") +
            "<a href=\"https://community.skin.club/en/quizzes/page/2\">2</a></main></body></html>";
        List<GiveawayItem> parsedQuizzes = Scanner.ParseQuizList(quizPage, quizNow);
        Check(parsedQuizzes.Count == 3 && parsedQuizzes[0].Creator == "Road to Singapore Major Quiz" &&
              parsedQuizzes[0].Url == "https://community.skin.club/en/quizzes/road-to-singapore-major" && parsedQuizzes[0].Ticket == "126" &&
              parsedQuizzes[0].Status == "active" && parsedQuizzes[0].Deadline.StartsWith("DEC 1") && parsedQuizzes[0].Deadline.EndsWith("2026"),
            "A live quiz is read with its link, title, participants and end date");
        Check(parsedQuizzes[1].Status == "ended" && parsedQuizzes[1].Deadline == "Ended" && parsedQuizzes[1].Ticket == "1492" && parsedQuizzes[1].Creator.Contains("You’re"),
            "A quiz whose end time has passed counts as closed");
        Check(parsedQuizzes[2].Status == "ended" && parsedQuizzes[2].Deadline == "Ended" && parsedQuizzes[2].Ticket == "810", "A closed quiz is read as ended");
        Check(parsedQuizzes[1].EndsAt == new DateTime(2026, 11, 11, 23, 59, 0, DateTimeKind.Utc).ToString("o") && parsedQuizzes[2].EndsAt == null,
            "A quiz card's exact end time is kept, also after it has passed");
        Check(Scanner.QuizEndFromPage("<html><body><div>starts</div><div>2026-10-15</div><div>ends</div><div>2026-11-12</div></body></html>") == new DateTime(2026, 11, 12, 23, 59, 0, DateTimeKind.Utc).ToString("o") &&
              Scanner.QuizEndFromPage("<html><body><b data-countdown-ticket=\"2026-12-13T23:59:00Z\"></b> ends 2026-12-13</body></html>") == new DateTime(2026, 12, 13, 23, 59, 0, DateTimeKind.Utc).ToString("o") &&
              Scanner.QuizEndFromPage("<html><body>nothing</body></html>") == null, "A closed quiz's end date is read from its own page");
        Check(Scanner.QuizFirstPrize("<html><body><h2>quiz prizes</h2><div>1st place</div><div>Huntsman Knife Tiger Tooth Factory New</div><div>2nd place</div><div>Driver Gloves</div></body></html>") == "Huntsman Knife Tiger Tooth Factory New" &&
              Scanner.QuizFirstPrize("<html><body>quiz prizes <p>1st place</p><p>AK-47 Redline Field-Tested</p><p>2nd - 4th places</p><p>Glock-18</p></body></html>") == "AK-47 Redline Field-Tested" &&
              Scanner.QuizFirstPrize("<html><body>no prizes here</body></html>") == "-", "A quiz's 1st-place prize is read from its page");
        Func<string, string, string, string, string> placePrize = (label, worth, name, finish) => "<li><figure class=\"club-l-prize\"><div class=\"club-label\"><span class=\"club-label__text\">" + label + "</span></div>" +
            (worth == null ? "" : "<div class=\"club-label\"><span class=\"club-label__text\">" + worth + "</span></div>") + "<p class=\"club-h5-title\">" + name + "</p><div class=\"club-h5-title\"><span>" + finish + "</span></div></figure></li>";
        string placeOne = placePrize("place 1 prize 1", "$359", "Nomad Knife", "Doppler Phase 1") + placePrize("place 1 prize 2", null, "100% promocode", "Skin.Club Red Squad Hoodie - Black");
        Check(Scanner.QuizFirstPrize("<html><body><h2>quiz prizes</h2><ul>" + placeOne + placePrize("place 2 prize 1", "$228", "Stiletto Knife", "Tiger Tooth") + placePrize("place 10 prize 1", "$1", "P250", "Sand") + "</ul>take part</body></html>") ==
                "$359 Nomad Knife Doppler Phase 1 + Skin.Club Red Squad Hoodie - Black" &&
              Scanner.QuizFirstPrize("<html><body><ul>" + placePrize("place 1 prize 1", "$359", "Nomad Knife", "Doppler Phase 1") + "</ul><h2>take part</h2></body></html>") == "$359 Nomad Knife Doppler Phase 1",
            "The \"place 1 prize 1\" layout: every 1st-place prize is read, with its value, and no other place's");
        Check(Scanner.QuizFirstPrize("<html><body>quiz prizes <p>1st - 2nd places</p><p>AK-47 Neon Revolution Factory New</p><p>3rd place</p><p>AK-47 Bloodsport</p></body></html>") == "AK-47 Neon Revolution Factory New",
            "A shared 1st place (\"1st - 2nd places\") is read");

        // Deposits are shown as USD in one form: "2$".
        Check(Scanner.UsdAmount("US$2") == "2$" && Scanner.UsdAmount("US$$2") == "2$" && Scanner.UsdAmount("$10") == "10$" &&
              Scanner.UsdAmount("5 USD") == "5$" && Scanner.UsdAmount("7,50 $") == "7.50$" && Scanner.UsdAmount("15 USDT") == "15$" &&
              Scanner.UsdAmount("-") == "-" && Scanner.UsdAmount(null) == "-", "Deposit amounts are shown as USD like 2$");
        Check(Scanner.UsdAmount("10€") == "10 EUR" && Scanner.UsdAmount("R$ 25") == "25 BRL", "A non-dollar deposit keeps its own currency instead of being shown as dollars");

        // Several links can be added at once; anything that is not one whole giveaway link is skipped.
        List<string> skipped;
        List<string> pasted = Scanner.ParseLinkList("https://peereira.club/011026/\r\n\r\nhttps://neok.club/011026\r\nhttps://PEEREIRA.club/011026/ , notes here\nhttps://evil.club/010926/--user-data-dir=C:\\x", out skipped);
        Check(pasted.Count == 2 && pasted[0] == "https://peereira.club/011026/" && pasted[1] == "https://neok.club/011026/", "Pasted links are split, normalised and de-duplicated");
        Check(skipped.Count == 3 && skipped.Contains("notes") && skipped.Contains("here"), "Pasted text that is not a giveaway link is skipped and reported");

        // New creators are probed by Deep Search.
        Check(Scanner.InferCreator("https://thetaco.club/011026/", null) == "TACO" && Scanner.InferCreator("https://maherco.club/011026/", null) == "Maherco",
            "Creators found in November 2026 are built in");
        List<string> slugs = (List<string>)typeof(Scanner).GetMethod("FastProbeSlugs", BindingFlags.NonPublic | BindingFlags.Static).Invoke(null, null);
        DateTime nextMonth = DateTime.Now.AddMonths(1);
        Check(slugs.Contains(string.Format("01{0:00}{1:00}", nextMonth.Month, nextMonth.Year % 100)), "Deep Search also probes next month's giveaway date");
        Check(slugs.Contains(DateTime.Now.ToString("'03'MMyy")) && slugs.Count == 12 && slugs.Distinct().Count() == 12 && slugs.All(s => s.StartsWith("01") || s.StartsWith("02") || s.StartsWith("03")),
            "Deep Search probes a creator's 1st, 2nd and 3rd giveaway of a month and no numbers that never exist");
        CheckWebSearchSchedule();

        // The Refresh button never opens a browser.
        typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null,
            new HttpClient(new FixedPageHandler("<html><body>Tickets left: 10 / 500</body></html>")));
        Scanner.QuickRefresh = true;
        GiveawayItem quick = Scanner.ValidateAsync(new Candidate("Quick", "https://quick.club/011126/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Scanner.QuickRefresh = false;
        Check(quick.Status == "active" && quick.Ticket == "10 / 500" && quick.RenderedAt == null, "Refresh reads tickets from the page without opening a browser");

        // Every 3D icon the interface uses is embedded in the exe.
        string[] iconNames = { Icons.Gift, Icons.Package, Icons.Stopwatch, Icons.Check, Icons.Coin, Icons.MoneyBag, Icons.Banknote, Icons.MoneyWings,
            Icons.Gem, Icons.Dagger, Icons.Trophy, Icons.Crown, Icons.Star, Icons.GlowingStar, Icons.Gamepad, Icons.Magnifier, Icons.Hourglass, Icons.Fire };
        Check(iconNames.All(n => Icons.Get(n, 32) != null), "All 3D icons are embedded in the app");

        // The browser for page details is found automatically, Edge first.
        string standardEdge = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), @"Microsoft\Edge\Application\msedge.exe");
        string chosen = Scanner.FindChromiumBrowser();
        Check(!File.Exists(standardEdge) || (chosen != null && chosen.EndsWith("msedge.exe", StringComparison.OrdinalIgnoreCase)), "Edge is used for page details when it is installed");

        // A saved deadline must follow the live timer (a giveaway can be extended).
        DateTime clock = new DateTime(2026, 10, 30, 12, 0, 0, DateTimeKind.Utc);
        TimeSpan thirtyMin = TimeSpan.FromMinutes(30);
        Check(Scanner.NeedsDeadlineRender(true, false, true, clock.AddMinutes(-45), true, false, thirtyMin, clock), "A saved deadline older than the recheck time is read again from the live timer");
        Check(!Scanner.NeedsDeadlineRender(true, false, true, clock.AddMinutes(-5), true, false, thirtyMin, clock), "A recently read deadline is not read again on an automatic refresh");
        Check(Scanner.NeedsDeadlineRender(true, false, true, clock.AddMinutes(-1), true, true, thirtyMin, clock), "A Refresh or Deep Search started by the user always re-reads the timer");
        Check(Scanner.NeedsDeadlineRender(true, false, true, null, false, false, thirtyMin, clock), "A saved deadline that was never confirmed against the live timer is read again");
        Check(!Scanner.NeedsDeadlineRender(true, true, true, clock.AddHours(-9), true, true, thirtyMin, clock), "A deadline printed in the page text is used as is, with no browser");
        Check(!Scanner.NeedsDeadlineRender(false, false, true, clock.AddHours(-9), true, true, thirtyMin, clock), "Ended or unknown pages never open a browser for the deadline");
        Check(Scanner.NeedsDeadlineRender(true, false, false, null, false, false, thirtyMin, clock) && !Scanner.NeedsDeadlineRender(true, false, false, clock.AddHours(-1), true, false, thirtyMin, clock), "A missing deadline is read once, then retried only after the metadata retry interval");

        // The automatic timer must also find new giveaways, not only re-check saved ones.
        Check(Scanner.AutoDeepSearchDue(null, null, 60, clock), "An automatic Deep Search runs when none has ever completed");
        Check(Scanner.AutoDeepSearchDue(clock.AddMinutes(-61).ToString("o"), null, 60, clock), "An automatic Deep Search runs once the interval has passed");
        Check(!Scanner.AutoDeepSearchDue(clock.AddMinutes(-20).ToString("o"), null, 60, clock), "A recent Deep Search means the timer only refreshes saved giveaways");
        Check(!Scanner.AutoDeepSearchDue(clock.AddDays(-2).ToString("o"), clock.AddMinutes(-10), 60, clock), "A failed automatic Deep Search is not retried on every timer tick");
        Check(!Scanner.AutoDeepSearchDue(null, null, 0, clock), "Automatic Deep Search can be turned off");
        Check(new AppSettings().AutoDeepSearchMinutes == 60, "Automatic Deep Search is on by default, hourly");
        AppSettings deepTuned = new AppSettings { AutoDeepSearchMinutes = 3 };
        deepTuned.Normalize();
        AppSettings deepOff = new AppSettings { AutoDeepSearchMinutes = -7 };
        deepOff.Normalize();
        Check(deepTuned.AutoDeepSearchMinutes == 15 && deepOff.AutoDeepSearchMinutes == 0, "Automatic Deep Search interval is at least 15 minutes, and 0 or less means off");

        // A check that fails to read a page must be retried, and never mistaken for "no giveaway here".
        string endedHtml = "<html><body>Tickets left: 0 / 500</body></html>";
        FieldInfo clientField = typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static);
        FlakyHandler resets = new FlakyHandler(2, null, endedHtml);
        clientField.SetValue(null, new HttpClient(resets));
        GiveawayItem afterResets = Scanner.ValidateAsync(new Candidate("A", "https://flaky-a.club/010926/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(afterResets.Status == "ended" && !afterResets.Unreachable && resets.Calls == 3, "A page is found after two dropped connections");
        FlakyHandler busy = new FlakyHandler(2, HttpStatusCode.ServiceUnavailable, endedHtml);
        clientField.SetValue(null, new HttpClient(busy));
        GiveawayItem afterBusy = Scanner.ValidateAsync(new Candidate("B", "https://flaky-b.club/010926/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(afterBusy.Status == "ended" && !afterBusy.Unreachable, "A page is found after two 503 answers");
        FlakyHandler dead = new FlakyHandler(100, null, endedHtml);
        clientField.SetValue(null, new HttpClient(dead));
        GiveawayItem neverReached = Scanner.ValidateAsync(new Candidate("C", "https://flaky-c.club/010926/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(neverReached.Unreachable && neverReached.Status == "unknown" && dead.Calls == 3, "A page that never answers is flagged unreachable after three tries");
        FlakyHandler missing = new FlakyHandler(100, HttpStatusCode.NotFound, endedHtml);
        clientField.SetValue(null, new HttpClient(missing));
        GiveawayItem absent = Scanner.ValidateAsync(new Candidate("D", "https://flaky-d.club/010926/", "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(!absent.Unreachable && missing.Calls == 1, "A real 404 is final and is not retried");

        // A scan runs on a copy: a Join click made meanwhile must survive, and new finds must be added.
        AppData liveData = new AppData();
        liveData.Items.Add(new GiveawayItem { Creator = "X", Url = "https://x.club/011026/", Status = "active", Ticket = "5 / 10", Joined = true, JoinedAt = "2026-10-23T00:00:00Z" });
        liveData.Items.Add(new GiveawayItem { Creator = "Added", Url = "https://added-by-user.club/011026/", Status = "active", Ticket = "1 / 2" });
        AppData scannedCopy = new AppData();
        scannedCopy.Items.Add(new GiveawayItem { Creator = "X", Url = "https://x.club/011026/", Status = "ended", Ticket = "0 / 10", Deadline = "Ended", Joined = false });
        scannedCopy.Items.Add(new GiveawayItem { Creator = "Found", Url = "https://found.club/011026/", Status = "active", Ticket = "9 / 9" });
        scannedCopy.LastScan = "2026-10-23T01:00:00Z";
        Scanner.ApplyScanResults(liveData, scannedCopy);
        GiveawayItem mergedX = liveData.Items.First(i => i.Url == "https://x.club/011026/");
        Check(mergedX.Joined && mergedX.JoinedAt != null && mergedX.Status == "ended" && mergedX.Ticket == "0 / 10", "A scan keeps a Join made while it ran and still applies its findings");
        Check(liveData.Items.Any(i => i.Url == "https://added-by-user.club/011026/") && liveData.Items.Any(i => i.Url == "https://found.club/011026/") && liveData.Items.Count == 3 && liveData.LastScan == scannedCopy.LastScan, "A scan keeps links added meanwhile and adds new finds without duplicates");

        // An ended giveaway is only reopened by a real, future deadline.
        AppData reopen = new AppData();
        reopen.Items.Add(new GiveawayItem { Creator = "R", Url = "https://reopen.club/010926/", Status = "ended", Ticket = "436 / 625", Deadline = "Ended" });
        Scanner.MergeOne(reopen, new GiveawayItem { Creator = "R", Url = "https://reopen.club/010926/", Status = "active", Ticket = "436 / 625", Deadline = "-", LastChecked = DateTime.UtcNow.ToString("o") });
        Check(reopen.Items[0].Status == "ended", "An ended giveaway is not reopened by a page that merely lacks an ended signal");
        Scanner.MergeOne(reopen, new GiveawayItem { Creator = "R", Url = "https://reopen.club/010926/", Status = "active", Ticket = "436 / 625", Deadline = DateTime.Now.AddDays(5).ToString("MMM d, yyyy").ToUpperInvariant(), LastChecked = DateTime.UtcNow.ToString("o") });
        Check(reopen.Items[0].Status == "active", "An extended giveaway with a future deadline is reopened");

        // Typed links: the whole text must be one giveaway link.
        bool rejectedExtraText = false;
        try { Scanner.ValidateOneAsync("", "https://evil.club/010926/ --user-data-dir=C:\\temp\\x https://real.club/010926/").GetAwaiter().GetResult(); }
        catch (ArgumentException) { rejectedExtraText = true; }
        Check(rejectedExtraText, "A typed link with extra text around it is rejected");
        clientField.SetValue(null, new HttpClient(new FixedPageHandler(endedHtml)));
        GiveawayItem typedOk = Scanner.ValidateOneAsync("", "  https://typed-ok.club/010926  ").GetAwaiter().GetResult();
        Check(typedOk.Status == "ended" && typedOk.Url == "https://typed-ok.club/010926/", "A plain typed link is accepted and normalised");

        typeof(Scanner).GetField("Client", BindingFlags.NonPublic | BindingFlags.Static).SetValue(null, new HttpClient(new RedirectHandler()));
        GiveawayItem redirected = Scanner.ValidateAsync(new Candidate("Alpha", data.Items[0].Url, "saved"), new SemaphoreSlim(1)).GetAwaiter().GetResult();
        Check(redirected.Url == data.Items[0].Url && redirected.Status == "unknown" && redirected.Error != null, "Redirect preserves identity and reports failed validation");
        Scanner.MergeOne(data, redirected);
        Check(data.Items.Count == 3 && data.Items[0].Status == "active", "Failed redirect check does not duplicate or reclassify saved entry");
        Application.EnableVisualStyles();
        using (MainForm form = new MainForm(data, false))
        {
            form.Show();
            Application.DoEvents();
            DataGridView grid = (DataGridView)Field(form, "grid");
            Check(grid.Rows.Count == 2, "Active excludes joined entries");
            int joinCol = grid.Columns["JoinedAction"].Index, ticketCol = grid.Columns["Ticket"].Index, prizeCol = grid.Columns["PrizePool"].Index;
            Call(form, "GridCellMouseClick", grid, new DataGridViewCellMouseEventArgs(joinCol, 0, 4, 4, new MouseEventArgs(MouseButtons.Right, 1, 4, 4, 0)));
            Check(!data.Items[0].Joined, "Right click does not join a giveaway");
            FieldInfo scanningField = typeof(MainForm).GetField("scanning", BindingFlags.NonPublic | BindingFlags.Instance);
            GiveawayItem clicked = (GiveawayItem)grid.Rows[0].Tag;
            AppData scanCopy = (AppData)typeof(MainForm).GetMethod("CloneDataForScan", BindingFlags.NonPublic | BindingFlags.Instance).Invoke(form, new object[] { data });
            scanningField.SetValue(form, true);
            Call(form, "GridCellMouseClick", grid, new DataGridViewCellMouseEventArgs(joinCol, 0, 4, 4, new MouseEventArgs(MouseButtons.Left, 1, 4, 4, 0)));
            scanningField.SetValue(form, false);
            Check(clicked.Joined && DataStore.Load().Items.First(i => i.Url == clicked.Url).Joined, "A giveaway can be joined while a scan is running, and it is saved right away");
            Scanner.ApplyScanResults(data, scanCopy);
            Check(clicked.Joined && clicked.JoinedAt != null, "The scan's results do not undo that join");
            clicked.Joined = false;
            clicked.JoinedAt = null;
            DataStore.Save(data);
            Call(form, "Render");
            grid.CurrentCell = grid.Rows[1].Cells[0];
            Call(form, "Render");
            Check(((GiveawayItem)grid.CurrentRow.Tag).Creator == "Beta", "Rendering preserves selected giveaway");
            Call(form, "GridColumnHeaderMouseClick", grid, new DataGridViewCellMouseEventArgs(ticketCol, -1, 0, 0, new MouseEventArgs(MouseButtons.Left, 1, 0, 0, 0)));
            Check(((GiveawayItem)grid.Rows[0].Tag).Creator == "Beta", "Tickets sort numerically");
            // Prize pools sort by amount: 500$ before 1,000$, unknown last.
            data.Items[0].PrizePool = "1,000$"; data.Items[1].PrizePool = "500$";
            Call(form, "GridColumnHeaderMouseClick", grid, new DataGridViewCellMouseEventArgs(prizeCol, -1, 0, 0, new MouseEventArgs(MouseButtons.Left, 1, 0, 0, 0)));
            Check(((GiveawayItem)grid.Rows[0].Tag).Creator == "Beta" && ((GiveawayItem)grid.Rows[1].Tag).Creator == "Alpha" &&
                  Convert.ToString(grid.Rows[0].Cells["PrizePool"].Value) == "500$", "Prize pool column shows and sorts by amount");
            ((TextBox)Field(form, "filterBox")).Text = "missing";
            Call(form, "Render");
            Check(grid.Rows.Count == 0, "Unmatched search produces empty view");
            ((TextBox)Field(form, "filterBox")).Clear();
            ((Button)Field(form, "joinedButton")).PerformClick();
            Check(grid.Rows.Count == 1 && ((GiveawayItem)grid.Rows[0].Tag).Joined, "Joined view is exclusive");
            Call(form, "GridCellMouseClick", grid, new DataGridViewCellMouseEventArgs(joinCol, 0, 4, 4, new MouseEventArgs(MouseButtons.Left, 1, 4, 4, 0)));
            ((Button)Field(form, "historyButton")).PerformClick();
            Check(grid.Rows.Count == 1, "Leaving Joined restores history when below the cap");
            ((Button)Field(form, "historyButton")).PerformClick();
            Check(grid.Rows.Count == 1, "Selected History tab remains on History when clicked again");
            Button oldButton = (Button)Field(form, "oldGiveawaysButton");
            Check(oldButton.Visible && oldButton.Text.StartsWith("Find old giveaways (") && oldButton.Enabled,
                "History shows the Find old giveaways button with the number of sites still to search");
            Check(!grid.Columns["JoinedAction"].Visible, "History shows no join button: its giveaways are already over");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "history-window.png")); }
            ((Button)Field(form, "activeButton")).PerformClick();
            Check(!oldButton.Visible, "The Find old giveaways button is only on the History tab");
            Check(grid.Rows.Count == 2, "Active tab returns to unjoined active giveaways");
            form.Size = form.MinimumSize;
            Application.DoEvents();
            CheckLayout(form, form.MinimumSize == DesignedMinimum && form.Size == DesignedMinimum, "The minimum window is 1290x720, the size the layout checks below are for");
            Button settings = (Button)Field(form, "settingsButton");
            Button sync = (Button)Field(form, "syncButton");
            Button add = (Button)Field(form, "addButton");
            Button refresh = (Button)Field(form, "refreshButton");
            Button deep = (Button)Field(form, "deepButton");
            CheckLayout(form, settings.Right < sync.Left && sync.Right < add.Left && add.Right < refresh.Left && refresh.Right < deep.Left &&
                  deep.Right <= deep.Parent.ClientSize.Width && sync.Text == "Sync",
                  "All header actions fit at minimum size in order: Settings | Sync | Add links | Refresh | Deep Search");
            Check(Convert.ToString(((UiPicker)Field(form, "filterFieldBox")).SelectedItem) == "All fields", "Default search filter is All fields");
            CheckLayout(form, grid.GetCellDisplayRectangle(joinCol, 0, false).Right <= grid.ClientSize.Width && grid.GetCellDisplayRectangle(joinCol, 0, false).Width > 0,
                "Row actions fit without horizontal scrolling at minimum size");
            // The longest real creator name and entry code fit in full (no "...") at the minimum size.
            int nameRoom = grid.Columns["Creator"].Width - 16 - 32 - 12 - 8;
            int codeRoom = grid.Columns["PromoCode"].Width - 16 - 52 - 22;
            using (Font nameFont = new Font("Segoe UI Semibold", 10F))
            using (Font codeFont = new Font("Consolas", 9F))
                CheckLayout(form, TextRenderer.MeasureText("Paulinhoeletric", nameFont, new Size(4000, 60), TextFormatFlags.NoPadding).Width <= nameRoom &&
                      TextRenderer.MeasureText("LP-PAULINHOELETRIC-021026", codeFont, new Size(4000, 60), TextFormatFlags.NoPadding).Width <= codeRoom,
                      "Long creator names and entry codes are shown in full at minimum size");
            int linkRoom = grid.Columns["Link"].Width - 32 - 30;
            using (Font linkFont = new Font("Segoe UI", 8F))
                CheckLayout(form, TextRenderer.MeasureText("drewunboxing.club/011126", linkFont, new Size(4000, 60), TextFormatFlags.NoPadding).Width <= linkRoom,
                    "Long giveaway links are shown in full at minimum size");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "minimum-window.png")); }
            // Won tab: even a very long skin name is shown in full at the minimum window size.
            const string longSkin = "★ StatTrak™ Butterfly Knife | Gamma Doppler Emerald (Battle-Scarred)";
            AppData uiData = (AppData)Field(form, "data");
            GiveawayItem longWin = new GiveawayItem { Creator = "Longwin", Url = "https://longwin.club/010726/", Status = "ended", WonPrize = longSkin, Deadline = "Ended" };
            uiData.Items.Add(longWin);
            ((Button)Field(form, "wonButton")).PerformClick();
            Application.DoEvents();
            int prizeRoom = grid.Columns["PrizePool"].Width - 16 * 2 - 28 - 30;
            using (Font prizeBold = Ui.DisplayFont(10F))
                CheckLayout(form, grid.Rows.Count >= 1 && TextRenderer.MeasureText(longSkin, prizeBold, new Size(4000, 60), TextFormatFlags.NoPadding).Width <= prizeRoom &&
                      grid.GetCellDisplayRectangle(grid.Columns["PrizePool"].Index, 0, false).Right <= grid.ClientSize.Width,
                    "Won tab sizes the prize column to the longest skin name, shown in full at minimum size");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "won-window.png")); }
            uiData.Items.Remove(longWin);
            ((Button)Field(form, "activeButton")).PerformClick();
            form.Size = new Size(1240, 800);
            Application.DoEvents();
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "default-window.png")); }
            ((Button)Field(form, "logsButton")).PerformClick();
            Task.Run(delegate { ActivityLog.Write("TEST", "Worker-thread activity is visible"); }).Wait();
            Call(form, "UpdateLogs");
            Check(((TextBox)Field(form, "logText")).Text.Contains("Worker-thread activity is visible"), "Logs tab displays background worker activity");
            Check(!grid.Visible && ((Label)Field(form, "viewSubtitle")).Text.Contains("Browsers 0/" + BrowserProcessManager.MaxConcurrent + " (0 processes)"), "Logs tab shows browser process count");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "logs-window.png")); }
            ((Button)Field(form, "activeButton")).PerformClick();
            Check(grid.Visible && grid.Rows.Count == 2, "Leaving Logs restores giveaway navigation");
            ((Button)Field(form, "syncButton")).PerformClick();
            Application.DoEvents();
            QrSyncTabView syncView = (QrSyncTabView)Field(form, "syncPanel");
            Check(syncView.Visible && !grid.Visible && ((Label)Field(form, "viewTitle")).Text == "SYNC", "Sync view opens inside the main window");
            PictureBox qrPic = (PictureBox)Field(syncView, "qrPicture");
            CheckLayout(form, qrPic.Image != null && qrPic.Width >= 170 && qrPic.Bottom <= syncView.Height, "Sync QR code renders cleanly without overflow");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "sync-window.png")); }
            ((Button)Field(form, "activeButton")).PerformClick();
            Check(grid.Visible && !syncView.Visible && grid.Rows.Count == 2, "Leaving Sync restores giveaway table");

            // The Quizzes tab lists quizzes with their own columns; Creator (formerly Active) restores the giveaway columns.
            Check(((Button)Field(form, "activeButton")).Text == "Creator", "The first tab is called Creator");
            data.Quizzes.Add(new GiveawayItem { Creator = "Closed Quiz", Url = "https://community.skin.club/en/quizzes/closed", Status = "ended", Ticket = "810", PrizePool = "-", Deadline = "Ended" });
            data.Quizzes.Add(new GiveawayItem { Creator = "Live Quiz", Url = "https://community.skin.club/en/quizzes/live", Status = "active", Ticket = "126", PrizePool = "Huntsman Knife", Deadline = DateTime.Now.AddDays(9).ToString("MMM d, yyyy", System.Globalization.CultureInfo.InvariantCulture).ToUpperInvariant() });
            ((Button)Field(form, "quizzesButton")).PerformClick();
            Check(grid.Rows.Count == 2 && ((GiveawayItem)grid.Rows[0].Tag).Creator == "Live Quiz" && ((Button)Field(form, "quizzesButton")).Text == "Quizzes",
                "Quizzes tab lists the quizzes, live ones first");
            Check(!grid.Columns["PromoCode"].Visible && !grid.Columns["MinimumDeposit"].Visible && !grid.Columns["JoinedAction"].Visible &&
                  grid.Columns["Creator"].HeaderText == "QUIZ" && grid.Columns["Ticket"].HeaderText == "PEOPLE" && grid.Columns["PrizePool"].HeaderText == "1ST PRIZE",
                "Quizzes tab shows quiz columns and hides promocode, deposit and join");
            // A long quiz prize stays inside its column; the full name shows only while the mouse is on it.
            {
                GiveawayItem longQuiz = (GiveawayItem)grid.Rows[0].Tag, shortQuiz = (GiveawayItem)grid.Rows[1].Tag;
                string longWas = longQuiz.PrizePool, shortWas = shortQuiz.PrizePool;
                longQuiz.PrizePool = "$359 Nomad Knife Doppler Phase 1 + Skin.Club Red Squad Hoodie - Black"; shortQuiz.PrizePool = "AK-47 Redline";
                int prizeColumn = grid.Columns["PrizePool"].Index;
                Func<int, int, string> hovered = delegate(int row, int column)
                {
                    Call(form, "SetHover", row, column, false);
                    return (string)Call(form, "HoveredLongQuizPrize", new object[] { Rectangle.Empty });
                };
                Check(grid.Columns["PrizePool"].Width == 300 && hovered(0, prizeColumn) == longQuiz.PrizePool && hovered(1, prizeColumn) == null &&
                      hovered(0, grid.Columns["Ticket"].Index) == null && hovered(-1, -1) == null,
                    "A long quiz prize keeps the column narrow and shows in full only on hover");
                longQuiz.PrizePool = longWas; shortQuiz.PrizePool = shortWas;
            }
            // Order: live (ending soonest first), then closed from the most recently ended to the oldest, never by name.
            data.Quizzes.Clear();
            DateTime u = DateTime.UtcNow;
            data.Quizzes.Add(new GiveawayItem { Creator = "Aaa Old Closed", Url = "https://community.skin.club/en/quizzes/a", Status = "ended", Ticket = "1", Deadline = "Ended", EndsAt = u.AddDays(-40).ToString("o") });
            data.Quizzes.Add(new GiveawayItem { Creator = "Zzz Ended Today", Url = "https://community.skin.club/en/quizzes/z", Status = "ended", Ticket = "2", Deadline = "Ended", EndsAt = u.AddHours(-4).ToString("o") });
            data.Quizzes.Add(new GiveawayItem { Creator = "Mmm Ended Last Week", Url = "https://community.skin.club/en/quizzes/m", Status = "ended", Ticket = "3", Deadline = "Ended", EndsAt = u.AddDays(-7).ToString("o") });
            data.Quizzes.Add(new GiveawayItem { Creator = "Bbb Live Later", Url = "https://community.skin.club/en/quizzes/b", Status = "active", Ticket = "4", Deadline = "-", EndsAt = u.AddDays(30).ToString("o") });
            data.Quizzes.Add(new GiveawayItem { Creator = "Yyy Live Soon", Url = "https://community.skin.club/en/quizzes/y", Status = "active", Ticket = "5", Deadline = "-", EndsAt = u.AddDays(2).ToString("o") });
            Call(form, "Render");
            Func<string> quizOrder = () => string.Join(",", grid.Rows.Cast<DataGridViewRow>().Select(r => ((GiveawayItem)r.Tag).Creator.Substring(0, 3)).ToArray());
            Check(quizOrder() == "Yyy,Bbb,Zzz,Mmm,Aaa", "Quizzes: live ending soonest first, then the quiz that ended most recently, down to the oldest");
            Call(form, "Render");
            Check(quizOrder() == "Yyy,Bbb,Zzz,Mmm,Aaa", "Quiz order stays the same after a refresh");
            using (Bitmap bitmap = new Bitmap(form.Width, form.Height))
            { form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size)); bitmap.Save(Path.Combine(folder, "quizzes-window.png")); }
            ((Button)Field(form, "activeButton")).PerformClick();
            Check(grid.Rows.Count == 2 && grid.Columns["PromoCode"].Visible && grid.Columns["JoinedAction"].Visible && grid.Columns["Creator"].HeaderText == "CREATOR" && grid.Columns["Creator"].Width == 180,
                "Leaving Quizzes restores the giveaway columns");
        }
        for (int n = 0; n < 2100; n++) ActivityLog.Write("TEST", "Bounded entry " + n);
        long logVersion = -1;
        string boundedLog = ActivityLog.Snapshot(ref logVersion);
        Check(boundedLog.Split(new string[] { Environment.NewLine }, StringSplitOptions.RemoveEmptyEntries).Length == 2000, "Session log cannot grow beyond 2000 entries");
        // History opens with the most recently ended giveaway on top, and each tab keeps its own sort.
        AppData endedOrder = new AppData();
        DateTime endedBase = DateTime.UtcNow;
        endedOrder.Items.Add(new GiveawayItem { Creator = "Zed", Url = "https://zed.club/010826/", Status = "ended", HistorySince = endedBase.AddDays(-1).ToString("o") });
        endedOrder.Items.Add(new GiveawayItem { Creator = "Amy", Url = "https://amy.club/010826/", Status = "ended", HistorySince = endedBase.AddDays(-9).ToString("o") });
        endedOrder.Items.Add(new GiveawayItem { Creator = "Max", Url = "https://max.club/010926/", Status = "ended", HistorySince = endedBase.AddDays(-3).ToString("o") });
        endedOrder.Items.Add(new GiveawayItem { Creator = "Live", Url = "https://live.club/011026/", Status = "active", Ticket = "1 / 2" });
        endedOrder.Items.Add(new GiveawayItem { Creator = "Abe", Url = "https://abe.club/011026/", Status = "active", Ticket = "5 / 9" });
        using (MainForm orderForm = new MainForm(endedOrder, false))
        {
            orderForm.Show();
            Application.DoEvents();
            DataGridView orderGrid = (DataGridView)Field(orderForm, "grid");
            Func<string> names = delegate { return string.Join(",", orderGrid.Rows.Cast<DataGridViewRow>().Select(r => ((GiveawayItem)r.Tag).Creator).ToArray()); };
            Check(names() == "Abe,Live", "Active still lists creators alphabetically");
            ((Button)Field(orderForm, "historyButton")).PerformClick();
            Check(names() == "Zed,Max,Amy", "History lists the most recently ended giveaway first");
            ((Button)Field(orderForm, "activeButton")).PerformClick();
            Check(names() == "Abe,Live", "Leaving History restores the Active sort");
            ((Button)Field(orderForm, "historyButton")).PerformClick();
            Check(names() == "Zed,Max,Amy", "Returning to History keeps newest-ended first");
            Call(orderForm, "GridColumnHeaderMouseClick", orderGrid, new DataGridViewCellMouseEventArgs(orderGrid.Columns["Deadline"].Index, -1, 0, 0, new MouseEventArgs(MouseButtons.Left, 1, 0, 0, 0)));
            Check(names() == "Amy,Max,Zed", "Clicking the History deadline header reverses the order");
        }

        // ---- Your prizes: winners lists ----
        string winnersHtml =
            "<table><tr class=\"card-more\"><td><div class=\"nick-name\"><div class=\"nick-name-count\">1</div><div class=\"nick-name-item\">" +
            "<a class=\"nick-name-el with-icons btn-main\" href=\"https://steamcommunity.com/profiles/76561190000000042\" target=\"_blank\">" +
            "<div class=\"nick-name-el__text\">Finding Dori</div></a></div></div></td><td><div class=\"prize-t-area\"><div class=\"prize-t-area-el\">" +
            "<div class=\"prize-t-area-el-main-title\">&#9733; Talon Knife</div><div class=\"prize-t-area-el-sub-title\">Fade</div>" +
            "<div class=\"prize-t-area-el-main-title\">Minimal Wear</div></div></div></td></tr>" +
            "<tr class=\"card-more hidden\"><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/id/CoolVanity\"><div class=\"nick-name-el__text\">Cool  Guy</div></a></td>" +
            "<td><div class=\"prize-t-area-el-main-title\">AK-47</div><div class=\"prize-t-area-el-sub-title\">Neon Rider</div></td></tr>" +
            "<tr class=\"card-more hidden\"><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/profiles/76561190000000001\"><div class=\"nick-name-el__text\">Participant</div></a></td><td>5</td></tr></table>";
        List<GiveawayWinner> winners = Scanner.ParseWinners(winnersHtml);
        Check(winners.Count == 2 && winners[0].SteamId == "76561190000000042" && winners[0].Prize == "★ Talon Knife | Fade (Minimal Wear)",
            "A winners list is read: Steam ID, name and prize of each winner, participants skipped");
        Check(Scanner.ParseWinners("<tr class=\"card-more\"><td><a class=\"nick-name-el\" href=\"https://steamcommunity.com/profiles/76561190000000001\"></a></td><td>5</td></tr>").Count == 0,
            "A running giveaway's participant list is not mistaken for winners");
        Check(Scanner.IsWinFor(winners[0], Scanner.IdentityKey("https://steamcommunity.com/profiles/76561190000000042/")) &&
              Scanner.IsWinFor(winners[0], Scanner.IdentityKey("76561190000000042")) &&
              Scanner.IsWinFor(winners[0], Scanner.IdentityKey("  finding   DORI ")) &&
              Scanner.IsWinFor(winners[1], Scanner.IdentityKey("steamcommunity.com/id/coolvanity")) &&
              !Scanner.IsWinFor(winners[0], Scanner.IdentityKey("Finding")) && Scanner.IdentityKey("  ") == "",
            "Your Steam profile link, SteamID64 or Steam name finds your prize, and nothing else does");

        // A giveaway you won is never deleted.
        AppSettings.Current = new AppSettings { HistoryLimit = 5 };
        AppData wonKeep = new AppData();
        wonKeep.Items.Add(new GiveawayItem { Creator = "W", Url = "https://won.club/010826/", Status = "ended", WonPrize = "AK-47 | Redline",
            HistorySince = DateTime.UtcNow.AddYears(-1).ToString("o") });
        for (int n = 0; n < 12; n++)
            wonKeep.Items.Add(new GiveawayItem { Creator = "X" + n, Url = "https://x" + n + ".club/0" + (n % 9 + 1) + "0926/", Status = "ended", HistorySince = DateTime.UtcNow.AddMinutes(-n).ToString("o") });
        DataStore.Save(wonKeep);
        Check(wonKeep.Items.Any(i => i.Url == "https://won.club/010826/"), "A giveaway you won is never deleted");
        AppSettings.Current = new AppSettings();

        // An Arabic page whose countdown says "the end" (maherco.club) is ended, not active.
        ParseResult arabicCountdown = Scanner.ParsePage("<html><body><div>التذاكر المتبقية:</div><div>631 / 1000</div>" +
            "<div>الوقت المتبقي حتى النهاية:</div><div>النهاية</div></body></html>");
        Check(arabicCountdown.Status == "ended" && arabicCountdown.Deadline == "Ended", "An Arabic page whose countdown reads \"the end\" is classified as ended");

        // ---- Sync merge: sites already searched for old giveaways are never dropped ----
        {
            MethodInfo mergeDicts = typeof(WirelessSyncService).GetMethod("MergeDicts", BindingFlags.NonPublic | BindingFlags.Static);
            Dictionary<string, object> pcSide = new Dictionary<string, object> { { "Items", new List<object>() }, { "Quizzes", new List<object>() },
                { "ArchivedHosts", new List<object> { "mcnasty.club", "joaco.club" } } };
            Dictionary<string, object> phoneSide = new Dictionary<string, object> { { "Items", new List<object>() }, { "Quizzes", new List<object>() } };
            object result = mergeDicts.Invoke(null, new object[] { pcSide, phoneSide, new Dictionary<string, object>(), new Dictionary<string, object>(), "SCU-TEST", "dev" });
            Dictionary<string, object> mergedData = (Dictionary<string, object>)result.GetType().GetField("Data").GetValue(result);
            List<object> hosts = (List<object>)mergedData["ArchivedHosts"];
            phoneSide["ArchivedHosts"] = new List<object> { "Joaco.club", "vitokng.club" };
            object result2 = mergeDicts.Invoke(null, new object[] { pcSide, phoneSide, new Dictionary<string, object>(), new Dictionary<string, object>(), "SCU-TEST", "dev" });
            List<object> hosts2 = (List<object>)((Dictionary<string, object>)result2.GetType().GetField("Data").GetValue(result2))["ArchivedHosts"];
            Check(hosts.Count == 2 && hosts2.Count == 3 && hosts2.Contains("vitokng.club"),
                "Sync keeps the sites already searched for old giveaways (joined from both sides, never dropped)");
        }

        // ---- Sync merge: the newer quiz list wins, but never loses a prize the other device knows ----
        {
            MethodInfo mergeDicts = typeof(WirelessSyncService).GetMethod("MergeDicts", BindingFlags.NonPublic | BindingFlags.Static);
            Func<string, string, string, Dictionary<string, object>> quizSide = (scan, prizeA, prizeB) => new Dictionary<string, object> { { "Items", new List<object>() }, { "LastScan", scan }, { "Quizzes", new List<object> {
                new Dictionary<string, object> { { "Url", "https://community.skin.club/en/quizzes/a" }, { "Creator", "A" }, { "Status", "ended" }, { "PrizePool", prizeA } },
                new Dictionary<string, object> { { "Url", "https://community.skin.club/en/quizzes/b" }, { "Creator", "B" }, { "Status", "active" }, { "PrizePool", prizeB } } } } };
            Func<Dictionary<string, object>, Dictionary<string, object>, string> mergedPrizes = delegate(Dictionary<string, object> pc, Dictionary<string, object> phone)
            {
                object merged = mergeDicts.Invoke(null, new object[] { pc, phone, new Dictionary<string, object>(), new Dictionary<string, object>(), "SCU-TEST", "dev" });
                Dictionary<string, object> mergedData = (Dictionary<string, object>)merged.GetType().GetField("Data").GetValue(merged);
                return string.Join(",", ((List<object>)mergedData["Quizzes"]).Select(q => (string)((Dictionary<string, object>)q)["PrizePool"]).ToArray());
            };
            string older = "2026-12-20T10:00:00Z", newer = "2026-12-21T10:00:00Z";
            Check(mergedPrizes(quizSide(older, "Knife", "Old"), quizSide(newer, "-", "New")) == "Knife,New" &&
                  mergedPrizes(quizSide(newer, "-", "New"), quizSide(older, "Knife", "Old")) == "Knife,New",
                "Sync keeps a quiz prize only one device knows, and otherwise takes the newer list's");
        }

        // ---- The page design used since December 2026 (club-*), in several languages ----
        {
            string es = "<div class=\"club-tag club-tag--status-live\">Activos</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tiempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\" data-day=\"D\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">boletos restantes</span> <strong class=\"club-metadata__value\">792/1000</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participantes</span> <strong class=\"club-metadata__value\">27</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">bolsa de premios del sorteo $2,500</span></div>";
            string pt = "<div class=\"club-tag club-tag--status-live\">ao vivo</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\" data-day=\"D\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participantes</span> <strong class=\"club-metadata__value\">1,204</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">prêmio total do sorteio $2,000</span></div><p>Max 40 tickets: 5/40 per person</p>";
            string ar = "<div class=\"club-tag club-tag--status-red\">مغلقة</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">التذاكر المتبقية</span> <strong class=\"club-metadata__value\">631/1000</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">المشاركون</span> <strong class=\"club-metadata__value\">58</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">مجموع جوائز السحب $2,000</span></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Finding Dori\"><div class=\"club-table__cell\" role=\"cell\">1</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><div class=\"club-text-14-medium club-dotted-1\">Finding Dori</div></a></div><div class=\"club-table__cell\" role=\"cell\"><div class=\"club-skin-in-table\"><img src=\"a.png\"></div><div class=\"club-text-14-medium club-color-white\">★ Skeleton Knife</div><div class=\"club-text-14-600 club-color-primary\">Doppler (Factory New) Phase 2</div></div><div class=\"club-table__cell\" role=\"cell\"></div></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Just Joined\"><div class=\"club-table__cell\" role=\"cell\">2</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000001\"><div class=\"club-text-14-medium club-dotted-1\">Just Joined</div></a></div><div class=\"club-table__cell\" role=\"cell\"></div><div class=\"club-table__cell\" role=\"cell\"></div></div><div class=\"club-table__row\" role=\"row\" data-search-row=\"Five Tickets\"><div class=\"club-table__cell\" role=\"cell\">3</div><div class=\"club-table__cell\" role=\"cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000002\"><div class=\"club-text-14-medium club-dotted-1\">Five Tickets</div></a></div><div class=\"club-table__cell\" role=\"cell\"><div class=\"club-text-14-medium\">5</div></div><div class=\"club-table__cell\" role=\"cell\"></div></div>";
            string comingPage = "<div class=\"club-tag club-tag--status-comming\">soon</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">500/500</strong></li><div class=\"club-label club-label-lg\"> <span class=\"club-label__text\">giveaway prize pool $500</span></div>";
            ParseResult spanish = Scanner.ParsePage(es);
            Check(spanish.Status == "active" && spanish.Ticket == "792 / 1000" && spanish.Participants == "27" && spanish.Deadline == "JAN 7, 2099" && spanish.PrizePool == "2,500$",
                "New page design: tickets, participants, end date and prize pool are read in Spanish");
            ParseResult noLimit = Scanner.ParsePage(pt);
            Check(noLimit.Status == "active" && noLimit.Ticket == "-" && noLimit.Participants == "1204" && noLimit.PrizePool == "2,000$",
                "New page design: a giveaway without a ticket limit is active, with its participants and no invented tickets");
            ParseResult closed = Scanner.ParsePage(ar);
            Check(closed.Status == "ended" && closed.Deadline == "Ended" && closed.Ticket == "631 / 1000" && closed.Participants == "58",
                "New page design: a closed giveaway with tickets left is ended");
            Check(Scanner.ParsePage(comingPage).Status == "unknown", "New page design: a giveaway that has not started is not called active");
            List<GiveawayWinner> drawn = Scanner.ParseWinners(ar);
            Check(drawn.Count == 1 && drawn[0].SteamId == "76561190000000042" && drawn[0].Nickname == "Finding Dori" && drawn[0].Prize == "★ Skeleton Knife | Doppler (Factory New) Phase 2",
                "New page design: winners are read and people without a prize are skipped");
        }

        // ---- Creators added December 2026: a code without its leading zero, and a Thai page ----
        {
            ParseResult nerdzito = Scanner.ParsePage("<div class=\"club-tag club-tag--status-live\">ao vivo</div><span class=\"club-metadata__label\">tempo restante</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-12-20T23:59:00+00:00\"></strong><span class=\"club-label__text\">prêmio total do sorteio $1,500</span><div>usar código promocional</div><p>Recarregue seu saldo a partir de US$10 usando o código promocional</p><div>LP-NERDZITO-21126</div><a href=\"/link?utm_promo=LP-MBY4LRXCN4UE\">x</a>"), thai = Scanner.ParsePage("<div class=\"club-tag club-tag--status-live\">live</div><span class=\"club-metadata__label\">เวลาที่เหลือ</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-20T23:59:00+00:00\"></strong><span class=\"club-metadata__label\">ตั๋วที่เหลือ</span> <strong class=\"club-metadata__value\">350/350</strong><span class=\"club-label__text\">เงินรางวัลรวมกิจกรรม $700</span><p>เติมเงินเข้าบัญชีตั้งแต่ $5 ขึ้นไป ด้วยโค้ดโปรโมชัน</p><div>LP-LOVEBUP-011226</div>");
            Check(nerdzito.PromoCode == "LP-NERDZITO-21126" && GiveawayInfo.IsEntryCodeFor(nerdzito.PromoCode, "https://nerdzito.club/021126/") && nerdzito.MinimumDeposit == "10$" && nerdzito.Deadline == "DEC 20, 2099",
                "An entry code written without the date's leading zero is read, with its deposit");
            Check(thai.Status == "active" && thai.Ticket == "350 / 350" && thai.PromoCode == "LP-LOVEBUP-011226" && thai.MinimumDeposit == "5$" && thai.PrizePool == "700$",
                "A Thai giveaway page is read: tickets, code, deposit and prize pool");
        }

        // ---- Sync: the newest real page read wins, not the newest attempt ----
        {
            MethodInfo mergeDicts = typeof(WirelessSyncService).GetMethod("MergeDicts", BindingFlags.NonPublic | BindingFlags.Static);
            Func<string, string, string, string, Dictionary<string, object>> side = delegate(string ticket, string people, string read, string tried)
            {
                return new Dictionary<string, object> { { "Quizzes", new List<object>() }, { "Items", new List<object> { new Dictionary<string, object> {
                    { "Creator", "T" }, { "Url", "https://tarifa.club/011226/" }, { "Status", "active" }, { "Ticket", ticket }, { "Participants", people },
                    { "Deadline", "DEC 31, 2099" }, { "ReadAt", read }, { "LastChecked", tried } } } } };
            };
            Func<Dictionary<string, object>, Dictionary<string, object>, Dictionary<string, object>> sync = delegate(Dictionary<string, object> pc, Dictionary<string, object> phone)
            {
                object r = mergeDicts.Invoke(null, new object[] { pc, phone, new Dictionary<string, object>(), new Dictionary<string, object>(), "SCU-TEST", "dev" });
                return (Dictionary<string, object>)((List<object>)((Dictionary<string, object>)r.GetType().GetField("Data").GetValue(r))["Items"])[0];
            };
            string early = "2026-12-14T03:06:00Z", mid = "2026-12-14T12:00:00Z", late = "2026-12-14T15:09:00Z";
            Dictionary<string, object> kept = sync(side("383 / 1000", "46", mid, mid), side("585 / 1000", "30", early, late));
            Check((string)kept["Ticket"] == "383 / 1000" && (string)kept["Participants"] == "46" && (string)kept["ReadAt"] == mid,
                "Sync: an old phone number with a newer failed check does not overwrite the PC's number");
            Check((string)sync(side("585 / 1000", "30", early, late), side("383 / 1000", "46", mid, mid))["Ticket"] == "383 / 1000",
                "Sync: a newer phone read does update the PC");
            Check((string)sync(side("383 / 1000", "46", mid, mid), side("585 / 1000", null, null, late))["Ticket"] == "383 / 1000",
                "Sync: a phone still on an older version cannot overwrite a real read");
            Check((string)sync(side("-", "46", mid, mid), side("585 / 1000", null, early, late))["Ticket"] == "-",
                "Sync: an old ticket count does not come back once the page has none");

            GiveawayItem synced = new GiveawayItem { Creator = "T", Url = "https://tarifa.club/011226/", Status = "active", Ticket = "383 / 1000", ReadAt = late, LastChecked = late };
            AppData current = new AppData(); current.Items.Add(synced);
            AppData scanData = new AppData(); scanData.Items.Add(new GiveawayItem { Creator = "T", Url = synced.Url, Status = "active", Ticket = "585 / 1000", ReadAt = early, LastChecked = early });
            Scanner.ApplyScanResults(current, scanData);
            Check(synced.Ticket == "383 / 1000", "A scan that finishes after a sync does not undo the sync's newer number");
        }

        // ---- The site's empty 0/0 pages (19 Dec 2026): not a reading, and the entries they damaged come back ----
        {
            string emptyLive = "<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li><p>Minimum deposit 0$</p>", emptyRed = "<div class=\"club-tag club-tag--status-red\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>", noLimitZero = "<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">time left</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/0</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>", soldOutPage = "<div class=\"club-tag club-tag--status-live\">live</div><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">time left</span> <strong class=\"club-metadata__value\" data-countdown-short=\"2099-01-07T23:58:00+00:00\"></strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">tickets left</span> <strong class=\"club-metadata__value\">0/500</strong></li><li class=\"club-metadata-list__item\"><span class=\"club-metadata__label\">Participants</span> <strong class=\"club-metadata__value\">0</strong></li>";
            foreach (string html in new[] { emptyLive, emptyRed })
            {
                ParseResult e = Scanner.ParsePage(html);
                Check(e.EmptyPage && e.Status == "unknown" && e.Ticket == "-" && e.Participants == "-" && e.MinimumDeposit == "-" && Scanner.IsEmptyPage(html),
                    "Empty site page (0/0 tickets, no end date) is not read as a finished giveaway");
            }
            ParseResult z = Scanner.ParsePage(noLimitZero), s = Scanner.ParsePage(soldOutPage);
            Check(z.Status == "active" && z.Ticket == "-" && !z.EmptyPage && s.Status == "ended" && s.Ticket == "0 / 500",
                "0/0 with a real end date is a giveaway without a limit, and 0/500 is still sold out");

            Func<GiveawayItem> damaged = delegate { return new GiveawayItem { Creator = "T", Url = "https://tarifa.club/021226/", Status = "ended", Ticket = "0 / 0", Participants = "0",
                MinimumDeposit = "0$", PromoCode = "LP-T-021226", PrizePool = "2,500$", Deadline = "-", ReadAt = "2026-12-19T17:49:45Z", HistorySince = "2026-12-19T17:49:54Z", Joined = true, JoinedAt = "2026-12-10T00:00:00Z" }; };
            AppData broken = new AppData(); broken.Items.Add(damaged());
            broken.Items.Add(new GiveawayItem { Url = "https://a.club/010926/", Status = "ended", Ticket = "0 / 500", Deadline = "-" });
            broken.Items.Add(new GiveawayItem { Url = "https://b.club/010926/", Status = "ended", Ticket = "0 / 0", Deadline = "Ended" });
            bool repairedAny = GiveawayInfo.RepairEmptyReads(broken);
            GiveawayItem back = broken.Items[0];
            Check(repairedAny && back.Status == "active" && back.Ticket == "-" && back.MinimumDeposit == "-" && back.ReadAt == null && back.HistorySince == null &&
                  back.Joined && back.JoinedAt != null && back.PromoCode == "LP-T-021226" && back.PrizePool == "2,500$" &&
                  broken.Items[1].Status == "ended" && broken.Items[2].Status == "ended" && !GiveawayInfo.RepairEmptyReads(broken),
                "Giveaways ended by an empty site page go back to running and keep Joined, code and prize; finished ones stay finished");

            MethodInfo mergeDicts = typeof(WirelessSyncService).GetMethod("MergeDicts", BindingFlags.NonPublic | BindingFlags.Static);
            Func<bool, Dictionary<string, object>> one = delegate(bool bad)
            {
                return new Dictionary<string, object> { { "Quizzes", new List<object>() }, { "Items", new List<object> { new Dictionary<string, object> {
                    { "Creator", "T" }, { "Url", "https://tarifa.club/021226/" }, { "Status", bad ? "ended" : "active" }, { "Ticket", bad ? "0 / 0" : "672 / 1000" }, { "Participants", bad ? "0" : "41" },
                    { "MinimumDeposit", bad ? "0$" : "10$" }, { "Deadline", bad ? "-" : "JAN 7, 2099" }, { "HistorySince", bad ? "2026-12-19T17:49:54Z" : null },
                    { "ReadAt", bad ? "2026-12-19T17:49:45Z" : "2026-12-16T19:23:40Z" }, { "LastChecked", bad ? "2026-12-19T17:49:45Z" : "2026-12-16T19:23:40Z" } } } } };
            };
            foreach (bool pcBad in new[] { true, false })
            {
                object r = mergeDicts.Invoke(null, new object[] { one(pcBad), one(!pcBad), new Dictionary<string, object>(), new Dictionary<string, object>(), "SCU-TEST", "dev" });
                Dictionary<string, object> m = (Dictionary<string, object>)((List<object>)((Dictionary<string, object>)r.GetType().GetField("Data").GetValue(r))["Items"])[0];
                Check((string)m["Status"] == "active" && (string)m["Ticket"] == "672 / 1000" && (string)m["Participants"] == "41" && (string)m["MinimumDeposit"] == "10$" && (string)m["Deadline"] == "JAN 7, 2099" && m["HistorySince"] == null,
                    "Sync: the real numbers win over an empty site page (" + (pcBad ? "PC" : "phone") + " damaged)");
            }
        }

        // ---- One server behind all creator sites: a shared limit that slows down when the server struggles ----
        {
            ServerLimiter limiter = new ServerLimiter();
            int now = 0, peak = 0, done = 0;
            object counter = new object();
            List<Task> jobs = new List<Task>();
            for (int i = 0; i < 60; i++)
                jobs.Add(Task.Run(async delegate
                {
                    await limiter.EnterAsync();
                    lock (counter) { now++; peak = Math.Max(peak, now); }
                    await Task.Delay(5);
                    lock (counter) { now--; done++; }
                    limiter.Exit(false);
                }));
            bool finished = Task.WaitAll(jobs.ToArray(), 20000);
            Check(finished && done == 60 && peak <= ServerLimiter.MaxAtOnce && peak > 1 && limiter.Running == 0,
                "Server limit: 60 page checks all finish with at most 8 at the server at once");

            ServerLimiter slow = new ServerLimiter();
            DateTime t0 = new DateTime(2026, 12, 20, 0, 0, 0, DateTimeKind.Utc);
            for (int i = 0; i < 8; i++) slow.EnterAsync().Wait();
            bool first = slow.Exit(true, t0), sameMoment = slow.Exit(true, t0.AddSeconds(1));
            Check(first && !sameMoment && slow.Limit == 4, "Server limit: requests that fail together slow it down once, to half");
            slow.Exit(true, t0.AddSeconds(10)); slow.Exit(true, t0.AddSeconds(20));
            Check(slow.Limit == ServerLimiter.MinAtOnce && slow.Running == 4 && !slow.EnterAsync().IsCompleted,
                "Server limit: it never goes below 2, and new requests wait while too many are still running");
            for (int i = 0; i < 4; i++) slow.Exit(false, t0.AddSeconds(30));
            for (int i = 0; i < 100; i++) { Task turn = slow.EnterAsync(); if (turn.Wait(5000)) slow.Exit(false, t0.AddSeconds(40)); }
            Check(slow.Limit == ServerLimiter.MaxAtOnce, "Server limit: it returns to full speed after good answers");
            Check(ServerLimiter.ForServer("192.0.2.1") == ServerLimiter.ForServer("192.0.2.1") && ServerLimiter.ForServer("192.0.2.1") != ServerLimiter.ForServer("192.0.2.2") &&
                  ServerLimiter.ForUrlAsync("https://www.youtube.com/watch?v=1").Result == null && ServerLimiter.ForUrlAsync("https://steamcommunity.com/id/x").Result == null,
                "Server limit: sites at one address share it, and other websites are not affected");
        }

        // ---- Wins: a Steam name learns the Steam ID, so pages showing an older name still count ----
        {
            Func<string, string, GiveawayWinner> win = delegate(string id, string nick) { return new GiveawayWinner { SteamId = id, Nickname = nick, Prize = "AK-47 | Redline" }; };
            string me = "76561190000000042", other = "76561190000000077";
            List<GiveawayWinner> newName = new List<GiveawayWinner> { win(me, "Finding Dori"), win(other, "Someone") };
            List<GiveawayWinner> oldName = new List<GiveawayWinner> { win(me, "Old Name 2025") };
            string key = Scanner.IdentityKey("finding dori");
            string learned = Scanner.LearnSteamId(key, new[] { newName, oldName, null });
            Check(learned == me && Scanner.IsMine(oldName[0], key, learned) && !Scanner.IsMine(newName[1], key, learned) && !Scanner.IsWinFor(oldName[0], key),
                "Wins: a Steam name learns your Steam ID, so a page with an older Steam name still counts");
            Check(Scanner.LearnSteamId(key, new[] { newName, new List<GiveawayWinner> { win(other, "Finding Dori") } }) == null,
                "Wins: two accounts with the same Steam name are never guessed between");
            GiveawayItem checkedItem = new GiveawayItem { Url = "https://a.club/010926/", WinIdentity = Scanner.IdentityWithLearnedId(key, me) };
            Check(Scanner.StoredLearnedId(key, new[] { new GiveawayItem { WinIdentity = key }, checkedItem }) == me &&
                  Scanner.StoredLearnedId(Scanner.IdentityKey("someone else"), new[] { checkedItem }) == null,
                "Wins: the learned Steam ID is kept with the checked pages, only for the same name");
            Check(Scanner.KeepPrizeDetail("M4A1-S | Glitched Paint (Minimal Wear)", "M4A1-S | Glitched Paint") == "M4A1-S | Glitched Paint (Minimal Wear)" &&
                  Scanner.KeepPrizeDetail("AK-47 | Redline", "M4A1-S | Glitched Paint") == "M4A1-S | Glitched Paint" && Scanner.KeepPrizeDetail("AK-47 | Redline", "") == "",
                "Wins: a re-check keeps the skin condition saved earlier");
            Dictionary<string, object> pcWin = new Dictionary<string, object> { { "WonPrize", "M4A1-S | Glitched Paint (Minimal Wear)" }, { "ResultsCheckedAt", "2026-11-20T00:00:00Z" }, { "WinIdentity", "id:1" } };
            Dictionary<string, object> phoneWin = new Dictionary<string, object> { { "WonPrize", "M4A1-S | Glitched Paint" }, { "ResultsCheckedAt", "2026-12-17T00:00:00Z" }, { "WinIdentity", "id:1" } };
            Dictionary<string, object> a1 = new Dictionary<string, object>(pcWin), a2 = new Dictionary<string, object>(phoneWin);
            WirelessSyncService.ApplyWinResult(a1, phoneWin);
            WirelessSyncService.ApplyWinResult(a2, pcWin);
            Check((string)a1["WonPrize"] == "M4A1-S | Glitched Paint (Minimal Wear)" && (string)a2["WonPrize"] == "M4A1-S | Glitched Paint (Minimal Wear)",
                "Sync: a newer re-check without the skin condition does not shorten the other device's prize");
        }

        // ---- Wins: free coins count, a name is known from taking part, and each Steam profile keeps its wins ----
        {
            string coinPage = "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Finding Dori (music)</div></a></div><div class=\"club-table__cell\"><svg><use xlink:href=\"main.stack.svg#image-club-coin\"></use></svg><div class=\"club-text-14-medium\">500</div><div class=\"club-text-14-600\">free coins</div></div><div class=\"club-table__cell\"></div></div><div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000077\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div><div class=\"club-table__cell\"></div><div class=\"club-table__cell\"></div></div>", tookPart = "<div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000042\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Finding Dori</div></a></div><div class=\"club-table__cell\"></div><div class=\"club-table__cell\"></div></div><div class=\"club-table__row\" role=\"row\"><div class=\"club-table__cell\">8</div><div class=\"club-table__cell\"><a href=\"https://steamcommunity.com/profiles/76561190000000077\"><svg><use xlink:href=\"main.stack.svg#image-club-steam\"></use></svg><div class=\"club-text-14-medium club-dotted-1\">Someone</div></a></div><div class=\"club-table__cell\"><div class=\"club-text-14-medium\">5</div></div><div class=\"club-table__cell\"></div></div>";
            string me = "76561190000000042", other = "76561190000000077", key = Scanner.IdentityKey("Finding Dori");
            List<GiveawayWinner> coins = Scanner.ParseWinners(coinPage);
            Check(coins.Count == 1 && coins[0].SteamId == me && coins[0].Prize == "500 free coins", "Wins: a free coins prize counts as a win");
            Check(Scanner.ParseWinners(tookPart).Count == 0, "Wins: people who only took part, or show tickets, are not winners");
            Check(Scanner.OnlyId(Scanner.SteamIdsNamed(tookPart, key).Concat(Scanner.SteamIdsNamed(coinPage, key))) == me &&
                  Scanner.IsMine(coins[0], key, me) && !Scanner.IsMine(coins[0], key, null) && Scanner.OnlyId(new[] { me, other, me }) == null,
                "Wins: a name seen only as a participant still finds the account, never guessing between two");
            Check(Scanner.StoredLearnedId(key, new[] { new GiveawayItem { WinIdentity = key + "#id:" + me } }) == me && Scanner.IdentityWithLearnedId("id:" + me, null) != "id:" + me,
                "Wins: IDs saved by earlier versions are kept, and pages checked by them are read again once");

            GiveawayItem item = new GiveawayItem { Url = "https://a.club/010926/", WonPrize = "AK-47 | Redline (Minimal Wear)", ResultsCheckedAt = "2026-12-01T00:00:00Z", WinIdentity = "id:" + other };
            string mine = Scanner.IdentityWithLearnedId(key, me);
            Scanner.SwitchProfile(item, mine);
            bool hidden = item.WonPrize == "" && item.WinIdentity != mine && item.ResultsCheckedAt == null;
            Scanner.SwitchProfile(item, mine);
            item.WonPrize = "500 free coins"; item.WinIdentity = mine;
            Scanner.SwitchProfile(item, "id:" + other + "#2");
            bool back = item.WonPrize == "AK-47 | Redline (Minimal Wear)";
            Scanner.SwitchProfile(item, "id:" + me + "#2");
            Check(hidden && back && item.WonPrize == "500 free coins", "Wins: changing the Steam profile and back keeps both profiles' wins, with the skin condition");
            GiveawayItem named = new GiveawayItem { WonPrize = "AK-47 | Redline", WinIdentity = key };
            Scanner.SwitchProfile(named, mine);
            Check(named.WonPrize == "AK-47 | Redline" && named.ProfileWins == null, "Wins: learning the Steam ID of a name is not a profile change");

            Func<string, string, string, Dictionary<string, object>> side = delegate(string id, string prize, string when) { return new Dictionary<string, object> { { "WonPrize", prize }, { "ResultsCheckedAt", when }, { "WinIdentity", "id:" + id }, { "ProfileWins", null } }; };
            Dictionary<string, object> pc = side(me, "500 free coins", "2026-12-20T00:00:00Z"), phone = side(other, "AK-47 | Redline", "2026-12-01T00:00:00Z");
            Dictionary<string, object> s1 = new Dictionary<string, object>(pc), s2 = new Dictionary<string, object>(phone);
            WirelessSyncService.ApplyWinResult(s1, phone); WirelessSyncService.ApplyWinResult(s2, pc);
            Check((string)s1["WonPrize"] == "500 free coins" && (string)s2["WonPrize"] == "500 free coins" &&
                  Scanner.ProfileWin((string)s1["ProfileWins"], "id:" + other) == "AK-47 | Redline" && Scanner.ProfileWin((string)s2["ProfileWins"], "id:" + other) == "AK-47 | Redline",
                "Sync: devices set to different Steam profiles keep both profiles' wins");
        }

        // ---- Sync merge: the same protections as a scan ----
        Dictionary<string, object> pcEnded = new Dictionary<string, object> { { "Status", "ended" }, { "Deadline", "Ended" }, { "HistorySince", "2026-11-01T00:00:00Z" } };
        Dictionary<string, object> phoneActive = new Dictionary<string, object> { { "Status", "active" }, { "Deadline", "-" }, { "HistorySince", null } };
        WirelessSyncService.ApplyStatusGuards(phoneActive, pcEnded);
        Check((string)phoneActive["Status"] == "ended" && (string)phoneActive["HistorySince"] == "2026-11-01T00:00:00Z",
            "Sync: a newer check without a future deadline does not reopen an ended giveaway");
        Dictionary<string, object> phoneUnknown = new Dictionary<string, object> { { "Status", "unknown" }, { "Deadline", "-" }, { "HistorySince", null } };
        WirelessSyncService.ApplyStatusGuards(phoneUnknown, new Dictionary<string, object> { { "Status", "active" }, { "Deadline", "DEC 31, 2099" }, { "HistorySince", null } });
        Check((string)phoneUnknown["Status"] == "active" && (string)phoneUnknown["Deadline"] == "DEC 31, 2099", "Sync: an unclassified newer check does not hide a known status");
        Dictionary<string, object> extended = new Dictionary<string, object> { { "Status", "active" }, { "Deadline", "DEC 31, 2099" }, { "HistorySince", null } };
        WirelessSyncService.ApplyStatusGuards(extended, pcEnded);
        Check((string)extended["Status"] == "active", "Sync: an extended giveaway with a future deadline is reopened");
        Dictionary<string, object> noResult = new Dictionary<string, object> { { "WonPrize", null }, { "ResultsCheckedAt", null }, { "WinIdentity", null } };
        WirelessSyncService.ApplyWinResult(noResult, new Dictionary<string, object> { { "WonPrize", "AK-47 | Redline" }, { "ResultsCheckedAt", "2026-12-01T00:00:00Z" }, { "WinIdentity", "id:1" } });
        Check((string)noResult["WonPrize"] == "AK-47 | Redline", "Sync: a win found on the other device is kept");

        // ---- Sync authentication: Wi-Fi needs the QR token, a USB cable (loopback) does not ----
        using (WirelessSyncService sync = new WirelessSyncService())
        {
            sync.StartServer();
            if (sync.IsListening)
            {
                Func<string, string, int> post = delegate(string host, string token)
                {
                    HttpWebRequest req = (HttpWebRequest)WebRequest.Create("http://" + host + ":" + WirelessSyncService.DefaultPort + "/sync");
                    req.Method = "POST";
                    req.ContentType = "application/json";
                    if (token != null) req.Headers["X-Sync-Token"] = token;
                    byte[] body = System.Text.Encoding.UTF8.GetBytes("{\"UserId\":\"" + sync.ActiveProfile.UserId + "\",\"AppData\":{\"Items\":[],\"Quizzes\":[]}}");
                    using (Stream s = req.GetRequestStream()) s.Write(body, 0, body.Length);
                    try { using (HttpWebResponse r = (HttpWebResponse)req.GetResponse()) return (int)r.StatusCode; }
                    catch (WebException wex) { return wex.Response == null ? -1 : (int)((HttpWebResponse)wex.Response).StatusCode; }
                };
                Check(post("127.0.0.1", null) == 200, "Sync over a USB cable (loopback) works without the QR token");
                string lan = WirelessSyncService.LocalIpv4Addresses().FirstOrDefault();
                if (lan != null)
                {
                    Check(post(lan, null) == 403, "Sync over Wi-Fi without the QR token is refused");
                    Check(post(lan, "wrong") == 403, "Sync over Wi-Fi with a wrong token is refused");
                    Check(post(lan, sync.Config.PairToken) == 200, "Sync over Wi-Fi with the QR token works");
                }
                HttpWebRequest qr = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:" + WirelessSyncService.DefaultPort + "/qr");
                int qrStatus;
                try { using (HttpWebResponse r = (HttpWebResponse)qr.GetResponse()) qrStatus = (int)r.StatusCode; }
                catch (WebException wex) { qrStatus = wex.Response == null ? -1 : (int)((HttpWebResponse)wex.Response).StatusCode; }
                Check(qrStatus == 404, "The pairing token is not served to the network (no /qr endpoint)");
            }
            sync.StopServer();
        }

        CheckDialogLayout(new SettingsForm(), "Settings dialog");
        CheckDialogLayout(new AddLinkForm(), "Add link dialog");
        CheckTableScrollBars();
        CheckWonColumns();
        CheckSkinConditions();
        CheckStartWithWindows();

        // Closing the window keeps the app running in the tray; Exit in the tray menu really closes it.
        // (Last, because exiting shuts the browser manager down for the rest of the process.)
        AppData trayData = new AppData();
        MainForm trayForm = new MainForm(trayData, false);
        trayForm.Show();
        Application.DoEvents();
        Call(trayForm, "BuildTray");
        NotifyIcon trayIcon = (NotifyIcon)Field(trayForm, "tray");
        ContextMenuStrip trayMenu = trayIcon.ContextMenuStrip;
        string[] trayItems = trayMenu.Items.Cast<ToolStripItem>().Where(i => !(i is ToolStripSeparator)).Select(i => i.Text).ToArray();
        Check(trayIcon.Visible && trayIcon.Icon != null && string.Join("|", trayItems) == "Open SkinClub GW Finder|Deep Search|Refresh|Joined giveaways|Exit",
            "Tray icon offers Open, Deep Search, Refresh, Joined giveaways and Exit");
        trayForm.Close();
        Application.DoEvents();
        Check(!trayForm.IsDisposed && !trayForm.Visible, "Closing the window hides the app to the tray instead of exiting");
        Call(trayForm, "ShowJoined");
        Application.DoEvents();
        Check(trayForm.Visible && ((DataGridView)Field(trayForm, "grid")).Visible && (bool)Field(trayForm, "showingJoined"), "Joined giveaways in the tray menu opens the window on Joined");
        Call(trayForm, "ExitApp");
        Application.DoEvents();
        Check(trayForm.IsDisposed && !trayIcon.Visible, "Exit in the tray menu closes the app and removes the tray icon");
        Check(Ui.AppIcon != null && Ui.AppIcon.Width > 0, "The app icon is embedded in the exe");

        Console.WriteLine(checks + " checks passed. Artifacts: " + folder);
    }
}

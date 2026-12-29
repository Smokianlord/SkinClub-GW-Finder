using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace SkinClubGiveawayDesktop
{
    public static class DataStore
    {
        public static readonly string DataDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "SkinClub GW Finder");
        public static readonly string DataFile = Path.Combine(DataDir, "data.json");
        private static readonly object FileLock = new object();

        // Set by Load when the saved list was damaged or missing and had to be restored; shown once by the window.
        public static string RestoreNote { get; private set; }

        public static AppData Load()
        {
            Directory.CreateDirectory(DataDir);
            RestoreNote = null;
            if (!File.Exists(DataFile + ".bak")) ImportOldDataIfPresent();
            bool exists = File.Exists(DataFile);
            // A file that is only locked by another program throws here: it is not damaged, so it must not be
            // replaced (see Program.Main).
            AppData data = exists ? Parse(SafeFile.ReadPatiently(DataFile)) : null;
            if (data == null)
            {
                // Preserve unreadable data for recovery, then go back to the newest backup that can be read.
                if (exists) SafeFile.KeepDamagedCopy(DataFile);
                DateTime saved;
                data = LoadNewestBackup(out saved);
                if (data != null)
                    RestoreNote = "Your saved list was damaged or missing; it was restored from the backup of " +
                        saved.ToString("MMM d, h:mm tt", System.Globalization.CultureInfo.InvariantCulture);
                else
                {
                    if (exists) RestoreNote = "Your saved list could not be read and no backup was found; a copy of the file was kept";
                    data = DefaultData();
                }
                if (RestoreNote != null) ActivityLog.Write("WARN", RestoreNote);
                // Removed first, so that saving does not put the damaged file in the backup's place.
                if (exists) File.Delete(DataFile);
                Save(data);
            }
            try { if (CleanAndRepair(data)) Save(data); }
            catch (Exception ex) { Diag.Swallow("Repairing saved entries (the list is kept as it was)", ex); }
            return data;
        }

        // Null when the text is not a saved list (cut short, filled with zeros, not JSON).
        private static AppData Parse(string json)
        {
            try
            {
                JavaScriptSerializer js = new JavaScriptSerializer();
                js.MaxJsonLength = int.MaxValue;
                return js.Deserialize<AppData>(json);
            }
            catch (Exception ex)
            {
                Diag.Swallow("Reading a saved list", ex);
                return null;
            }
        }

        // The previous save (data.json.bak), else the newest copy made before a sync.
        private static AppData LoadNewestBackup(out DateTime saved)
        {
            List<FileInfo> files = new List<FileInfo>();
            if (File.Exists(DataFile + ".bak")) files.Add(new FileInfo(DataFile + ".bak"));
            DirectoryInfo folder = new DirectoryInfo(Path.Combine(DataDir, "backups"));
            if (folder.Exists)
                files.AddRange(folder.GetFiles("data.json.sync-*.bak").OrderByDescending(delegate(FileInfo f) { return f.LastWriteTimeUtc; }));
            foreach (FileInfo file in files)
            {
                try
                {
                    AppData data = Parse(SafeFile.ReadPatiently(file.FullName));
                    if (data == null || data.Items == null || data.Items.Count == 0) continue;
                    saved = file.LastWriteTime;
                    return data;
                }
                catch (Exception ex) { Diag.Swallow("Reading the backup " + file.Name, ex); }
            }
            saved = DateTime.MinValue;
            return null;
        }

        // Fixes entries saved by older versions. True when the list changed and should be saved.
        private static bool CleanAndRepair(AppData data)
        {
            if (data.Items == null) data.Items = new List<GiveawayItem>();
            if (data.Quizzes == null) data.Quizzes = new List<GiveawayItem>();
            data.Quizzes.RemoveAll(delegate(GiveawayItem quiz) { return quiz == null || string.IsNullOrWhiteSpace(quiz.Url); });
            data.Items.RemoveAll(delegate(GiveawayItem item) { return item == null || string.IsNullOrWhiteSpace(item.Url); });
            bool normalized = false;
            foreach (GiveawayItem item in data.Items)
            {
                if (item == null) continue;
                string promo = (item.PromoCode ?? "").Trim();
                string upper = promo.ToUpperInvariant();
                if (upper == "SKIN" || upper == "CLUB" || upper == "BONUS" ||
                    upper == "PRIZE" || upper == "POOL" || upper == "DISCOUNT" ||
                    upper == "PROMO" || upper == "PROMOCODE" || upper == "CODE")
                    item.PromoCode = "-";
                // Older builds saved deposits as "$10", "US$10" and so on; show them all as "10$".
                string deposit = Scanner.UsdAmount(item.MinimumDeposit);
                if (deposit != (item.MinimumDeposit ?? "")) { item.MinimumDeposit = deposit; normalized = true; }
            }

            // Repair metadata contaminated by the old concurrent Chromium/CDP race, and entry
            // codes overwritten by an ended page's unrelated code (see GiveawayInfo). Keep a
            // one-time copy of the file before the first repair so nothing is lost.
            bool emptyReads = GiveawayInfo.RepairEmptyReads(data);
            string beforeEmptyRepair = DataFile + ".before-empty-page-repair";
            if (emptyReads && !File.Exists(beforeEmptyRepair)) File.Copy(DataFile, beforeEmptyRepair, false);
            bool repaired = GiveawayInfo.RepairEntryCodes(data);
            string beforeRepair = DataFile + ".before-code-repair";
            if (repaired && !File.Exists(beforeRepair)) File.Copy(DataFile, beforeRepair, false);
            if (data.ArchivedHosts == null) data.ArchivedHosts = new List<string>();
            return repaired || normalized || emptyReads;
        }

        // History is never trimmed: every giveaway found (including old ones from the History tab's one-time search) is kept.
        public static void Save(AppData data)
        {
            lock (FileLock)
            {
                Directory.CreateDirectory(DataDir);
                JavaScriptSerializer js = new JavaScriptSerializer();
                js.MaxJsonLength = int.MaxValue;
                string json = js.Serialize(data);
                SafeFile.Write(DataFile, json, Encoding.UTF8);
            }
        }

        private static void ImportOldDataIfPresent()
        {
            if (File.Exists(DataFile)) return;
            try
            {
                // Migrate data from older builds after the app was renamed.
                string legacyDir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "SkinClub Giveaway Dashboard");
                string legacyFile = Path.Combine(legacyDir, "data.json");
                if (File.Exists(legacyFile))
                {
                    File.Copy(legacyFile, DataFile, false);
                    return;
                }

                string old = Path.Combine(Application.StartupPath, "data.json");
                if (File.Exists(old)) File.Copy(old, DataFile, false);
            }
            catch (Exception swallowed) { Diag.Swallow("Importing data from an older version", swallowed); }
        }

        private static AppData DefaultData()
        {
            AppData d = new AppData();
            AddSeed(d, "Jon Sandman", "https://jonsandman.club/010926/");
            AddSeed(d, "McNasty", "https://mcnasty.club/010826/");
            AddSeed(d, "Blarg", "https://blarg.club/010826/");
            AddSeed(d, "ErycTriceps", "https://eryctriceps.club/010826/");
            AddSeed(d, "Joaco", "https://joaco.club/010826/");
            return d;
        }

        private static void AddSeed(AppData d, string creator, string url)
        {
            d.Items.Add(new GiveawayItem
            {
                Creator = creator,
                Url = url,
                Status = "unknown",
                Ticket = "-",
                PromoCode = "-",
                MinimumDeposit = "-",
                Deadline = "-",
                Source = "seed"
            });
        }
    }
}

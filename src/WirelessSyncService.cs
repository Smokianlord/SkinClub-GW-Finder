using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace SkinClubGiveawayDesktop
{
    public class SyncUserProfile
    {
        public string UserId { get; set; }
        public string DisplayName { get; set; }
        public bool IsPrimaryPc { get; set; }
        public string CreatedAt { get; set; }
    }

    public class SyncProfilesConfig
    {
        public string ActiveUserId { get; set; }
        public string DeviceId { get; set; }
        public string PairToken { get; set; }
        public List<SyncUserProfile> Profiles { get; set; }
    }

    internal class DictMergeResult
    {
        public Dictionary<string, object> Data;
        public Dictionary<string, object> Edits;
        public bool PcChanged;
        public int AddedFromMobile;
        public int UpdatedCount;
    }

    public sealed class WirelessSyncService : IDisposable
    {
        public const int DefaultPort = 47821;
        private static readonly string AppVersion = typeof(WirelessSyncService).Assembly.GetName().Version.ToString(3);

        public static string BaseDataDir { get { return DataStore.DataDir; } }
        public static string ProfilesFile { get { return Path.Combine(BaseDataDir, "sync-profiles.json"); } }
        public static string PrimarySyncStateFile { get { return Path.Combine(BaseDataDir, "sync-state.json"); } }
        public static string PrimaryPendingFile { get { return Path.Combine(BaseDataDir, "pending-mobile-sync.json"); } }
        public static string BackupDir { get { return Path.Combine(BaseDataDir, "backups"); } }
        public static string UsersDir { get { return Path.Combine(BaseDataDir, "users"); } }

        private readonly object stateLock = new object();
        private TcpListener listener;
        private CancellationTokenSource cts;
        private Func<AppData> getLivePrimary;
        private Action<AppData> applyLivePrimary;
        private Action<Action> uiMarshal;

        public SyncProfilesConfig Config { get; private set; }
        public bool AllowLegacyFirstMigration { get; set; }
        public bool IsListening { get { return listener != null; } }
        public string LastListenError { get; private set; }
        public string LastSyncSummary { get; private set; }
        public DateTime? LastSyncUtc { get; private set; }

        public event Action<string> OnLog;
        public event Action OnStateChanged;

        public WirelessSyncService()
        {
            AllowLegacyFirstMigration = true;
            LastSyncSummary = "Not synced yet in this session";
            LoadOrInitProfiles();
        }

        public void AttachUiHost(Func<AppData> getPrimary, Action<AppData> applyPrimary, Action<Action> marshalToUi)
        {
            getLivePrimary = getPrimary;
            applyLivePrimary = applyPrimary;
            uiMarshal = marshalToUi;
        }

        public SyncUserProfile ActiveProfile
        {
            get
            {
                lock (stateLock)
                {
                    if (Config == null || Config.Profiles == null || Config.Profiles.Count == 0)
                        LoadOrInitProfiles();
                    SyncUserProfile p = Config.Profiles.FirstOrDefault(delegate(SyncUserProfile x) { return x.UserId == Config.ActiveUserId; });
                    return p ?? Config.Profiles[0];
                }
            }
        }

        private static JavaScriptSerializer MakeSerializer()
        {
            JavaScriptSerializer js = new JavaScriptSerializer();
            js.MaxJsonLength = int.MaxValue;
            return js;
        }

        private static string NewShortId(string prefix, int hexChars)
        {
            byte[] buf = new byte[8];
            using (RNGCryptoServiceProvider rng = new RNGCryptoServiceProvider()) rng.GetBytes(buf);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < buf.Length; i++) sb.Append(buf[i].ToString("X2"));
            return prefix + "-" + sb.ToString().Substring(0, hexChars);
        }

        private void LoadOrInitProfiles()
        {
            lock (stateLock)
            {
                Directory.CreateDirectory(BaseDataDir);
                if (File.Exists(ProfilesFile))
                {
                    try
                    {
                        string raw = File.ReadAllText(ProfilesFile, Encoding.UTF8).TrimStart('\uFEFF');
                        SyncProfilesConfig loaded = MakeSerializer().Deserialize<SyncProfilesConfig>(raw);
                        if (loaded != null && loaded.Profiles != null && loaded.Profiles.Count > 0)
                        {
                            if (string.IsNullOrWhiteSpace(loaded.DeviceId)) loaded.DeviceId = NewShortId("PC", 8);
                            if (string.IsNullOrWhiteSpace(loaded.PairToken)) loaded.PairToken = NewShortId("TK", 12).Replace("-", "");
                            if (string.IsNullOrWhiteSpace(loaded.ActiveUserId)) loaded.ActiveUserId = loaded.Profiles[0].UserId;
                            Config = loaded;
                            return;
                        }
                    }
                    catch { }
                }

                string primaryId = NewShortId("SCU", 8);
                Config = new SyncProfilesConfig
                {
                    ActiveUserId = primaryId,
                    DeviceId = NewShortId("PC", 8),
                    PairToken = NewShortId("TK", 12).Replace("-", ""),
                    Profiles = new List<SyncUserProfile>
                    {
                        new SyncUserProfile
                        {
                            UserId = primaryId,
                            DisplayName = string.IsNullOrWhiteSpace(Environment.UserName) ? "Primary PC User" : Environment.UserName,
                            IsPrimaryPc = true,
                            CreatedAt = DateTime.UtcNow.ToString("o")
                        }
                    }
                };
                SaveProfiles();
            }
        }

        private void SaveProfiles()
        {
            lock (stateLock)
            {
                WriteStringAtomic(ProfilesFile, MakeSerializer().Serialize(Config));
            }
        }

        public SyncUserProfile CreateProfile(string displayName)
        {
            string clean = string.IsNullOrWhiteSpace(displayName) ? ("User " + (Config.Profiles.Count + 1)) : displayName.Trim();
            SyncUserProfile p = new SyncUserProfile
            {
                UserId = NewShortId("SCU", 8),
                DisplayName = clean,
                IsPrimaryPc = false,
                CreatedAt = DateTime.UtcNow.ToString("o")
            };
            lock (stateLock)
            {
                Config.Profiles.Add(p);
                Config.ActiveUserId = p.UserId;
                SaveProfiles();
            }
            Log("Created user profile: " + p.DisplayName + " (" + p.UserId + ")");
            RaiseStateChanged();
            return p;
        }

        public void SwitchActiveProfile(string userId)
        {
            lock (stateLock)
            {
                if (string.Equals(Config.ActiveUserId, userId, StringComparison.OrdinalIgnoreCase)) return;
                if (!Config.Profiles.Any(delegate(SyncUserProfile p) { return p.UserId == userId; })) return;
                Config.ActiveUserId = userId;
                SaveProfiles();
            }
            RaiseStateChanged();
        }

        public void RenameActiveProfile(string name)
        {
            if (string.IsNullOrWhiteSpace(name)) return;
            lock (stateLock)
            {
                SyncUserProfile p = ActiveProfile;
                p.DisplayName = name.Trim();
                SaveProfiles();
            }
            RaiseStateChanged();
        }

        public void RotateToken()
        {
            lock (stateLock)
            {
                Config.PairToken = NewShortId("TK", 12).Replace("-", "");
                SaveProfiles();
            }
            Log("Generated a new QR pairing secret.");
            RaiseStateChanged();
        }

        public static List<string> LocalIpv4Addresses()
        {
            List<string> ips = new List<string>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback ||
                        ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel) continue;
                    string desc = (ni.Description ?? "") + " " + (ni.Name ?? "");
                    if (desc.IndexOf("Virtual", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        desc.IndexOf("VMware", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        desc.IndexOf("VirtualBox", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        desc.IndexOf("WSL", StringComparison.OrdinalIgnoreCase) >= 0) continue;

                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = ua.Address.ToString();
                        if (ip.StartsWith("127.") || ip.StartsWith("169.254.")) continue;
                        ips.Add(ip);
                    }
                }
            }
            catch { }
            return ips.Distinct().ToList();
        }

        public string BuildQrPayloadJson()
        {
            SyncUserProfile p = ActiveProfile;
            List<string> urls = LocalIpv4Addresses().Select(delegate(string ip) { return "http://" + ip + ":" + DefaultPort; }).ToList();
            if (urls.Count == 0) urls.Add("http://127.0.0.1:" + DefaultPort);
            Dictionary<string, object> obj = new Dictionary<string, object>
            {
                { "v", 2 },
                { "kind", "skinclub-gw-sync" },
                { "userId", p.UserId },
                { "userName", p.DisplayName },
                { "deviceId", Config.DeviceId },
                { "token", Config.PairToken },
                { "urls", urls },
                { "port", DefaultPort }
            };
            return MakeSerializer().Serialize(obj);
        }

        public string BuildApkDownloadUrl()
        {
            string ip = LocalIpv4Addresses().FirstOrDefault() ?? "127.0.0.1";
            return "http://" + ip + ":" + DefaultPort + "/download";
        }

        public static string ResolveApkPath()
        {
            string besideExe = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "SkinClubGWFinder-Mobile.apk");
            if (File.Exists(besideExe)) return besideExe;
            string repoMobileRelease = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, @"mobile\app\build\outputs\apk\release\app-release.apk");
            if (File.Exists(repoMobileRelease)) return repoMobileRelease;
            string repoMobileDebug = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, @"mobile\app\build\outputs\apk\debug\app-debug.apk");
            if (File.Exists(repoMobileDebug)) return repoMobileDebug;
            return besideExe;
        }

        public void StartServer()
        {
            if (listener != null) return;
            try
            {
                cts = new CancellationTokenSource();
                listener = new TcpListener(IPAddress.Any, DefaultPort);
                listener.Start();
                LastListenError = null;
                Log("Wireless QR Sync listening on 0.0.0.0:" + DefaultPort);
                Task.Run(delegate { return AcceptLoopAsync(cts.Token); });
                RaiseStateChanged();
            }
            catch (Exception ex)
            {
                LastListenError = ex.Message;
                try { if (listener != null) listener.Stop(); } catch { }
                listener = null;
                Log("Port " + DefaultPort + " busy/unavailable: " + ex.Message);
                RaiseStateChanged();
            }
        }

        public void StopServer()
        {
            try { if (cts != null) cts.Cancel(); } catch { }
            try { if (listener != null) listener.Stop(); } catch { }
            listener = null;
        }

        public void RecordPrimaryJoinedEdit(string url, bool joined)
        {
            try
            {
                string key = GiveawayKey(url);
                if (string.IsNullOrEmpty(key)) return;
                SyncUserProfile primary = Config.Profiles.FirstOrDefault(delegate(SyncUserProfile x) { return x.IsPrimaryPc; }) ?? ActiveProfile;
                string stateFile = SyncStateFileFor(primary);
                lock (stateLock)
                {
                    Dictionary<string, object> state = ReadJsonDict(stateFile) ?? new Dictionary<string, object>();
                    Dictionary<string, object> edits = (state.ContainsKey("JoinedEdits") ? state["JoinedEdits"] as Dictionary<string, object> : null)
                        ?? new Dictionary<string, object>();
                    edits[key] = new Dictionary<string, object>
                    {
                        { "Joined", joined },
                        { "UpdatedAt", DateTime.UtcNow.ToString("o") }
                    };
                    state["UserId"] = primary.UserId;
                    state["JoinedEdits"] = edits;
                    WriteStringAtomic(stateFile, MakeSerializer().Serialize(state));
                }
            }
            catch { }
        }

        public void AbsorbPendingMobileSyncIfPresent()
        {
            if (!File.Exists(PrimaryPendingFile) || getLivePrimary == null || applyLivePrimary == null) return;
            try
            {
                Dictionary<string, object> pend = ReadJsonDict(PrimaryPendingFile);
                if (pend != null && pend.ContainsKey("AppData"))
                {
                    SyncUserProfile primary = Config.Profiles.FirstOrDefault(delegate(SyncUserProfile x) { return x.IsPrimaryPc; }) ?? ActiveProfile;
                    ProcessSyncPayload(primary.UserId, primary.DisplayName, pend, "Pending Queue Merge", false);
                }
                if (File.Exists(PrimaryPendingFile)) File.Delete(PrimaryPendingFile);
            }
            catch (Exception ex)
            {
                Log("Pending queue merge skipped: " + ex.Message);
            }
        }

        public Tuple<int, int, int> GetProfileStats(SyncUserProfile p, AppData livePrimaryIfLoaded)
        {
            if (p != null && p.IsPrimaryPc && livePrimaryIfLoaded != null)
            {
                int iCount = livePrimaryIfLoaded.Items == null ? 0 : livePrimaryIfLoaded.Items.Count;
                int qCount = livePrimaryIfLoaded.Quizzes == null ? 0 : livePrimaryIfLoaded.Quizzes.Count;
                int jCount = livePrimaryIfLoaded.Items == null ? 0 : livePrimaryIfLoaded.Items.Count(delegate(GiveawayItem x) { return x != null && x.Joined; });
                return Tuple.Create(iCount, qCount, jCount);
            }
            Dictionary<string, object> d = ReadJsonDict(DataFileFor(p));
            if (d == null) return Tuple.Create(0, 0, 0);
            List<Dictionary<string, object>> items = ExtractList(d, "Items");
            List<Dictionary<string, object>> quizzes = ExtractList(d, "Quizzes");
            int joined = items.Count(delegate(Dictionary<string, object> x) { return AsBool(x, "Joined"); });
            return Tuple.Create(items.Count, quizzes.Count, joined);
        }

        private async Task AcceptLoopAsync(CancellationToken token)
        {
            while (!token.IsCancellationRequested && listener != null)
            {
                bool backoff = false;
                try
                {
                    TcpClient client = await listener.AcceptTcpClientAsync();
                    Task ignored = Task.Run(delegate { return HandleClientAsync(client); });
                }
                catch
                {
                    if (token.IsCancellationRequested) break;
                    backoff = true;
                }
                if (backoff) await Task.Delay(200);
            }
        }

        private async Task HandleClientAsync(TcpClient client)
        {
            using (client)
            {
                client.ReceiveTimeout = 15000;
                client.SendTimeout = 15000;
                // A phone on a USB cable reaches the PC through adb reverse, which arrives on loopback.
                IPEndPoint remote = client.Client.RemoteEndPoint as IPEndPoint;
                bool fromLoopback = remote != null && IPAddress.IsLoopback(remote.Address);
                NetworkStream stream = client.GetStream();
                string method, path, body;
                Dictionary<string, string> headers;
                if (!ReadHttpRequest(stream, out method, out path, out headers, out body)) return;

                string errMsg = null;
                try
                {
                    if (method == "GET" && path == "/ping")
                    {
                        Dictionary<string, object> ping = new Dictionary<string, object>
                        {
                            { "ok", true },
                            { "app", "SkinClubPCSync" },
                            { "userId", ActiveProfile.UserId },
                            { "userName", ActiveProfile.DisplayName },
                            { "deviceId", Config.DeviceId },
                            { "pcRunning", true },
                            { "version", AppVersion }
                        };
                        await WriteJsonResponseAsync(stream, 200, MakeSerializer().Serialize(ping));
                    }
                    // There is deliberately no endpoint that returns the QR payload: it holds the pairing
                    // token, and anyone on the same Wi-Fi could have read it and then synced.
                    else if (method == "GET" && path == "/download")
                    {
                        string apk = ResolveApkPath();
                        bool hasApk = !string.IsNullOrEmpty(apk) && File.Exists(apk);
                        string html = BuildDownloadHtml(hasApk);
                        await WriteTextResponseAsync(stream, 200, "text/html; charset=utf-8", html);
                    }
                    else if (method == "GET" && path == "/app.apk")
                    {
                        string apk = ResolveApkPath();
                        if (string.IsNullOrEmpty(apk) || !File.Exists(apk))
                        {
                            await WriteTextResponseAsync(stream, 404, "text/plain", "APK file not found on PC.");
                            return;
                        }
                        byte[] apkBytes = File.ReadAllBytes(apk);
                        string hdr = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: application/vnd.android.package-archive\r\n" +
                            "Content-Disposition: attachment; filename=\"SkinClubGWFinder-Mobile.apk\"\r\n" +
                            "Content-Length: " + apkBytes.Length + "\r\n" +
                            "Connection: close\r\n\r\n";
                        byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr);
                        await stream.WriteAsync(hdrBytes, 0, hdrBytes.Length);
                        await stream.WriteAsync(apkBytes, 0, apkBytes.Length);
                        await stream.FlushAsync();
                        Log("Served mobile APK download over Wi-Fi (" + (apkBytes.Length / 1024) + " KB).");
                    }
                    else if (method == "POST" && path == "/sync")
                    {
                        Dictionary<string, object> payload = DeserializeDict(body);
                        string reqToken = headers.ContainsKey("x-sync-token") ? headers["x-sync-token"] : AsStr(payload, "Token");
                        string reqUserId = AsStr(payload, "UserId");
                        string reqUserName = AsStr(payload, "UserName");
                        bool tokenOk = !string.IsNullOrEmpty(reqToken) && string.Equals(reqToken, Config.PairToken, StringComparison.Ordinal);

                        // Over Wi-Fi the QR pairing token is always required. Only a phone on a USB cable
                        // (loopback) may sync without one, and only while that option is switched on.
                        if (!tokenOk && !(fromLoopback && AllowLegacyFirstMigration))
                        {
                            string why = string.IsNullOrEmpty(reqToken)
                                ? "QR pairing required. Scan the QR code in SkinClub GW Finder on the PC."
                                : "Invalid QR pairing token. Re-scan the QR code in SkinClub GW Finder on the PC.";
                            await WriteJsonResponseAsync(stream, 403, MakeSerializer().Serialize(new Dictionary<string, object> { { "ok", false }, { "error", why } }));
                            return;
                        }
                        if (string.IsNullOrWhiteSpace(reqUserId)) reqUserId = ActiveProfile.UserId;

                        string respJson = ProcessSyncPayload(reqUserId, reqUserName, payload, tokenOk ? "QR Wi-Fi Sync" : "USB Sync", true);
                        await WriteJsonResponseAsync(stream, 200, respJson);
                    }
                    else
                    {
                        await WriteJsonResponseAsync(stream, 404, "{\"ok\":false,\"error\":\"Not found\"}");
                    }
                }
                catch (Exception ex)
                {
                    errMsg = ex.Message;
                }
                if (errMsg != null)
                {
                    Log("HTTP Sync error: " + errMsg);
                    await WriteJsonResponseAsync(stream, 500, MakeSerializer().Serialize(new Dictionary<string, object> { { "ok", false }, { "error", errMsg } }));
                }
            }
        }

        private static string BuildDownloadHtml(bool hasApk)
        {
            string body = hasApk
                ? "<h2>SkinClub GW Finder Mobile v" + AppVersion + "</h2><p>Updates in place and keeps all existing phone data.</p><p><a href=\"/app.apk\" style=\"display:inline-block;padding:16px 28px;background:#FF005E;color:#fff;text-decoration:none;font-weight:bold;border-radius:10px;\">Download APK</a></p>"
                : "<h2>APK File Not Found</h2><p>Rebuild mobile APK or place SkinClubGWFinder-Mobile.apk next to SkinClubGWFinder.exe.</p>";
            return "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>" +
                   "<body style=\"background:#121026;color:#F7F6FF;font-family:sans-serif;text-align:center;padding:40px;\">" + body + "</body></html>";
        }

        public string ProcessSyncPayload(string userId, string userName, Dictionary<string, object> payload, string channelLabel, bool saveIncomingBackup)
        {
            SyncUserProfile profile;
            lock (stateLock)
            {
                profile = Config.Profiles.FirstOrDefault(delegate(SyncUserProfile p) { return string.Equals(p.UserId, userId, StringComparison.OrdinalIgnoreCase); });
                if (profile == null)
                {
                    profile = new SyncUserProfile
                    {
                        UserId = string.IsNullOrWhiteSpace(userId) ? ActiveProfile.UserId : userId.Trim(),
                        DisplayName = string.IsNullOrWhiteSpace(userName) ? ("User " + (Config.Profiles.Count + 1)) : userName.Trim(),
                        IsPrimaryPc = false,
                        CreatedAt = DateTime.UtcNow.ToString("o")
                    };
                    Config.Profiles.Add(profile);
                    SaveProfiles();
                    Log("Registered new User ID: " + profile.DisplayName + " (" + profile.UserId + ")");
                }
            }

            if (saveIncomingBackup && payload != null)
                SaveIncomingMobileSnapshot(profile, payload);

            Dictionary<string, object> mobData = (payload != null && payload.ContainsKey("AppData")) ? payload["AppData"] as Dictionary<string, object> : null;
            Dictionary<string, object> mobEdits = (payload != null && payload.ContainsKey("JoinedEdits")) ? payload["JoinedEdits"] as Dictionary<string, object> : null;
            string mobDevId = AsStr(payload, "DeviceId") ?? Config.DeviceId;

            Dictionary<string, object> resultAppDataDict = null;
            Dictionary<string, object> resultEdits = null;
            int added = 0;
            int updated = 0;

            if (profile.IsPrimaryPc && getLivePrimary != null && applyLivePrimary != null && uiMarshal != null)
            {
                Exception uiErr = null;
                ManualResetEventSlim done = new ManualResetEventSlim(false);
                uiMarshal(delegate
                {
                    try
                    {
                        AppData live = getLivePrimary();
                        Dictionary<string, object> pcDict = AppDataToDict(live);
                        string stateFile = SyncStateFileFor(profile);
                        Dictionary<string, object> state = ReadJsonDict(stateFile);
                        Dictionary<string, object> pcEdits = (state != null && state.ContainsKey("JoinedEdits")) ? state["JoinedEdits"] as Dictionary<string, object> : null;

                        DictMergeResult merged = MergeDicts(pcDict, mobData, pcEdits, mobEdits, profile.UserId, mobDevId);
                        BackupDataFile(DataFileFor(profile), profile);

                        AppData mergedTyped = DictToAppData(merged.Data);
                        DataStore.Save(mergedTyped);
                        applyLivePrimary(mergedTyped);

                        WriteStringAtomic(stateFile, MakeSerializer().Serialize(new Dictionary<string, object>
                        {
                            { "UserId", profile.UserId },
                            { "JoinedEdits", merged.Edits },
                            { "LastSyncAt", DateTime.UtcNow.ToString("o") }
                        }));
                        if (File.Exists(PrimaryPendingFile)) File.Delete(PrimaryPendingFile);

                        resultAppDataDict = TagItemsWithUser(merged.Data, profile.UserId);
                        resultEdits = merged.Edits;
                        added = merged.AddedFromMobile;
                        updated = merged.UpdatedCount;
                    }
                    catch (Exception ex) { uiErr = ex; }
                    finally { done.Set(); }
                });
                done.Wait();
                if (uiErr != null) throw new Exception(uiErr.Message, uiErr);
            }
            else
            {
                string dataFile = DataFileFor(profile);
                string stateFile = SyncStateFileFor(profile);
                Dictionary<string, object> pcData = ReadJsonDict(dataFile) ?? EmptyAppDataDict();
                Dictionary<string, object> state = ReadJsonDict(stateFile);
                Dictionary<string, object> pcEdits = (state != null && state.ContainsKey("JoinedEdits")) ? state["JoinedEdits"] as Dictionary<string, object> : null;
                DictMergeResult merged = MergeDicts(pcData, mobData, pcEdits, mobEdits, profile.UserId, mobDevId);
                BackupDataFile(dataFile, profile);
                WriteStringAtomic(dataFile, MakeSerializer().Serialize(StripExtrasForPc(merged.Data)));
                WriteStringAtomic(stateFile, MakeSerializer().Serialize(new Dictionary<string, object>
                {
                    { "UserId", profile.UserId },
                    { "JoinedEdits", merged.Edits },
                    { "LastSyncAt", DateTime.UtcNow.ToString("o") }
                }));
                resultAppDataDict = TagItemsWithUser(merged.Data, profile.UserId);
                resultEdits = merged.Edits;
                added = merged.AddedFromMobile;
                updated = merged.UpdatedCount;
            }

            string summary = channelLabel + " (" + profile.DisplayName + "): +" + added + " new, " + updated + " updated";
            LastSyncSummary = summary;
            LastSyncUtc = DateTime.UtcNow;
            Log(summary);
            RaiseStateChanged();

            Dictionary<string, object> resp = new Dictionary<string, object>
            {
                { "ok", true },
                { "UserId", profile.UserId },
                { "UserName", profile.DisplayName },
                { "AppData", resultAppDataDict },
                { "JoinedEdits", resultEdits },
                { "PcAppRunning", true },
                { "PendingQueuedOnPc", false },
                { "Message", summary },
                { "PcHistoryLimit", AppSettings.Current.HistoryLimit }
            };
            return MakeSerializer().Serialize(resp);
        }

        public string ImportGiveawayList(string filePath)
        {
            string raw = File.ReadAllText(filePath, Encoding.UTF8);
            Dictionary<string, object> imported = DeserializeDict(raw);
            if (imported == null || !imported.ContainsKey("Items"))
                throw new InvalidDataException("Selected file is not a valid Giveaway List JSON.");
            Dictionary<string, object> wrapper = new Dictionary<string, object>
            {
                { "UserId", ActiveProfile.UserId },
                { "UserName", ActiveProfile.DisplayName },
                { "DeviceId", "FILE-IMPORT" },
                { "AppData", imported },
                { "JoinedEdits", new Dictionary<string, object>() }
            };
            return ProcessSyncPayload(ActiveProfile.UserId, ActiveProfile.DisplayName, wrapper, "Giveaway List Import", true);
        }

        public void ExportGiveawayList(string filePath, AppData livePrimaryIfLoaded)
        {
            SyncUserProfile p = ActiveProfile;
            Dictionary<string, object> exportObj;
            if (p.IsPrimaryPc && livePrimaryIfLoaded != null)
                exportObj = StripExtrasForPc(AppDataToDict(livePrimaryIfLoaded));
            else
                exportObj = StripExtrasForPc(ReadJsonDict(DataFileFor(p)) ?? EmptyAppDataDict());

            string json = MakeSerializer().Serialize(exportObj);
            WriteStringAtomic(filePath, json);
            Log("Exported Giveaway List for " + p.DisplayName + " to " + filePath);
        }

        public async Task<int> ScanSubnetAndSyncPhonesAsync()
        {
            SyncUserProfile profile = ActiveProfile;
            List<string> ips = LocalIpv4Addresses();
            List<string> candidates = new List<string>();
            foreach (string ip in ips)
            {
                string[] parts = ip.Split('.');
                if (parts.Length != 4) continue;
                string prefix = parts[0] + "." + parts[1] + "." + parts[2] + ".";
                for (int host = 1; host <= 254; host++)
                {
                    string target = prefix + host;
                    if (target == ip) continue;
                    candidates.Add(target);
                }
            }
            Log("Scanning " + candidates.Count + " Wi-Fi addresses for SkinClub Mobile...");
            SemaphoreSlim sem = new SemaphoreSlim(64, 64);
            try
            {
                Task<bool>[] tasks = candidates.Select(delegate(string targetIp) { return ProbeAndSyncPhoneAsync(targetIp, profile, sem); }).ToArray();
                bool[] results = await Task.WhenAll(tasks);
                int synced = results.Count(delegate(bool r) { return r; });
                if (synced == 0) Log("No waiting SkinClub Mobile devices found on local Wi-Fi.");
                return synced;
            }
            finally
            {
                sem.Dispose();
            }
        }

        private async Task<bool> ProbeAndSyncPhoneAsync(string ip, SyncUserProfile profile, SemaphoreSlim sem)
        {
            await sem.WaitAsync();
            try
            {
                using (TcpClient tcp = new TcpClient())
                {
                    Task connTask = tcp.ConnectAsync(ip, DefaultPort);
                    if (await Task.WhenAny(connTask, Task.Delay(350)) != connTask || !tcp.Connected) return false;
                }
                using (WebClient wc = new WebClient { Encoding = Encoding.UTF8 })
                {
                    string pingJson = await wc.DownloadStringTaskAsync("http://" + ip + ":" + DefaultPort + "/ping");
                    Dictionary<string, object> ping = DeserializeDict(pingJson);
                    if (ping == null || AsStr(ping, "app") != "SkinClubGWMobile") return false;
                    string mobUserId = AsStr(ping, "userId");
                    string mobToken = AsStr(ping, "pairToken");
                    bool tokenMatch = !string.IsNullOrEmpty(mobToken) && mobToken == Config.PairToken;
                    bool userMatch = string.IsNullOrEmpty(mobUserId) || string.Equals(mobUserId, profile.UserId, StringComparison.OrdinalIgnoreCase);
                    if (!tokenMatch && !userMatch) return false;

                    Log("Discovered phone at " + ip + ":" + DefaultPort + " (" + AsStr(ping, "model") + ")");
                    // The phone only hands over its list (and accepts ours) with the PC's pairing token.
                    wc.Headers["X-Sync-Token"] = Config.PairToken;
                    string exportJson = await wc.DownloadStringTaskAsync("http://" + ip + ":" + DefaultPort + "/export");
                    Dictionary<string, object> mobPayload = DeserializeDict(exportJson);
                    string targetUserId = !string.IsNullOrEmpty(mobUserId) ? mobUserId : profile.UserId;
                    string mergedRespJson = ProcessSyncPayload(targetUserId, AsStr(ping, "userName"), mobPayload, "Wi-Fi Outbound Sync", true);
                    wc.Headers[HttpRequestHeader.ContentType] = "application/json; charset=utf-8";
                    wc.Headers["X-Sync-Token"] = Config.PairToken;
                    await wc.UploadStringTaskAsync("http://" + ip + ":" + DefaultPort + "/apply", "POST", mergedRespJson);
                    return true;
                }
            }
            catch
            {
                return false;
            }
            finally
            {
                sem.Release();
            }
        }

        public static void OpenFirewallPortWithUac()
        {
            ProcessStartInfo psi = new ProcessStartInfo
            {
                FileName = "cmd.exe",
                Arguments = "/c netsh advfirewall firewall delete rule name=\"SkinClub GW Wireless Sync\" >nul 2>&1 & netsh advfirewall firewall add rule name=\"SkinClub GW Wireless Sync\" dir=in action=allow protocol=TCP localport=" + DefaultPort + " profile=any",
                Verb = "runas",
                UseShellExecute = true,
                WindowStyle = ProcessWindowStyle.Hidden
            };
            Process p = Process.Start(psi);
            if (p != null) p.WaitForExit(10000);
        }

        public string DataFileFor(SyncUserProfile p)
        {
            if (p == null || p.IsPrimaryPc) return DataStore.DataFile;
            return Path.Combine(UsersDir, SanitizeId(p.UserId), "data.json");
        }

        public string SyncStateFileFor(SyncUserProfile p)
        {
            if (p == null || p.IsPrimaryPc) return PrimarySyncStateFile;
            return Path.Combine(UsersDir, SanitizeId(p.UserId), "sync-state.json");
        }

        private static string SanitizeId(string id)
        {
            return new string((id ?? "unknown").Where(delegate(char c) { return char.IsLetterOrDigit(c) || c == '-' || c == '_'; }).ToArray());
        }

        private void SaveIncomingMobileSnapshot(SyncUserProfile p, Dictionary<string, object> payload)
        {
            Directory.CreateDirectory(BackupDir);
            string dest = Path.Combine(BackupDir, "mobile-incoming-" + SanitizeId(p.UserId) + "-" + DateTime.Now.ToString("yyyyMMdd-HHmmss") + ".json");
            WriteStringAtomic(dest, MakeSerializer().Serialize(payload));
            foreach (FileInfo old in new DirectoryInfo(BackupDir).GetFiles("mobile-incoming-*.json").OrderByDescending(delegate(FileInfo f) { return f.LastWriteTimeUtc; }).Skip(30))
            {
                try { old.Delete(); } catch { }
            }
        }

        private void BackupDataFile(string dataFile, SyncUserProfile profile)
        {
            if (!File.Exists(dataFile)) return;
            Directory.CreateDirectory(BackupDir);
            string tag = (profile == null || profile.IsPrimaryPc) ? "" : ("-" + SanitizeId(profile.UserId));
            string dest = Path.Combine(BackupDir, "data.json" + tag + ".sync-" + DateTime.Now.ToString("yyyyMMdd-HHmmss") + ".bak");
            File.Copy(dataFile, dest, true);
            foreach (FileInfo old in new DirectoryInfo(BackupDir).GetFiles("data.json*.bak").OrderByDescending(delegate(FileInfo f) { return f.LastWriteTimeUtc; }).Skip(40))
            {
                try { old.Delete(); } catch { }
            }
        }

        private Dictionary<string, object> AppDataToDict(AppData appData)
        {
            string json = MakeSerializer().Serialize(appData ?? new AppData());
            return DeserializeDict(json) ?? EmptyAppDataDict();
        }

        private AppData DictToAppData(Dictionary<string, object> dict)
        {
            string cleanJson = MakeSerializer().Serialize(StripExtrasForPc(dict));
            return MakeSerializer().Deserialize<AppData>(cleanJson) ?? new AppData();
        }

        private static Dictionary<string, object> ReadJsonDict(string path)
        {
            if (!File.Exists(path)) return null;
            // A damaged file (crash, power cut) is read from its previous save instead.
            Dictionary<string, object> read = null;
            try { read = DeserializeDict(SafeFile.ReadPatiently(path)); }
            catch (ArgumentException ex) { if (!File.Exists(path + ".bak")) throw; Diag.Swallow("Reading " + Path.GetFileName(path), ex); }
            if (read == null && File.Exists(path + ".bak")) read = DeserializeDict(SafeFile.ReadPatiently(path + ".bak"));
            return read;
        }

        private static Dictionary<string, object> DeserializeDict(string json)
        {
            if (string.IsNullOrWhiteSpace(json)) return null;
            return MakeSerializer().DeserializeObject(json.TrimStart('\uFEFF')) as Dictionary<string, object>;
        }

        private static void WriteStringAtomic(string path, string json)
        {
            SafeFile.Write(path, json, Encoding.UTF8);
        }

        private static Dictionary<string, object> EmptyAppDataDict()
        {
            return new Dictionary<string, object>
            {
                { "Items", new List<object>() },
                { "Quizzes", new List<object>() },
                { "LastScan", null },
                { "LastDeepScan", null },
                { "LastWebSearch", null },
                { "ArchivedHosts", new List<object>() }
            };
        }

        // The creator sites whose old giveaways were already searched ("Find old giveaways"). Sync joins
        // both sides' lists: a site done on either device is done, and the list is never dropped.
        private static List<object> ArchivedHostsOf(params Dictionary<string, object>[] sources)
        {
            List<object> hosts = new List<object>();
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Dictionary<string, object> d in sources)
            {
                if (d == null || !d.ContainsKey("ArchivedHosts")) continue;
                System.Collections.IEnumerable list = d["ArchivedHosts"] as System.Collections.IEnumerable;
                if (list == null || d["ArchivedHosts"] is string) continue;
                foreach (object o in list)
                {
                    string h = (Convert.ToString(o, CultureInfo.InvariantCulture) ?? "").Trim();
                    if (h.Length > 0 && seen.Add(h)) hosts.Add(h);
                }
            }
            return hosts;
        }

        public static string GiveawayKey(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return "";
            try
            {
                Uri u = new Uri(url);
                string host = u.Host.ToLowerInvariant();
                if (host.StartsWith("www.")) host = host.Substring(4);
                string path = u.AbsolutePath.TrimEnd('/').ToLowerInvariant();
                return host + path;
            }
            catch
            {
                string v = url.Trim();
                int q = v.IndexOf('?');
                if (q >= 0) v = v.Substring(0, q);
                return v.TrimEnd('/').ToLowerInvariant();
            }
        }

        private static DateTime? ParseUtc(object rawObj)
        {
            string raw = rawObj as string;
            if (string.IsNullOrWhiteSpace(raw)) return null;
            DateTimeOffset dto;
            if (DateTimeOffset.TryParse(raw, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out dto))
                return dto.UtcDateTime;
            return null;
        }

        private static bool HasValue(object rawObj)
        {
            string s = rawObj as string;
            return !string.IsNullOrWhiteSpace(s) && s.Trim() != "-";
        }

        private static string AsStr(Dictionary<string, object> d, string k)
        {
            if (d == null || !d.ContainsKey(k) || d[k] == null) return null;
            return Convert.ToString(d[k], CultureInfo.InvariantCulture);
        }

        private static bool AsBool(Dictionary<string, object> d, string k)
        {
            if (d == null || !d.ContainsKey(k) || d[k] == null) return false;
            if (d[k] is bool) return (bool)d[k];
            bool b;
            return bool.TryParse(Convert.ToString(d[k], CultureInfo.InvariantCulture), out b) && b;
        }

        private static Dictionary<string, object> NormalizeItem(Dictionary<string, object> raw)
        {
            Dictionary<string, object> item = new Dictionary<string, object>();
            string[] fields = {
                "Creator","Url","Status","Ticket","PromoCode","MinimumDeposit","PrizePool",
                "Deadline","LastChecked","Source","Error","Joined","JoinedAt","HistorySince","RenderedAt","EndsAt",
                "WonPrize","ResultsCheckedAt","WinIdentity","ProfileWins","Participants","ReadAt"
            };
            foreach (string f in fields) item[f] = (raw != null && raw.ContainsKey(f)) ? raw[f] : null;
            if (item["Joined"] == null) item["Joined"] = false;
            if (item["Creator"] == null) item["Creator"] = "";
            if (item["Url"] == null) item["Url"] = "";
            if (item["Status"] == null) item["Status"] = "unknown";
            foreach (string df in new[] { "Ticket", "PromoCode", "MinimumDeposit", "PrizePool", "Deadline" })
                if (string.IsNullOrWhiteSpace(item[df] as string)) item[df] = "-";
            return item;
        }

        private static Dictionary<string, object> StripExtrasForPc(Dictionary<string, object> data)
        {
            List<object> cleanItems = new List<object>();
            foreach (Dictionary<string, object> i in ExtractList(data, "Items")) cleanItems.Add(NormalizeItem(i));
            List<object> cleanQuizzes = new List<object>();
            foreach (Dictionary<string, object> q in ExtractList(data, "Quizzes")) cleanQuizzes.Add(NormalizeItem(q));
            return new Dictionary<string, object>
            {
                { "Items", cleanItems },
                { "Quizzes", cleanQuizzes },
                { "LastScan", AsStr(data, "LastScan") },
                { "LastDeepScan", AsStr(data, "LastDeepScan") },
                { "LastWebSearch", AsStr(data, "LastWebSearch") },
                { "ArchivedHosts", ArchivedHostsOf(data) }
            };
        }

        private static Dictionary<string, object> TagItemsWithUser(Dictionary<string, object> data, string userId)
        {
            List<object> taggedItems = new List<object>();
            foreach (Dictionary<string, object> raw in ExtractList(data, "Items"))
            {
                Dictionary<string, object> copy = NormalizeItem(raw);
                string key = GiveawayKey(AsStr(copy, "Url"));
                copy["Id"] = userId + "::" + key;
                copy["UserId"] = userId;
                taggedItems.Add(copy);
            }
            List<object> taggedQuizzes = new List<object>();
            foreach (Dictionary<string, object> raw in ExtractList(data, "Quizzes"))
            {
                Dictionary<string, object> copy = NormalizeItem(raw);
                string key = GiveawayKey(AsStr(copy, "Url"));
                copy["Id"] = userId + "::quiz::" + key;
                copy["UserId"] = userId;
                taggedQuizzes.Add(copy);
            }
            return new Dictionary<string, object>
            {
                { "Items", taggedItems },
                { "Quizzes", taggedQuizzes },
                { "LastScan", AsStr(data, "LastScan") },
                { "LastDeepScan", AsStr(data, "LastDeepScan") },
                { "LastWebSearch", AsStr(data, "LastWebSearch") },
                { "ArchivedHosts", ArchivedHostsOf(data) }
            };
        }

        private static List<Dictionary<string, object>> ExtractList(Dictionary<string, object> root, string key)
        {
            List<Dictionary<string, object>> res = new List<Dictionary<string, object>>();
            if (root == null || !root.ContainsKey(key) || root[key] == null) return res;
            System.Collections.IEnumerable arr = root[key] as System.Collections.IEnumerable;
            if (arr == null) return res;
            foreach (object o in arr)
            {
                Dictionary<string, object> d = o as Dictionary<string, object>;
                if (d != null) res.Add(d);
            }
            return res;
        }

        private static Dictionary<string, object> MergeEdits(Dictionary<string, object> a, Dictionary<string, object> b)
        {
            Dictionary<string, object> res = new Dictionary<string, object>(StringComparer.OrdinalIgnoreCase);
            if (a != null) foreach (KeyValuePair<string, object> kv in a) res[kv.Key] = kv.Value;
            if (b == null) return res;
            foreach (KeyValuePair<string, object> kv in b)
            {
                Dictionary<string, object> bObj = kv.Value as Dictionary<string, object>;
                if (bObj == null) continue;
                Dictionary<string, object> aObj = res.ContainsKey(kv.Key) ? res[kv.Key] as Dictionary<string, object> : null;
                DateTime? at = aObj == null ? null : ParseUtc(AsStr(aObj, "UpdatedAt"));
                DateTime? bt = ParseUtc(AsStr(bObj, "UpdatedAt"));
                if (aObj == null || (bt.HasValue && (!at.HasValue || bt.Value > at.Value))) res[kv.Key] = bObj;
            }
            return res;
        }

        // The newer check normally wins, but the same rules as a scan apply: a check that could not
        // classify the page ("unknown") never hides a known status, and an ended giveaway is only reopened
        // by a real future deadline. Without this, one device's failed or partial check undid the other's.
        internal static void ApplyStatusGuards(Dictionary<string, object> outItem, Dictionary<string, object> other)
        {
            string status = AsStr(outItem, "Status") ?? "unknown";
            string otherStatus = AsStr(other, "Status") ?? "unknown";
            bool otherKnown = otherStatus == "active" || otherStatus == "ended";
            bool keepOther = (status == "unknown" && otherKnown) ||
                (status == "active" && otherStatus == "ended" && !HasFutureDeadline(AsStr(outItem, "Deadline")));
            if (!keepOther) return;
            outItem["Status"] = otherStatus;
            outItem["Deadline"] = HasValue(other["Deadline"]) ? other["Deadline"] : outItem["Deadline"];
            outItem["HistorySince"] = other["HistorySince"] ?? outItem["HistorySince"];
        }

        // Win results: the side that read the winners list for the same Steam identity most recently wins.
        internal static void ApplyWinResult(Dictionary<string, object> outItem, Dictionary<string, object> other)
        {
            DateTime? mine = ParseUtc(AsStr(outItem, "ResultsCheckedAt"));
            DateTime? theirs = ParseUtc(AsStr(other, "ResultsCheckedAt"));
            bool otherHasWin = !string.IsNullOrWhiteSpace(AsStr(other, "WonPrize"));
            bool takeOther = theirs.HasValue && (!mine.HasValue || theirs.Value > mine.Value ||
                (theirs.Value == mine.Value && otherHasWin && string.IsNullOrWhiteSpace(AsStr(outItem, "WonPrize"))));
            // The devices may be set to different Steam profiles: the prize that is not shown is kept aside.
            string myProfile = Scanner.ProfileOf(AsStr(outItem, "WinIdentity")), otherProfile = Scanner.ProfileOf(AsStr(other, "WinIdentity"));
            string wins = Scanner.JoinProfileWins(AsStr(outItem, "ProfileWins"), AsStr(other, "ProfileWins"));
            if (myProfile.Length > 0 && otherProfile.Length > 0 && myProfile != otherProfile)
            {
                bool useOther = takeOther || (!mine.HasValue && otherHasWin);
                outItem["ProfileWins"] = Scanner.WithProfileWin(wins, useOther ? myProfile : otherProfile, AsStr(useOther ? outItem : other, "WonPrize"));
                if (!useOther) return;
                outItem["WonPrize"] = other["WonPrize"];
                outItem["ResultsCheckedAt"] = other["ResultsCheckedAt"];
                outItem["WinIdentity"] = other["WinIdentity"];
                return;
            }
            outItem["ProfileWins"] = wins;
            if (!takeOther && (mine.HasValue || !otherHasWin))
            {
                outItem["WonPrize"] = Scanner.KeepPrizeDetail(AsStr(other, "WonPrize"), AsStr(outItem, "WonPrize"));
                return;
            }
            outItem["WonPrize"] = Scanner.KeepPrizeDetail(AsStr(outItem, "WonPrize"), AsStr(other, "WonPrize"));
            outItem["ResultsCheckedAt"] = other["ResultsCheckedAt"];
            outItem["WinIdentity"] = other["WinIdentity"];
        }

        private static bool HasFutureDeadline(string deadline)
        {
            DateTime when;
            return !string.IsNullOrWhiteSpace(deadline) &&
                DateTime.TryParse(deadline, CultureInfo.InvariantCulture, DateTimeStyles.AllowWhiteSpaces, out when) &&
                when.Date >= DateTime.Now.Date;
        }

        // Which side has the newer page read. Only a real read counts (ReadAt): LastChecked also moves when
        // a check fails or cannot read the numbers, and then old numbers looked newer than fresh ones and
        // overwrote them. Items without ReadAt come from versions before 2.5.1.
        internal static bool PreferMobile(Dictionary<string, object> p, Dictionary<string, object> m)
        {
            DateTime? pRead = ParseUtc(AsStr(p, "ReadAt")), mRead = ParseUtc(AsStr(m, "ReadAt"));
            if (pRead.HasValue != mRead.HasValue) return mRead.HasValue;
            if (pRead.HasValue && pRead.Value != mRead.Value) return mRead.Value > pRead.Value;
            DateTime? pTime = ParseUtc(AsStr(p, "LastChecked")), mTime = ParseUtc(AsStr(m, "LastChecked"));
            if (mTime.HasValue && (!pTime.HasValue || mTime.Value > pTime.Value)) return true;
            return mTime == pTime && AsStr(m, "Status") != "unknown" && AsStr(p, "Status") == "unknown";
        }

        // A device still on an older version may send entries damaged by the site's empty pages.
        private static Dictionary<string, object> RepairEmptyRead(Dictionary<string, object> item)
        {
            if (!GiveawayInfo.IsEmptyRead(AsStr(item, "Status"), AsStr(item, "Ticket"), AsStr(item, "Deadline"))) return item;
            Dictionary<string, object> fixedItem = new Dictionary<string, object>(item);
            fixedItem["Status"] = "active";
            fixedItem["Ticket"] = "-";
            fixedItem["Participants"] = null;
            if ((AsStr(item, "MinimumDeposit") ?? "").Trim() == "0$") fixedItem["MinimumDeposit"] = "-";
            fixedItem["ReadAt"] = null;
            fixedItem["HistorySince"] = null;
            fixedItem["WinIdentity"] = null;
            return fixedItem;
        }

        private static DictMergeResult MergeDicts(
            Dictionary<string, object> pcData,
            Dictionary<string, object> mobileData,
            Dictionary<string, object> pcEdits,
            Dictionary<string, object> mobileEdits,
            string userId,
            string deviceId)
        {
            Dictionary<string, object> mergedEdits = MergeEdits(pcEdits, mobileEdits);
            Dictionary<string, Dictionary<string, object>> pcMap = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
            foreach (Dictionary<string, object> i in ExtractList(pcData, "Items"))
            {
                string k = GiveawayKey(AsStr(i, "Url"));
                if (!string.IsNullOrEmpty(k) && !pcMap.ContainsKey(k)) pcMap[k] = RepairEmptyRead(i);
            }
            Dictionary<string, Dictionary<string, object>> mobMap = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
            foreach (Dictionary<string, object> i in ExtractList(mobileData, "Items"))
            {
                string k = GiveawayKey(AsStr(i, "Url"));
                if (!string.IsNullOrEmpty(k) && !mobMap.ContainsKey(k)) mobMap[k] = RepairEmptyRead(i);
            }

            List<string> allKeys = pcMap.Keys.Union(mobMap.Keys, StringComparer.OrdinalIgnoreCase).ToList();
            List<object> mergedItems = new List<object>();
            int added = 0, updated = 0;
            bool pcChanged = false;

            foreach (string k in allKeys)
            {
                Dictionary<string, object> p = pcMap.ContainsKey(k) ? pcMap[k] : null;
                Dictionary<string, object> m = mobMap.ContainsKey(k) ? mobMap[k] : null;

                if (p == null && m != null)
                {
                    mergedItems.Add(NormalizeItem(m));
                    added++;
                    pcChanged = true;
                    continue;
                }
                if (p != null && m == null)
                {
                    mergedItems.Add(NormalizeItem(p));
                    continue;
                }

                // An entry from another version may lack fields; a missing one must not fail the whole sync.
                p = NormalizeItem(p);
                m = NormalizeItem(m);
                bool preferMobile = PreferMobile(p, m);

                Dictionary<string, object> primary = preferMobile ? m : p;
                Dictionary<string, object> secondary = preferMobile ? p : m;
                Dictionary<string, object> outItem = NormalizeItem(primary);

                // A running giveaway that was read and has no ticket count really has none: an older count
                // from the other side must not come back.
                bool noTickets = ParseUtc(AsStr(outItem, "ReadAt")).HasValue && AsStr(outItem, "Status") == "active";
                foreach (string f in new[] { "Ticket", "Participants", "PromoCode", "MinimumDeposit", "PrizePool", "Deadline" })
                    if (!HasValue(outItem[f]) && secondary.ContainsKey(f) && HasValue(secondary[f]) && !(noTickets && f == "Ticket")) outItem[f] = secondary[f];
                if (string.IsNullOrWhiteSpace(AsStr(outItem, "Creator"))) outItem["Creator"] = secondary["Creator"];
                if (string.IsNullOrWhiteSpace(AsStr(outItem, "HistorySince")) && secondary["HistorySince"] != null) outItem["HistorySince"] = secondary["HistorySince"];
                if (string.IsNullOrWhiteSpace(AsStr(outItem, "RenderedAt")) && secondary["RenderedAt"] != null) outItem["RenderedAt"] = secondary["RenderedAt"];
                ApplyStatusGuards(outItem, secondary);
                ApplyWinResult(outItem, secondary);

                Dictionary<string, object> pe = (pcEdits != null && pcEdits.ContainsKey(k)) ? pcEdits[k] as Dictionary<string, object> : null;
                Dictionary<string, object> me = (mobileEdits != null && mobileEdits.ContainsKey(k)) ? mobileEdits[k] as Dictionary<string, object> : null;
                bool pJoined = pe != null ? AsBool(pe, "Joined") : AsBool(p, "Joined");
                bool mJoined = me != null ? AsBool(me, "Joined") : AsBool(m, "Joined");
                DateTime? pt = pe != null ? ParseUtc(AsStr(pe, "UpdatedAt")) : ParseUtc(AsStr(p, "JoinedAt"));
                DateTime? mt = me != null ? ParseUtc(AsStr(me, "UpdatedAt")) : ParseUtc(AsStr(m, "JoinedAt"));

                if (pt.HasValue && mt.HasValue)
                {
                    if (mt.Value > pt.Value)
                    {
                        outItem["Joined"] = mJoined;
                        outItem["JoinedAt"] = mJoined ? (m["JoinedAt"] ?? me["UpdatedAt"]) : null;
                    }
                    else
                    {
                        outItem["Joined"] = pJoined;
                        outItem["JoinedAt"] = pJoined ? (p["JoinedAt"] ?? pe["UpdatedAt"]) : null;
                    }
                }
                else if (mt.HasValue)
                {
                    outItem["Joined"] = mJoined;
                    outItem["JoinedAt"] = mJoined ? (m["JoinedAt"] ?? me["UpdatedAt"]) : null;
                }
                else if (pt.HasValue)
                {
                    outItem["Joined"] = pJoined;
                    outItem["JoinedAt"] = pJoined ? (p["JoinedAt"] ?? pe["UpdatedAt"]) : null;
                }
                else
                {
                    bool j = AsBool(p, "Joined") || AsBool(m, "Joined");
                    outItem["Joined"] = j;
                    outItem["JoinedAt"] = j ? (p["JoinedAt"] ?? m["JoinedAt"]) : null;
                }

                if (AsBool(outItem, "Joined") != AsBool(p, "Joined") || preferMobile)
                {
                    pcChanged = true;
                    updated++;
                }
                mergedItems.Add(outItem);
            }

            List<Dictionary<string, object>> pcQuizzes = ExtractList(pcData, "Quizzes");
            List<Dictionary<string, object>> mobQuizzes = ExtractList(mobileData, "Quizzes");
            DateTime? pScan = ParseUtc(AsStr(pcData, "LastScan"));
            DateTime? mScan = ParseUtc(AsStr(mobileData, "LastScan"));
            bool useMobQuizzes = mobQuizzes.Count > 0 && (pcQuizzes.Count == 0 || (mScan.HasValue && (!pScan.HasValue || mScan.Value > pScan.Value)));
            List<object> mergedQuizzes = new List<object>();
            if (useMobQuizzes) { foreach (Dictionary<string, object> q in mobQuizzes) mergedQuizzes.Add(NormalizeItem(q)); pcChanged = true; }
            else { foreach (Dictionary<string, object> q in pcQuizzes) mergedQuizzes.Add(NormalizeItem(q)); }
            // The newer list wins, but a prize or end time only the other device knows is kept.
            Dictionary<string, Dictionary<string, object>> otherQuizzes = new Dictionary<string, Dictionary<string, object>>(StringComparer.OrdinalIgnoreCase);
            foreach (Dictionary<string, object> q in useMobQuizzes ? pcQuizzes : mobQuizzes) otherQuizzes[AsStr(q, "Url") ?? ""] = q;
            foreach (Dictionary<string, object> q in mergedQuizzes)
            {
                Dictionary<string, object> other;
                if (!otherQuizzes.TryGetValue(AsStr(q, "Url") ?? "", out other)) continue;
                foreach (string field in new[] { "PrizePool", "EndsAt" })
                    if (!HasValue(AsStr(q, field)) && HasValue(AsStr(other, field))) { q[field] = AsStr(other, field); pcChanged = true; }
            }

            DateTime? pDeep = ParseUtc(AsStr(pcData, "LastDeepScan"));
            DateTime? mDeep = ParseUtc(AsStr(mobileData, "LastDeepScan"));
            // The once-a-day web search counts for both devices, whichever did it: sync brings over what it found.
            DateTime? pWeb = ParseUtc(AsStr(pcData, "LastWebSearch"));
            DateTime? mWeb = ParseUtc(AsStr(mobileData, "LastWebSearch"));

            Dictionary<string, object> dataOut = new Dictionary<string, object>
            {
                { "Items", mergedItems },
                { "Quizzes", mergedQuizzes },
                { "LastScan", (mScan.HasValue && (!pScan.HasValue || mScan.Value > pScan.Value)) ? AsStr(mobileData, "LastScan") : AsStr(pcData, "LastScan") },
                { "LastDeepScan", (mDeep.HasValue && (!pDeep.HasValue || mDeep.Value > pDeep.Value)) ? AsStr(mobileData, "LastDeepScan") : AsStr(pcData, "LastDeepScan") },
                { "LastWebSearch", (mWeb.HasValue && (!pWeb.HasValue || mWeb.Value > pWeb.Value)) ? AsStr(mobileData, "LastWebSearch") : AsStr(pcData, "LastWebSearch") },
                { "ArchivedHosts", ArchivedHostsOf(pcData, mobileData) }
            };
            if (((List<object>)dataOut["ArchivedHosts"]).Count != ArchivedHostsOf(pcData).Count) pcChanged = true;

            return new DictMergeResult { Data = dataOut, Edits = mergedEdits, PcChanged = pcChanged, AddedFromMobile = added, UpdatedCount = updated };
        }

        private static bool ReadHttpRequest(NetworkStream stream, out string method, out string path, out Dictionary<string, string> headers, out string body)
        {
            method = ""; path = ""; body = "";
            headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            MemoryStream headerBuf = new MemoryStream();
            int state = 0;
            while (headerBuf.Length < 65536)
            {
                int b = stream.ReadByte();
                if (b == -1) return false;
                headerBuf.WriteByte((byte)b);
                if (state == 0 && b == '\r') state = 1;
                else if (state == 1 && b == '\n') state = 2;
                else if (state == 2 && b == '\r') state = 3;
                else if (state == 3 && b == '\n') break;
                else state = (b == '\r') ? 1 : 0;
            }
            string hdrText = Encoding.ASCII.GetString(headerBuf.ToArray());
            string[] lines = hdrText.Split(new[] { "\r\n" }, StringSplitOptions.None);
            if (lines.Length == 0) return false;
            string[] reqParts = lines[0].Trim().Split(' ');
            if (reqParts.Length < 2) return false;
            method = reqParts[0].ToUpperInvariant();
            path = reqParts[1].Split('?')[0];
            int contentLen = 0;
            for (int i = 1; i < lines.Length; i++)
            {
                int colon = lines[i].IndexOf(':');
                if (colon <= 0) continue;
                string k = lines[i].Substring(0, colon).Trim();
                string v = lines[i].Substring(colon + 1).Trim();
                headers[k] = v;
                if (string.Equals(k, "Content-Length", StringComparison.OrdinalIgnoreCase)) int.TryParse(v, out contentLen);
            }
            if (contentLen > 0)
            {
                int capped = Math.Min(contentLen, 32 * 1024 * 1024);
                byte[] buf = new byte[capped];
                int offset = 0;
                while (offset < capped)
                {
                    int n = stream.Read(buf, offset, capped - offset);
                    if (n <= 0) break;
                    offset += n;
                }
                body = Encoding.UTF8.GetString(buf, 0, offset);
            }
            return true;
        }

        private static Task WriteJsonResponseAsync(NetworkStream stream, int code, string json)
        {
            return WriteTextResponseAsync(stream, code, "application/json; charset=utf-8", json);
        }

        private static async Task WriteTextResponseAsync(NetworkStream stream, int code, string contentType, string text)
        {
            byte[] body = Encoding.UTF8.GetBytes(text ?? "");
            string status = code == 200 ? "OK" : (code == 403 ? "Forbidden" : (code == 404 ? "Not Found" : "Internal Server Error"));
            string hdr = "HTTP/1.1 " + code + " " + status + "\r\n" +
                "Content-Type: " + contentType + "\r\n" +
                "Content-Length: " + body.Length + "\r\n" +
                "Connection: close\r\n\r\n";
            byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr);
            await stream.WriteAsync(hdrBytes, 0, hdrBytes.Length);
            await stream.WriteAsync(body, 0, body.Length);
            await stream.FlushAsync();
        }

        private void Log(string msg)
        {
            string stamped = "[" + DateTime.Now.ToString("HH:mm:ss") + "] " + msg;
            ActivityLog.Write("SYNC", msg);
            Action<string> handler = OnLog;
            if (handler != null) handler(stamped);
        }

        private void RaiseStateChanged()
        {
            Action handler = OnStateChanged;
            if (handler != null) handler();
        }

        public void Dispose()
        {
            StopServer();
        }
    }
}

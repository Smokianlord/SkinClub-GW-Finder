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
    public static partial class Scanner
    {
        private static string BuildProbeUrl(string host, string slug)
        {
            return "https://" + host + "/" + slug + "/";
        }

        // The dated links each creator site is probed for. The first two digits are the giveaway's number in
        // that month, not a day: every giveaway found so far (276 on 108 sites) is number 01, 02 or 03. Next
        // month is included because a page can go up a few days early; two months back are kept for late finds.
        private static List<string> FastProbeSlugs()
        {
            List<string> slugs = new List<string>();
            DateTime today = DateTime.Now.Date;
            for (int monthOffset = -1; monthOffset <= 2; monthOffset++)
            {
                DateTime month = today.AddMonths(-monthOffset);
                for (int number = 1; number <= 3; number++)
                    slugs.Add(string.Format("{0:00}{1:00}{2:00}", number, month.Month, month.Year % 100));
            }
            return slugs;
        }

        // The old-giveaway search (History tab, "Find old giveaways") goes back to this month: two
        // years before the day it was set (11 December 2026). It is a fixed date, not a moving window.
        internal static readonly DateTime ArchiveStart = new DateTime(2024, 12, 1);

        // The same three numbers for each month from this one back to ArchiveStart, newest first.
        internal static List<string> ArchiveSlugs()
        {
            List<string> slugs = new List<string>();
            for (DateTime m = new DateTime(DateTime.Now.Year, DateTime.Now.Month, 1); m >= ArchiveStart; m = m.AddMonths(-1))
                for (int day = 1; day <= 3; day++)
                    slugs.Add(string.Format("{0:00}{1:00}{2:00}", day, m.Month, m.Year % 100));
            return slugs;
        }

        // Archive probes for each .club site in sources not yet searched back to ArchiveStart. The sites
        // are added to `started`; `skip` holds the sites already done in an earlier old-giveaway search.
        internal static List<Candidate> ArchiveCandidates(IEnumerable<Candidate> sources, ICollection<string> skip, Dictionary<string, string> started)
        {
            List<Candidate> probes = new List<Candidate>();
            List<string> slugs = ArchiveSlugs();
            foreach (Candidate c in sources)
            {
                if (c == null || string.IsNullOrWhiteSpace(c.Url)) continue;
                string host = GiveawayInfo.HostKey(c.Url);
                if (!host.EndsWith(".club", StringComparison.OrdinalIgnoreCase) || skip.Contains(host) || started.ContainsKey(host)) continue;
                string creator = InferCreator("https://" + host + "/", c.Creator);
                started[host] = creator;
                foreach (string slug in slugs) probes.Add(new Candidate(creator, BuildProbeUrl(host, slug), "archive-probe"));
            }
            return probes;
        }

        private static List<Candidate> GeneratedCandidates()
        {
            List<Candidate> list = new List<Candidate>();
            List<string> slugs = FastProbeSlugs();
            foreach (KeyValuePair<string, string> kv in CreatorDomains)
            {
                foreach (string slug in slugs)
                    list.Add(new Candidate(kv.Key, BuildProbeUrl(kv.Value, slug), "domain-probe"));
            }
            return list;
        }

        private static void AddDiscoveredDomainProbes(List<Candidate> candidates)
        {
            HashSet<string> hosts = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Candidate c in candidates.ToArray())
            {
                try
                {
                    Uri u = new Uri(c.Url);
                    string host = u.Host.ToLowerInvariant();
                    if (host.StartsWith("www.")) host = host.Substring(4);
                    if (host.EndsWith(".club", StringComparison.OrdinalIgnoreCase)) hosts.Add(host);
                }
                catch (Exception swallowed) { Diag.Swallow("Skipping malformed discovered URL", swallowed); }
            }

            foreach (string host in hosts)
            {
                string creator = InferCreator("https://" + host + "/", null);
                foreach (string slug in FastProbeSlugs())
                    candidates.Add(new Candidate(creator, BuildProbeUrl(host, slug), "discovered-domain-probe"));
            }
        }

        // Discovery sources that could not be read (after retries) during the current Deep Search.
        private static int discoveryFailures;
        public static int LastDiscoveryFailures { get { return Volatile.Read(ref discoveryFailures); } }
        // Pages that still could not be reached after every retry in the last Deep Search.
        public static int LastUnreachable { get; private set; }

        // A search site that keeps refusing is left alone for the rest of the Deep Search: more requests only
        // make the block last longer. Host -> failed requests in a row.
        private const int GiveUpAfter = 5;
        private static readonly Dictionary<string, int> sourceTrouble = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);

        private static bool SourceGivenUp(string host)
        {
            int failed;
            lock (sourceTrouble) return sourceTrouble.TryGetValue(host, out failed) && failed >= GiveUpAfter;
        }

        private static void NoteSourceAnswer(string host, bool ok)
        {
            lock (sourceTrouble)
            {
                int failed;
                sourceTrouble.TryGetValue(host, out failed);
                if (failed >= GiveUpAfter) return; // requests already on their way do not reopen it
                sourceTrouble[host] = ok ? 0 : ++failed;
                if (failed != GiveUpAfter || ok) return;
            }
            ActivityLog.Write("WARN", host + " keeps refusing; skipping it for the rest of this Deep Search");
        }

        private static async Task<string> GetStringSafeAsync(string url)
        {
            if (SourceGivenUp(new Uri(url).Host)) return "";
            try { return await GetStringCoreAsync(url); }
            finally { Interlocked.Increment(ref sourcesRead); }
        }

        private static async Task<string> GetStringCoreAsync(string url)
        {
            ActivityLog.Write("SOURCE", "Fetching " + url);
            string host = new Uri(url).Host;
            try
            {
                PageFetch fetched = await FetchPageAsync(url, MaxDiscoveryBytes, false);
                NoteSourceAnswer(host, fetched.Status != 403 && fetched.Status != 429 && fetched.Status < 500);
                if (fetched.Status < 200 || fetched.Status > 299)
                {
                    ActivityLog.Write("ERROR", "HTTP " + fetched.Status + " fetching " + url);
                    if (fetched.Status == 429 || fetched.Status >= 500) Interlocked.Increment(ref discoveryFailures);
                    return "";
                }
                string content = fetched.Body ?? "";
                ActivityLog.Write("SOURCE", "Received " + content.Length + " characters from " + url);
                return content;
            }
            catch (Exception ex)
            {
                NoteSourceAnswer(host, false);
                Interlocked.Increment(ref discoveryFailures);
                ActivityLog.Write("ERROR", "Source failed after retries: " + url + " — " + ex.Message);
                return "";
            }
        }
        private static async Task<List<Candidate>> DiscoverTelegramAsync()
        {
            List<Candidate> found = new List<Candidate>();
            string[] channels = new string[] { "skinclubcreatorsgiveaway", "skinclubcs2" };
            foreach (string channel in channels)
            {
                string raw = await GetStringSafeAsync("https://t.me/s/" + channel);
                found.AddRange(ExtractDirectUrls(raw, "telegram:" + channel));
            }
            return found;
        }

        private static async Task<List<Candidate>> DiscoverYoutubeAsync()
        {
            List<Candidate> found = new List<Candidate>();
            HashSet<string> videoIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            // Broad searches catch newly emerging creators. Partner-specific
            // searches stop a creator such as DrewCS2 from being missed simply
            // because their video does not rank for the generic query.
            string[] genericQueries = new string[]
            {
                "skinclub giveaway", "skinclub cs2 giveaway", "skinclub partner giveaway", "skinclub .club giveaway"
            };

            foreach (string q in genericQueries)
            {
                string raw = await GetStringSafeAsync("https://www.youtube.com/results?search_query=" + Uri.EscapeDataString(q));
                found.AddRange(ExtractDirectUrls(raw, "youtube-search"));
                int added = 0;
                foreach (Match m in VideoIdRegex.Matches(raw))
                {
                    if (videoIds.Count >= 120 || added >= 12) break;
                    if (videoIds.Add(m.Groups[1].Value)) added++;
                }
            }

            object youtubeGate = new object();
            SemaphoreSlim partnerSem = new SemaphoreSlim(4, 4);
            List<Task> partnerTasks = new List<Task>();
            foreach (string partnerName in PartnerSearchNames())
            {
                string partner = partnerName;
                partnerTasks.Add(Task.Run(async delegate
                {
                    await partnerSem.WaitAsync();
                    try
                    {
                        string q = partner + " skinclub";
                        string raw = await GetStringSafeAsync("https://www.youtube.com/results?search_query=" + Uri.EscapeDataString(q));
                        List<Candidate> local = ExtractDirectUrls(raw, "youtube-partner:" + partner);
                        List<string> localIds = new List<string>();
                        foreach (Match m in VideoIdRegex.Matches(raw))
                        {
                            if (localIds.Count >= 2) break;
                            localIds.Add(m.Groups[1].Value);
                        }
                        lock (youtubeGate)
                        {
                            found.AddRange(local);
                            foreach (string id in localIds)
                            {
                                if (videoIds.Count >= 120) break;
                                videoIds.Add(id);
                            }
                        }
                    }
                    finally { partnerSem.Release(); }
                }));
            }
            if (partnerTasks.Count > 0) await Task.WhenAll(partnerTasks);

            SemaphoreSlim sem = new SemaphoreSlim(6, 6);
            List<Task<List<Candidate>>> tasks = new List<Task<List<Candidate>>>();
            foreach (string id in videoIds.Take(120))
            {
                tasks.Add(Task.Run(async delegate
                {
                    await sem.WaitAsync();
                    try
                    {
                        string raw = await GetStringSafeAsync("https://www.youtube.com/watch?v=" + id);
                        return ExtractDirectUrls(raw, "youtube-description");
                    }
                    finally { sem.Release(); }
                }));
            }
            if (tasks.Count > 0)
            {
                List<Candidate>[] batches = await Task.WhenAll(tasks);
                foreach (List<Candidate> batch in batches) found.AddRange(batch);
            }
            return found;
        }

        private static async Task<List<Candidate>> DiscoverPartnerSocialsAsync()
        {
            List<Candidate> found = new List<Candidate>();
            HashSet<string> telegramPages = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            object gate = new object();
            SemaphoreSlim searchSem = new SemaphoreSlim(4, 4);
            List<Task> searchTasks = new List<Task>();

            foreach (string partnerName in PartnerSearchNames())
            {
                string partner = partnerName;
                searchTasks.Add(Task.Run(async delegate
                {
                    await searchSem.WaitAsync();
                    try
                    {
                        string q = "\"" + partner + "\" SkinClub giveaway (YouTube OR X OR Twitter OR Telegram OR Discord OR Instagram OR TikTok OR Twitch OR Kick OR Facebook)";
                        string bing = "https://www.bing.com/search?q=" + Uri.EscapeDataString(q) + "&count=20";
                        string raw = await GetStringSafeAsync(bing);
                        List<Candidate> local = ExtractDirectUrls(raw, "partner-social-search:" + partner);
                        List<string> socials = ExtractSocialUrls(raw);
                        lock (gate)
                        {
                            found.AddRange(local);
                            foreach (string socialUrl in socials)
                            {
                                if (telegramPages.Count >= 60) break;
                                Uri u;
                                if (!Uri.TryCreate(socialUrl, UriKind.Absolute, out u)) continue;
                                if (!u.Host.Equals("t.me", StringComparison.OrdinalIgnoreCase)) continue;
                                if (u.AbsolutePath.StartsWith("/+", StringComparison.Ordinal)) continue;
                                telegramPages.Add(socialUrl);
                            }
                        }
                    }
                    finally { searchSem.Release(); }
                }));
            }
            if (searchTasks.Count > 0) await Task.WhenAll(searchTasks);

            SemaphoreSlim sem = new SemaphoreSlim(4, 4);
            List<Task<List<Candidate>>> tasks = new List<Task<List<Candidate>>>();
            foreach (string page in telegramPages.Take(60))
            {
                tasks.Add(Task.Run(async delegate
                {
                    await sem.WaitAsync();
                    try
                    {
                        string raw = await GetStringSafeAsync(page);
                        return ExtractDirectUrls(raw, "partner-telegram");
                    }
                    finally { sem.Release(); }
                }));
            }
            if (tasks.Count > 0)
            {
                List<Candidate>[] batches = await Task.WhenAll(tasks);
                foreach (List<Candidate> batch in batches) found.AddRange(batch);
            }

            return found;
        }

        private static async Task<List<Candidate>> DiscoverWebAsync()
        {
            List<Candidate> found = new List<Candidate>();
            List<string> queries = new List<string>();
            queries.Add("SkinClub giveaway .club Tickets left");
            queries.Add("SkinClub Time to completion .club");
            queries.Add("SkinClub partner giveaway .club");
            queries.Add("site:x.com/skinclubmedia SkinClub giveaway .club");
            queries.Add("site:x.com/skinclubpartner SkinClub giveaway .club");
            queries.Add("site:t.me/skinclubcs2 giveaway .club");

            foreach (string slug in FastProbeSlugs())
                queries.Add("\"" + slug + "\" SkinClub giveaway .club");

            object gate = new object();
            SemaphoreSlim sem = new SemaphoreSlim(4, 4);
            List<Task> tasks = new List<Task>();
            foreach (string query in queries)
            {
                string q = query;
                tasks.Add(Task.Run(async delegate
                {
                    await sem.WaitAsync();
                    try
                    {
                        string bing = "https://www.bing.com/search?q=" + Uri.EscapeDataString(q) + "&count=50";
                        string raw = await GetStringSafeAsync(bing);
                        List<Candidate> local = ExtractDirectUrls(raw, "web-search");
                        lock (gate) found.AddRange(local);
                    }
                    finally { sem.Release(); }
                }));
            }
            if (tasks.Count > 0) await Task.WhenAll(tasks);
            return found;
        }

        // YouTube and web search bring in very few giveaways (5 of the first 276) for hundreds of large pages,
        // so the automatic Deep Search includes them once a day. The Deep Search button always does.
        internal static readonly TimeSpan WebSearchEvery = TimeSpan.FromHours(24);

        public static bool WebSearchDue(string lastWebSearch, DateTime nowUtc)
        {
            DateTime last;
            if (!DateTime.TryParse(lastWebSearch, System.Globalization.CultureInfo.InvariantCulture,
                System.Globalization.DateTimeStyles.AdjustToUniversal | System.Globalization.DateTimeStyles.AssumeUniversal, out last)) return true;
            // A time in the future means the PC's clock was changed.
            return nowUtc - last >= WebSearchEvery || last - nowUtc > TimeSpan.FromMinutes(10);
        }

        // webSearch: also read YouTube, partner socials and web search, not only the creator sites and Telegram.
        // The result is only returned; the window merges it into the live list and saves that, so a giveaway
        // joined while the scan ran is never written over.
        public static async Task<AppData> DeepScanAsync(AppData data, bool webSearch = true)
        {
            await ScanLock.WaitAsync();
            try
            {
                phase = "Deep Search: reading sources and checking pages";
                Volatile.Write(ref sourcesRead, 0);
                ActivityLog.Write("SCAN", "Deep Search started: creator sites and Telegram" + (webSearch ? ", YouTube, partner socials and web search" : " (YouTube and web search run once a day)"));
                lock (sourceTrouble) sourceTrouble.Clear();
                HashSet<string> known = new HashSet<string>(data.Items.Select(delegate(GiveawayItem x) { return GiveawayKey(x.Url); }), StringComparer.OrdinalIgnoreCase);
                KnownItems = IndexKnown(data);
                ResetChecks(0);
                Volatile.Write(ref discoveryFailures, 0);
                LastUnreachable = 0;

                // Page checks start immediately and overlap with the slower social/search
                // discovery, instead of waiting for every source to finish first. Pages found
                // later are queued as they arrive; a URL is only ever checked once.
                // Giveaways already saved as ended do not change; fetching them again every time only
                // adds load (Refresh skips them for the same reason).
                HashSet<string> endedKeys = new HashSet<string>(
                    data.Items.Where(delegate(GiveawayItem x) { return string.Equals(x.Status, "ended", StringComparison.OrdinalIgnoreCase); })
                              .Select(delegate(GiveawayItem x) { return GiveawayKey(x.Url); }), StringComparer.OrdinalIgnoreCase);
                HashSet<string> queued = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                List<Task<GiveawayItem>> validations = new List<Task<GiveawayItem>>();
                SemaphoreSlim throttle = new SemaphoreSlim(AppSettings.Current.ProbeConcurrency, AppSettings.Current.ProbeConcurrency);
                Action<IEnumerable<Candidate>> enqueue = delegate(IEnumerable<Candidate> items)
                {
                    foreach (Candidate c in items)
                    {
                        if (string.IsNullOrWhiteSpace(c.Url)) continue;
                        string key = GiveawayKey(c.Url);
                        if (key.Length == 0 || endedKeys.Contains(key) || !queued.Add(key)) continue;
                        Interlocked.Increment(ref checksTotal);
                        validations.Add(ValidateAsync(new Candidate(c.Creator, CleanDiscoveredUrl(c.Url), c.Source), throttle));
                    }
                };

                List<Candidate> saved = new List<Candidate>();
                foreach (GiveawayItem i in data.Items)
                    saved.Add(new Candidate(i.Creator, i.Url, string.IsNullOrWhiteSpace(i.Source) ? "saved" : i.Source));

                Task<List<Candidate>> telegram = DiscoverTelegramAsync();
                Task<List<Candidate>> none = Task.FromResult(new List<Candidate>());
                Task<List<Candidate>> youtube = webSearch ? DiscoverYoutubeAsync() : none;
                Task<List<Candidate>> partnerSocials = webSearch ? DiscoverPartnerSocialsAsync() : none;
                Task<List<Candidate>> web = webSearch ? DiscoverWebAsync() : none;

                // Deep Search only looks for new giveaways. Old ones (back to ArchiveStart) are found once
                // per site by the History tab's "Find old giveaways" (FindOldGiveawaysAsync).
                enqueue(saved);
                enqueue(GeneratedCandidates());
                // Every creator domain already saved (for example one added by hand) is probed for its
                // other dated giveaways right away, not only after the slow searches finish.
                List<Candidate> savedDomainProbes = new List<Candidate>(saved);
                AddDiscoveredDomainProbes(savedDomainProbes);
                enqueue(savedDomainProbes);

                List<Candidate> discovered = new List<Candidate>();
                discovered.AddRange(await telegram);
                discovered.AddRange(await youtube);
                discovered.AddRange(await partnerSocials);
                discovered.AddRange(await web);
                discovered.AddRange(saved);

                // Any .club domain discovered from search, Telegram, YouTube, or an
                // existing saved item becomes probeable automatically. This prevents
                // Deep Search from depending only on the hard-coded creator list.
                AddDiscoveredDomainProbes(discovered);
                enqueue(discovered);
                phase = "Deep Search: finishing page checks";
                ActivityLog.Write("SCAN", "Discovery complete; checking " + validations.Count + " unique candidate pages");

                List<GiveawayItem> useful = new List<GiveawayItem>();
                GiveawayItem[] updates = await Task.WhenAll(validations);
                await RetryUnreachableAsync(updates, "Deep Search");
                foreach (GiveawayItem u in updates)
                {
                    string key = GiveawayKey(u.Url);
                    if (u.Status == "active" || u.Status == "ended" || known.Contains(key)) useful.Add(u);
                }
                MergeItems(data, useful);
                await FillMissingPrizePoolsAsync(data);
                phase = "Deep Search: reading quizzes";
                await RefreshQuizzesAsync(data);
                await CheckWinsAsync(data);
                data.LastScan = DateTime.UtcNow.ToString("o");
                data.LastDeepScan = data.LastScan;
                if (webSearch) data.LastWebSearch = data.LastScan;
                ActivityLog.Write("SCAN", "Deep Search complete; " + useful.Count + " useful results saved");
                return data;
            }
            finally { KnownItems = null; phase = "Idle"; ScanLock.Release(); }
        }

        // A page that could not be read at all is not "no giveaway here". Check those again, slowly
        // and a few at a time, before accepting that they are unreachable. Sets LastUnreachable.
        private static async Task RetryUnreachableAsync(GiveawayItem[] updates, string label)
        {
            for (int round = 1; round <= 3; round++)
            {
                List<int> failed = new List<int>();
                for (int i = 0; i < updates.Length; i++) if (updates[i].Unreachable) failed.Add(i);
                if (failed.Count == 0) break;
                phase = label + ": re-checking " + failed.Count + " unreachable pages (round " + round + " of 3)";
                ActivityLog.Write("SCAN", failed.Count + " pages could not be read; checking them again (round " + round + " of 3)");
                Interlocked.Add(ref checksTotal, failed.Count);
                await Task.Delay(2000 * round);
                SemaphoreSlim slow = new SemaphoreSlim(4, 4);
                List<Task<GiveawayItem>> again = new List<Task<GiveawayItem>>();
                foreach (int index in failed)
                    again.Add(ValidateAsync(new Candidate(updates[index].Creator, updates[index].Url, updates[index].Source), slow));
                GiveawayItem[] redone = await Task.WhenAll(again);
                for (int k = 0; k < failed.Count; k++) updates[failed[k]] = redone[k];
            }
            LastUnreachable = updates.Count(delegate(GiveawayItem u) { return u.Unreachable; });
            foreach (GiveawayItem u in updates.Where(delegate(GiveawayItem u) { return u.Unreachable; }))
                ActivityLog.Write("WARN", "Could not reach after retries: " + u.Url + " (" + u.Error + ")");
        }

        // The creator sites (saved giveaways and the built-in list) whose old giveaways have not been
        // searched yet, host -> creator name. Empty once every known site is done.
        public static Dictionary<string, string> PendingArchiveSites(AppData data)
        {
            List<Candidate> sources = new List<Candidate>();
            foreach (GiveawayItem i in data.Items) sources.Add(new Candidate(i.Creator, i.Url, "saved"));
            sources.AddRange(GeneratedCandidates());
            Dictionary<string, string> pending = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            ArchiveCandidates(sources, new HashSet<string>(data.ArchivedHosts ?? new List<string>(), StringComparer.OrdinalIgnoreCase), pending);
            return pending;
        }

        // History tab, "Find old giveaways": checks every creator site not yet done for giveaways back to
        // ArchiveStart, once. A site is marked done (ArchivedHosts) only when all of its pages could be
        // read; a site with unreadable pages is tried again the next time. Deep Search never does this.
        public static async Task<AppData> FindOldGiveawaysAsync(AppData data)
        {
            await ScanLock.WaitAsync();
            try
            {
                phase = "Finding old giveaways";
                if (data.ArchivedHosts == null) data.ArchivedHosts = new List<string>();
                KnownItems = IndexKnown(data);
                ResetChecks(0);
                LastUnreachable = 0;
                List<Candidate> sources = new List<Candidate>();
                foreach (GiveawayItem i in data.Items) sources.Add(new Candidate(i.Creator, i.Url, "saved"));
                sources.AddRange(GeneratedCandidates());
                Dictionary<string, string> sites = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                List<Candidate> probes = ArchiveCandidates(sources, new HashSet<string>(data.ArchivedHosts, StringComparer.OrdinalIgnoreCase), sites);
                ActivityLog.Write("SCAN", "Finding old giveaways on " + sites.Count + " creator site" + (sites.Count == 1 ? "" : "s") +
                    ", back to " + ArchiveStart.ToString("MMMM yyyy", System.Globalization.CultureInfo.InvariantCulture));

                // Pages already saved are not fetched again.
                HashSet<string> known = new HashSet<string>(data.Items.Select(delegate(GiveawayItem x) { return GiveawayKey(x.Url); }), StringComparer.OrdinalIgnoreCase);
                HashSet<string> queued = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                SemaphoreSlim throttle = new SemaphoreSlim(AppSettings.Current.ProbeConcurrency, AppSettings.Current.ProbeConcurrency);
                List<Task<GiveawayItem>> validations = new List<Task<GiveawayItem>>();
                foreach (Candidate c in probes)
                {
                    string key = GiveawayKey(c.Url);
                    if (key.Length == 0 || known.Contains(key) || !queued.Add(key)) continue;
                    Interlocked.Increment(ref checksTotal);
                    validations.Add(ValidateAsync(c, throttle));
                }
                GiveawayItem[] updates = await Task.WhenAll(validations);
                await RetryUnreachableAsync(updates, "Finding old giveaways");

                HashSet<string> unreachableHosts = new HashSet<string>(updates.Where(delegate(GiveawayItem u) { return u.Unreachable; })
                    .Select(delegate(GiveawayItem u) { return GiveawayInfo.HostKey(u.Url); }), StringComparer.OrdinalIgnoreCase);
                foreach (string host in sites.Keys)
                    if (!unreachableHosts.Contains(host) && !data.ArchivedHosts.Contains(host, StringComparer.OrdinalIgnoreCase))
                        data.ArchivedHosts.Add(host);
                List<GiveawayItem> found = updates.Where(delegate(GiveawayItem u) { return u.Status == "active" || u.Status == "ended"; }).ToList();
                LastOldGiveawaysFound = found.Count;
                MergeItems(data, found);
                phase = "Finding old giveaways: reading winners lists";
                await CheckWinsAsync(data);
                ActivityLog.Write("SCAN", "Old-giveaway search complete; " + found.Count + " giveaway page" + (found.Count == 1 ? "" : "s") + " found");
                return data;
            }
            finally { KnownItems = null; phase = "Idle"; ScanLock.Release(); }
        }

        // Pages the last old-giveaway search found (new and already saved ones are both counted).
        public static int LastOldGiveawaysFound { get; private set; }

        public static async Task<GiveawayItem> ValidateOneAsync(string creator, string url)
        {
            // The whole text must be one giveaway link. Matching anywhere inside it would let extra text
            // (spaces, quotes, browser switches) reach the command line of the browser that renders the page.
            string trimmed = (url ?? "").Trim();
            Match whole = DirectUrlRegex.Match(trimmed);
            if (!whole.Success || whole.Index != 0 || whole.Length != trimmed.Length)
                throw new ArgumentException("Use a direct dated creator giveaway URL, for example https://creator.club/010926/");
            url = CleanDiscoveredUrl(whole.Value);
            SemaphoreSlim throttle = new SemaphoreSlim(1, 1);
            ResetChecks(1);
            phase = "Checking the added link";
            try { return await ValidateAsync(new Candidate(creator, url, "manual"), throttle); }
            finally { phase = "Idle"; }
        }

        // Splits pasted text (one link per line, or separated by spaces, commas or semicolons) into
        // giveaway links. Each piece must be one whole dated creator link, exactly as ValidateOneAsync
        // requires, so nothing else from the text can reach a browser's command line. Duplicates are
        // dropped; pieces that are not giveaway links are returned in rejected.
        internal static List<string> ParseLinkList(string text, out List<string> rejected)
        {
            List<string> links = new List<string>();
            rejected = new List<string>();
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string piece in (text ?? "").Split(new[] { ' ', '\t', '\r', '\n', ',', ';' }, StringSplitOptions.RemoveEmptyEntries))
            {
                string token = piece.Trim().Trim('<', '>', '"', '\'', '(', ')', '[', ']');
                if (token.Length == 0) continue;
                Match whole = DirectUrlRegex.Match(token);
                if (!whole.Success || whole.Index != 0 || whole.Length != token.Length) { rejected.Add(piece.Trim()); continue; }
                string url = CleanDiscoveredUrl(whole.Value);
                if (seen.Add(GiveawayKey(url))) links.Add(url);
            }
            return links;
        }

        // Checks several added links at once (a few at a time per site, see FetchPageAsync).
        public static async Task<GiveawayItem[]> ValidateManyAsync(IList<string> urls)
        {
            SemaphoreSlim throttle = new SemaphoreSlim(8, 8);
            ResetChecks(urls.Count);
            phase = "Checking the added links";
            try
            {
                List<Task<GiveawayItem>> checks = new List<Task<GiveawayItem>>();
                foreach (string url in urls) checks.Add(ValidateAsync(new Candidate(null, url, "manual"), throttle));
                return await Task.WhenAll(checks);
            }
            finally { phase = "Idle"; }
        }

        public static void MergeMany(AppData data, IEnumerable<GiveawayItem> items)
        {
            MergeItems(data, items);
            DataStore.Save(data);
        }

        public static void MergeOne(AppData data, GiveawayItem item)
        {
            MergeItems(data, new GiveawayItem[] { item });
            DataStore.Save(data);
        }
    }
}

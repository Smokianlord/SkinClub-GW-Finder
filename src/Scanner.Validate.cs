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
        public static async Task<GiveawayItem> ValidateAsync(Candidate c, SemaphoreSlim throttle)
        {
            await throttle.WaitAsync();
            Interlocked.Increment(ref activeChecks);
            try
            {
                ActivityLog.Write("CHECK", c.Url);
                GiveawayItem item = new GiveawayItem
                {
                    Creator = InferCreator(c.Url, c.Creator), Url = CleanDiscoveredUrl(c.Url), Status = "unknown", Ticket = "-", PromoCode = "-", MinimumDeposit = "-", PrizePool = "-", Deadline = "-",
                    LastChecked = DateTime.UtcNow.ToString("o"), Source = c.Source, Error = null
                };
                try
                {
                    // Headers first, per-site limit, retries for timeouts and 429/5xx (see FetchPageAsync).
                    PageFetch fetched = await FetchPageAsync(c.Url, MaxPageBytes, true);
                    if (fetched.Status < 200 || fetched.Status > 299)
                    {
                        item.Error = "HTTP " + fetched.Status;
                        // 429 and 5xx mean the site was busy, not that the page is absent.
                        item.Unreachable = fetched.Status == 429 || fetched.Status >= 500;
                        return item;
                    }
                    // Keep the requested giveaway identity on failures and redirects.
                    // A redirect to a homepage must not orphan the saved dated entry.
                    if (!string.Equals(GiveawayKey(c.Url), GiveawayKey(fetched.FinalUrl), StringComparison.OrdinalIgnoreCase))
                    {
                        item.Error = "Page redirected to a different giveaway or homepage";
                        return item;
                    }
                    string html = fetched.Body;
                    ParseResult p = ParsePage(html);
                    if (p.EmptyPage)
                    {
                        // Everything saved stays as it is, and the page is tried again like a busy site.
                        item.Error = "The site is showing an empty page (0/0 tickets); saved numbers were kept";
                        item.Unreachable = true;
                        return item;
                    }
                    item.Status = p.Status;
                    item.Ticket = p.Ticket;
                    if (HasValue(p.Participants)) item.Participants = p.Participants;
                    if (p.Status != "unknown") item.ReadAt = item.LastChecked;
                    // Only a code ending with the URL's DDMMYY slug is the entry code. Ended pages show
                    // an unrelated code instead; taking it would overwrite the real, saved one.
                    item.PromoCode = GiveawayInfo.EntryCodeOrDash(p.PromoCode, item.Url);
                    item.MinimumDeposit = (p.PromoCode != "-" && item.PromoCode == "-") ? "-" : p.MinimumDeposit;
                    item.Deadline = p.Deadline;
                    item.PrizePool = p.PrizePool;
                    bool deadlineFromPage = item.Deadline != "-";

                    // Current SkinClub creator pages can inject the hour countdown only
                    // after JavaScript runs. If the direct fetch has a live giveaway but
                    // no deadline, use the installed Edge/Chrome engine to render the DOM
                    // and convert the resulting remaining-hours value to a calendar date.
                    bool activePage = string.Equals(item.Status, "active", StringComparison.OrdinalIgnoreCase);

                    // Re-use metadata we already resolved on an earlier pass. Launching a
                    // headless browser for every saved page on every refresh was the main
                    // reason refreshes took minutes; the deadline/promo/deposit of a running
                    // giveaway do not change once known.
                    bool recentlyRendered = false;
                    DateTime? lastRenderedAt = null;
                    GiveawayItem prior = null;
                    Dictionary<string, GiveawayItem> priorMap = KnownItems;
                    if (priorMap != null) priorMap.TryGetValue(GiveawayKey(c.Url), out prior);
                    if (prior != null)
                    {
                        item.RenderedAt = prior.RenderedAt;
                        DateTime renderedAt;
                        if (DateTime.TryParse(prior.RenderedAt, System.Globalization.CultureInfo.InvariantCulture,
                            System.Globalization.DateTimeStyles.RoundtripKind, out renderedAt))
                            lastRenderedAt = renderedAt.ToUniversalTime();
                        recentlyRendered = lastRenderedAt.HasValue && DateTime.UtcNow - lastRenderedAt.Value < MetadataRetryInterval;
                        if (activePage)
                        {
                            DateTime knownDeadline;
                            if (item.Deadline == "-" && !string.IsNullOrWhiteSpace(prior.Deadline) && prior.Deadline != "-" &&
                                DateTime.TryParse(prior.Deadline, out knownDeadline) && knownDeadline.Date >= DateTime.Now.Date)
                                item.Deadline = prior.Deadline;
                        }
                        if (item.PromoCode == "-" && GiveawayInfo.IsEntryCodeFor(prior.PromoCode, item.Url))
                            item.PromoCode = prior.PromoCode;
                        if (item.MinimumDeposit == "-" && !string.IsNullOrWhiteSpace(prior.MinimumDeposit) && prior.MinimumDeposit != "-")
                            item.MinimumDeposit = prior.MinimumDeposit;
                        if (item.PrizePool == "-" && HasValue(prior.PrizePool))
                            item.PrizePool = prior.PrizePool;
                    }

                    bool missingMetadata = (item.PromoCode == "-" || item.MinimumDeposit == "-") && !recentlyRendered;
                    // The saved deadline is only a fallback: the live timer decides (an extended giveaway
                    // would otherwise keep its old date forever).
                    bool needsRenderedDeadline = NeedsDeadlineRender(activePage, deadlineFromPage, item.Deadline != "-",
                        lastRenderedAt, recentlyRendered, RecheckDeadlines,
                        TimeSpan.FromMinutes(AppSettings.Current.DeadlineRecheckMinutes), DateTime.UtcNow);

                    // Deep Search generates some guessed date URLs as a safety net. A guessed URL
                    // that merely returns HTTP 200 must not launch a full Chromium/CDP session.
                    // That regression turned a ~1 minute scan into a multi-minute scan. Only use
                    // the expensive rendered fallback when the static response actually looks like
                    // a giveaway, or when the URL came from a real saved/social/manual discovery.
                    bool generatedProbe = string.Equals(c.Source, "domain-probe", StringComparison.OrdinalIgnoreCase) ||
                        string.Equals(c.Source, "discovered-domain-probe", StringComparison.OrdinalIgnoreCase) ||
                        // The old-giveaway search guesses dates too; some sites answer any date with a page.
                        string.Equals(c.Source, "archive-probe", StringComparison.OrdinalIgnoreCase);
                    bool staticGiveawaySignal = !string.Equals(item.Status, "unknown", StringComparison.OrdinalIgnoreCase) ||
                        Regex.IsMatch(html, @"tickets?\s*(?:left|remaining)[^0-9]{0,40}[0-9]+\s*/\s*[0-9]+|time\s*to\s*completion", RegexOptions.IgnoreCase);
                    // An ended page no longer shows the entry code or deposit, so rendering it in a
                    // browser can only return unrelated values; keep what was saved while it was live.
                    bool endedPage = string.Equals(item.Status, "ended", StringComparison.OrdinalIgnoreCase);
                    bool allowRenderedMetadata = missingMetadata && !endedPage && (!generatedProbe || staticGiveawaySignal);

                    // Promo/minimum-deposit values may also be client-rendered on already-ended
                    // giveaways. Saved/social links can still use the rendered metadata path.
                    if (!QuickRefresh && (allowRenderedMetadata || needsRenderedDeadline))
                    {
                        if (RecheckDeadlines) ForgetRenderedCache(item.Url);
                        RenderedFields rendered = await FetchRenderedFieldsAsync(item.Url, !RecheckDeadlines);
                        item.RenderedAt = DateTime.UtcNow.ToString("o");
                        string renderedCode = GiveawayInfo.EntryCodeOrDash(rendered.PromoCode, item.Url);
                        if (renderedCode != "-")
                        {
                            item.PromoCode = renderedCode;
                            if (rendered.MinimumDeposit != "-") item.MinimumDeposit = rendered.MinimumDeposit;
                        }

                        // Only let rendered timer data alter the deadline/status for a page that
                        // was parsed as active. For ended/unknown pages we are here solely to
                        // backfill metadata, avoiding the old deadline reclassification problem.
                        // A date written into the page wins: a browser shows it in this computer's time
                        // zone, where an end at 23:59 UTC can be the next day.
                        if (activePage && !deadlineFromPage && rendered.Deadline != "-")
                        {
                            item.Deadline = rendered.Deadline;
                            if (string.Equals(rendered.Deadline, "Ended", StringComparison.OrdinalIgnoreCase))
                                item.Status = "ended";
                        }
                    }
                    return item;
                }
                catch (Exception ex)
                {
                    item.Error = ex.Message.Length > 160 ? ex.Message.Substring(0, 160) : ex.Message;
                    // The page was not read at all (timeout, connection reset, ...): never treat
                    // this as "no giveaway here"; Deep Search retries it and reports what stays unreachable.
                    item.Unreachable = true;
                    return item;
                }
                finally { ActivityLog.Write(item.Error == null ? "RESULT" : "ERROR", c.Url + " — " + item.Status + (item.Error == null ? "" : ": " + item.Error)); }
            }
            finally
            {
                Interlocked.Decrement(ref activeChecks);
                Interlocked.Increment(ref checksDone);
                throttle.Release();
            }
        }

        // A scan works on a copy of the data. When it finishes, fold its findings into the live data
        // instead of replacing it, so anything the user did meanwhile (joining a giveaway, adding a
        // link) is kept. The scan owns what it read from the pages; the user owns Joined/JoinedAt.
        public static void ApplyScanResults(AppData live, AppData scanned)
        {
            Dictionary<string, GiveawayItem> byKey = new Dictionary<string, GiveawayItem>(StringComparer.OrdinalIgnoreCase);
            foreach (GiveawayItem i in live.Items)
                if (i != null && !string.IsNullOrWhiteSpace(i.Url)) byKey[GiveawayKey(i.Url)] = i;

            foreach (GiveawayItem s in scanned.Items)
            {
                if (s == null || string.IsNullOrWhiteSpace(s.Url)) continue;
                GiveawayItem current;
                if (!byKey.TryGetValue(GiveawayKey(s.Url), out current))
                {
                    live.Items.Add(s);
                    byKey[GiveawayKey(s.Url)] = s;
                    continue;
                }
                current.ProfileWins = JoinProfileWins(current.ProfileWins, s.ProfileWins);
                // Results for another Steam profile than the scan's are kept aside, not shown.
                if (s.WinIdentity != null && ProfileOf(s.WinIdentity) != ProfileOf(current.WinIdentity)) SwitchProfile(current, s.WinIdentity);
                if (s.ResultsCheckedAt != null || current.ResultsCheckedAt == null)
                {
                    current.WonPrize = s.WonPrize;
                    current.ResultsCheckedAt = s.ResultsCheckedAt;
                    current.WinIdentity = s.WinIdentity;
                }
                // A sync that arrived while the scan ran may have brought a newer read of this page.
                if (IsNewerRead(current.ReadAt, s.ReadAt)) continue;
                current.Creator = s.Creator;
                current.Url = s.Url;
                current.Status = s.Status;
                current.Ticket = s.Ticket;
                current.Participants = s.Participants;
                current.ReadAt = s.ReadAt;
                current.PromoCode = s.PromoCode;
                current.MinimumDeposit = s.MinimumDeposit;
                if (HasValue(s.PrizePool)) current.PrizePool = s.PrizePool;
                current.Deadline = s.Deadline;
                current.LastChecked = s.LastChecked;
                current.Source = s.Source;
                current.Error = s.Error;
                current.RenderedAt = s.RenderedAt;
                current.HistorySince = s.HistorySince;
            }
            // The quiz list is replaced as a whole (the user never edits it).
            if (scanned.Quizzes != null && scanned.Quizzes.Count > 0) live.Quizzes = scanned.Quizzes;
            live.LastScan = scanned.LastScan;
            live.LastDeepScan = scanned.LastDeepScan;
            if (scanned.LastWebSearch != null) live.LastWebSearch = scanned.LastWebSearch;
            if (scanned.ArchivedHosts != null)
            {
                if (live.ArchivedHosts == null) live.ArchivedHosts = new List<string>();
                foreach (string host in scanned.ArchivedHosts)
                    if (!live.ArchivedHosts.Contains(host, StringComparer.OrdinalIgnoreCase)) live.ArchivedHosts.Add(host);
            }
        }

        // Giveaways saved before the prize pool was recorded, and ended ones (which Refresh does not
        // re-check), get their prize pool read once from their page. Nothing else about them changes.
        private static async Task FillMissingPrizePoolsAsync(AppData data)
        {
            List<GiveawayItem> missing = data.Items.Where(delegate(GiveawayItem i)
            {
                return i != null && !string.IsNullOrWhiteSpace(i.Url) && !HasValue(i.PrizePool);
            }).Take(80).ToList();
            if (missing.Count == 0) return;
            phase = "Refresh: reading prize pools";
            SemaphoreSlim gate = new SemaphoreSlim(8, 8);
            int found = 0;
            List<Task> reads = new List<Task>();
            foreach (GiveawayItem item in missing)
            {
                GiveawayItem target = item;
                reads.Add(Task.Run(async delegate
                {
                    await gate.WaitAsync();
                    try
                    {
                        PageFetch page = await FetchPageAsync(target.Url, MaxPageBytes, true);
                        string pool = page.Body == null ? "-" : PrizePoolFromHtml(page.Body);
                        if (HasValue(pool)) { target.PrizePool = pool; Interlocked.Increment(ref found); }
                    }
                    catch (Exception ex) { Diag.Swallow("Reading the prize pool of " + target.Url, ex); }
                    finally { gate.Release(); }
                }));
            }
            await Task.WhenAll(reads);
            ActivityLog.Write("SCAN", "Prize pool read for " + found + " of " + missing.Count + " saved giveaways that had none");
        }

        private static bool HasValue(string value)
        {
            return !string.IsNullOrWhiteSpace(value) && value.Trim() != "-";
        }

        // True when page read a happened after page read b (ISO UTC times; no time means never read).
        internal static bool IsNewerRead(string a, string b)
        {
            DateTimeOffset at, bt;
            System.Globalization.CultureInfo inv = System.Globalization.CultureInfo.InvariantCulture;
            if (!DateTimeOffset.TryParse(a, inv, System.Globalization.DateTimeStyles.AssumeUniversal, out at)) return false;
            return !DateTimeOffset.TryParse(b, inv, System.Globalization.DateTimeStyles.AssumeUniversal, out bt) || at > bt;
        }

        private static bool HasFutureDeadline(GiveawayItem item)
        {
            DateTime when;
            return item != null && DateTime.TryParse(item.Deadline, out when) && when.Date >= DateTime.Now.Date;
        }

        private static void MergeItems(AppData data, IEnumerable<GiveawayItem> updates)
        {
            Dictionary<string, GiveawayItem> byUrl = new Dictionary<string, GiveawayItem>(StringComparer.OrdinalIgnoreCase);
            foreach (GiveawayItem i in data.Items)
            {
                if (i.Url != null) byUrl[GiveawayKey(i.Url)] = i;
            }
            foreach (GiveawayItem u in updates)
            {
                string key = GiveawayKey(u.Url);
                GiveawayItem existing;
                if (byUrl.TryGetValue(key, out existing))
                {
                    // A failed/ambiguous check must not move an already-known giveaway
                    // out of Active or History. Only a successful active/ended parse may
                    // change its classification.
                    // An ended giveaway is also not reopened by a page that merely lacks an "ended"
                    // signal (a missing deadline, an unfamiliar word for "end"): it needs a real,
                    // future deadline, which is what an extended giveaway would show.
                    bool endedStaysEnded = u.Status == "active" &&
                        string.Equals(existing.Status, "ended", StringComparison.OrdinalIgnoreCase) && !HasFutureDeadline(u);
                    if (endedStaysEnded ||
                        (u.Status == "unknown" &&
                        (string.Equals(existing.Status, "active", StringComparison.OrdinalIgnoreCase) ||
                         string.Equals(existing.Status, "ended", StringComparison.OrdinalIgnoreCase))))
                    {
                        // Keep the known classification, but do not discard metadata that the
                        // rendered-page fallback successfully recovered. This is especially
                        // important for Joined items saved before promocode/deposit support.
                        if (!string.IsNullOrWhiteSpace(u.PromoCode) && u.PromoCode != "-")
                            existing.PromoCode = u.PromoCode;
                        if (!string.IsNullOrWhiteSpace(u.MinimumDeposit) && u.MinimumDeposit != "-")
                            existing.MinimumDeposit = u.MinimumDeposit;
                        if (!string.IsNullOrWhiteSpace(u.Ticket) && u.Ticket != "-")
                            existing.Ticket = u.Ticket;
                        if (HasValue(u.Participants)) existing.Participants = u.Participants;
                        if (u.ReadAt != null) existing.ReadAt = u.ReadAt;
                        if (HasValue(u.PrizePool)) existing.PrizePool = u.PrizePool;

                        existing.LastChecked = u.LastChecked;
                        existing.Error = u.Error;
                        if (!string.IsNullOrWhiteSpace(u.RenderedAt)) existing.RenderedAt = u.RenderedAt;
                        if (!string.IsNullOrWhiteSpace(u.Source)) existing.Source = u.Source;
                    }
                    else
                    {
                        bool wasEnded = string.Equals(existing.Status, "ended", StringComparison.OrdinalIgnoreCase);
                        bool isEnded = string.Equals(u.Status, "ended", StringComparison.OrdinalIgnoreCase);

                        existing.Creator = u.Creator;
                        existing.Url = CleanDiscoveredUrl(u.Url);
                        existing.Status = u.Status;
                        // An ended page may no longer show its tickets; keep the last count then.
                        if (HasValue(u.Ticket) || !isEnded) existing.Ticket = u.Ticket;
                        if (HasValue(u.Participants)) existing.Participants = u.Participants;
                        if (u.ReadAt != null) existing.ReadAt = u.ReadAt;
                        if (!string.IsNullOrWhiteSpace(u.PromoCode) && u.PromoCode != "-") existing.PromoCode = u.PromoCode;
                        else if (string.IsNullOrWhiteSpace(existing.PromoCode)) existing.PromoCode = "-";
                        if (!string.IsNullOrWhiteSpace(u.MinimumDeposit) && u.MinimumDeposit != "-") existing.MinimumDeposit = u.MinimumDeposit;
                        else if (string.IsNullOrWhiteSpace(existing.MinimumDeposit)) existing.MinimumDeposit = "-";
                        if (HasValue(u.PrizePool)) existing.PrizePool = u.PrizePool;
                        existing.Deadline = u.Deadline; existing.LastChecked = u.LastChecked;
                        existing.Source = u.Source; existing.Error = u.Error;
                        if (!string.IsNullOrWhiteSpace(u.RenderedAt)) existing.RenderedAt = u.RenderedAt;

                        if (isEnded)
                        {
                            if (!wasEnded || string.IsNullOrWhiteSpace(existing.HistorySince))
                                existing.HistorySince = DateTime.UtcNow.ToString("o");
                        }
                        else
                        {
                            existing.HistorySince = null;
                        }
                    }
                }
                else
                {
                    u.Url = CleanDiscoveredUrl(u.Url);
                    if (string.Equals(u.Status, "ended", StringComparison.OrdinalIgnoreCase))
                        u.HistorySince = GiveawayInfo.FirstSeenEnded(u.Url, DateTime.UtcNow).ToString("o");
                    data.Items.Add(u);
                    byUrl[key] = u;
                }
            }
        }

        public static async Task<AppData> RefreshSavedAsync(AppData data)
        {
            await ScanLock.WaitAsync();
            try
            {
                phase = "Refresh: checking saved pages";
                ActivityLog.Write("SCAN", "Refreshing saved giveaways");
                List<Candidate> cs = new List<Candidate>();
                foreach (GiveawayItem i in data.Items)
                {
                    // Ended giveaways are already saved in History. Re-checking
                    // them on every app launch can reclassify or delay History
                    // unnecessarily. Keep them persisted until normal retention
                    // cleanup removes them. Active/unknown items still refresh.
                    if (string.Equals(i.Status, "ended", StringComparison.OrdinalIgnoreCase))
                    {
                        // An ended page no longer shows its entry code or deposit, so there is
                        // nothing left to backfill: keep what was saved while it was live.
                        continue;
                    }
                    cs.Add(new Candidate(i.Creator, i.Url, string.IsNullOrWhiteSpace(i.Source) ? "saved" : i.Source));
                }
                KnownItems = IndexKnown(data);
                SemaphoreSlim throttle = new SemaphoreSlim(AppSettings.Current.ProbeConcurrency, AppSettings.Current.ProbeConcurrency);
                List<Task<GiveawayItem>> tasks = new List<Task<GiveawayItem>>();
                ResetChecks(cs.Count);
                foreach (Candidate c in cs) tasks.Add(ValidateAsync(c, throttle));
                GiveawayItem[] updates = tasks.Count == 0 ? new GiveawayItem[0] : await Task.WhenAll(tasks);
                MergeItems(data, updates);
                await FillMissingPrizePoolsAsync(data);
                phase = "Refresh: reading quizzes";
                await RefreshQuizzesAsync(data);
                await CheckWinsAsync(data);
                data.LastScan = DateTime.UtcNow.ToString("o");
                ActivityLog.Write("SCAN", "Refresh complete; " + updates.Length + " pages checked");
                return data;
            }
            finally { KnownItems = null; phase = "Idle"; ScanLock.Release(); }
        }

    }
}

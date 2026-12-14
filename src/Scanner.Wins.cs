using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace SkinClubGiveawayDesktop
{
    // One row of a giveaway's winners list: who won (their Steam profile and name) and what.
    public class GiveawayWinner
    {
        public string SteamId;   // SteamID64 from a /profiles/<id> link, or null
        public string Vanity;    // custom name from an /id/<name> link, or null
        public string Nickname;
        public string Prize;
    }

    // Finds your prizes in the winners lists of ended giveaways.
    //
    // A creator page lists the people in a table. While the giveaway runs, the rows are participants
    // and their tickets; once it has been drawn, each row is a winner with a link to their Steam
    // profile and the prize they won. Rows that carry a prize are wins; nothing else is.
    // Since December 2026 the table is made of <div class="club-table__row"> rows and a prize has the
    // skin's picture (club-skin-in-table); ended pages also list everyone else, without a prize.
    public static partial class Scanner
    {
        private static readonly Regex TableRowRegex = new Regex(@"<tr\b[^>]*>(.*?)</tr>",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex WinnerProfileRegex = new Regex(@"steamcommunity\.com/(profiles|id)/([^""'/?#\s<>]+)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex WinnerNickRegex = new Regex(@"nick-name-el__text[""'][^>]*>(.*?)</div>",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex PrizeTitleRegex = new Regex(@"prize-t-area-el-(?:main|sub)-title[""'][^>]*>(.*?)</div>",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex DivRowRegex = new Regex(@"<div\b[^>]*\bclub-table__row\b[^>]*>", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex CellTextRegex = new Regex(@"<div\b[^>]*\bclub-text-14[^>]*>(.*?)</div>",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex TagRegex = new Regex(@"<[^>]+>", RegexOptions.Compiled);
        private static readonly Regex SteamId64Regex = new Regex(@"^(7656\d{13})$", RegexOptions.Compiled);
        private static readonly Regex SteamXmlId64Regex = new Regex(@"<steamID64>\s*(7656\d{13})\s*</steamID64>", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // How long after a giveaway ends its page is re-read while no winners list is published yet.
        private static readonly TimeSpan ResultsWaitWindow = TimeSpan.FromDays(14);

        private static readonly Dictionary<string, string> VanityCache = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);

        public static List<GiveawayWinner> ParseWinners(string html)
        {
            List<GiveawayWinner> winners = ParseDivWinners(html);
            if (winners.Count > 0) return winners;
            if (string.IsNullOrEmpty(html) || html.IndexOf("nick-name-el", StringComparison.OrdinalIgnoreCase) < 0) return winners;
            foreach (Match row in TableRowRegex.Matches(html))
            {
                string cells = row.Groups[1].Value;
                if (cells.IndexOf("nick-name-el", StringComparison.OrdinalIgnoreCase) < 0) continue;
                List<string> titles = PrizeTitleRegex.Matches(cells).Cast<Match>()
                    .Select(delegate(Match m) { return CleanText(m.Groups[1].Value); })
                    .Where(delegate(string t) { return t.Length > 0; }).ToList();
                if (titles.Count == 0) continue; // a participant, not a winner

                GiveawayWinner w = new GiveawayWinner();
                SetProfile(w, WinnerProfileRegex.Match(cells));
                Match nick = WinnerNickRegex.Match(cells);
                w.Nickname = nick.Success ? CleanText(nick.Groups[1].Value) : "";
                w.Prize = FormatPrize(titles);
                winners.Add(w);
            }
            return winners;
        }

        private static void SetProfile(GiveawayWinner w, Match profile)
        {
            if (!profile.Success) return;
            string value = WebUtility.UrlDecode(profile.Groups[2].Value);
            if (string.Equals(profile.Groups[1].Value, "profiles", StringComparison.OrdinalIgnoreCase)) w.SteamId = value;
            else w.Vanity = value;
        }

        private static List<GiveawayWinner> ParseDivWinners(string html)
        {
            List<GiveawayWinner> winners = new List<GiveawayWinner>();
            if (string.IsNullOrEmpty(html) || html.IndexOf("club-skin-in-table", StringComparison.OrdinalIgnoreCase) < 0) return winners;
            MatchCollection rows = DivRowRegex.Matches(html);
            for (int n = 0; n < rows.Count; n++)
            {
                int from = rows[n].Index + rows[n].Length;
                int to = n + 1 < rows.Count ? rows[n + 1].Index : html.Length;
                string row = html.Substring(from, to - from);
                int skin = row.IndexOf("club-skin-in-table", StringComparison.OrdinalIgnoreCase);
                if (skin < 0) continue; // took part, won nothing
                // The prize cell ends where the next cell starts (after the last row the page goes on).
                int end = row.IndexOf("club-table__cell", skin, StringComparison.OrdinalIgnoreCase);
                string prizeCell = end < 0 ? row.Substring(skin, Math.Min(4000, row.Length - skin)) : row.Substring(skin, end - skin);
                List<string> titles = CellTextRegex.Matches(prizeCell).Cast<Match>()
                    .Select(delegate(Match m) { return CleanText(m.Groups[1].Value); })
                    .Where(delegate(string t) { return t.Length > 0; }).ToList();
                Match profile = WinnerProfileRegex.Match(row, 0, skin);
                if (titles.Count == 0 || !profile.Success) continue;
                GiveawayWinner w = new GiveawayWinner();
                SetProfile(w, profile);
                Match nick = CellTextRegex.Match(row, profile.Index, skin - profile.Index);
                w.Nickname = nick.Success ? CleanText(nick.Groups[1].Value) : "";
                w.Prize = FormatPrize(titles);
                winners.Add(w);
            }
            return winners;
        }

        // "★ Talon Knife", "Fade", "Minimal Wear" -> "★ Talon Knife | Fade (Minimal Wear)".
        internal static string FormatPrize(List<string> titles)
        {
            string prize = titles[0];
            if (titles.Count > 1) prize += " | " + titles[1];
            if (titles.Count > 2) prize += " (" + string.Join(", ", titles.Skip(2).ToArray()) + ")";
            return prize;
        }

        private static string CleanText(string html)
        {
            string text = WebUtility.HtmlDecode(TagRegex.Replace(html ?? "", " "));
            return Regex.Replace(text, @"\s+", " ").Trim();
        }

        // What you typed in Settings, as a comparable key: "id:<SteamID64>" for a profile link or ID,
        // "vanity:<name>" for a steamcommunity.com/id/<name> link, "name:<steam name>" otherwise.
        // An empty string means no identity is set.
        public static string IdentityKey(string input)
        {
            string s = (input ?? "").Trim();
            if (s.Length == 0) return "";
            Match profile = WinnerProfileRegex.Match(s);
            if (profile.Success)
            {
                string value = WebUtility.UrlDecode(profile.Groups[2].Value).Trim();
                if (string.Equals(profile.Groups[1].Value, "profiles", StringComparison.OrdinalIgnoreCase)) return "id:" + value;
                return "vanity:" + value.ToLowerInvariant();
            }
            if (SteamId64Regex.IsMatch(s)) return "id:" + s;
            return "name:" + NormalizeName(s);
        }

        private static string NormalizeName(string name)
        {
            return Regex.Replace(WebUtility.HtmlDecode(name ?? ""), @"\s+", " ").Trim().ToLowerInvariant();
        }

        public static bool IsWinFor(GiveawayWinner w, string key)
        {
            if (w == null || string.IsNullOrEmpty(key)) return false;
            if (key.StartsWith("id:", StringComparison.Ordinal))
                return string.Equals(w.SteamId, key.Substring(3), StringComparison.Ordinal);
            if (key.StartsWith("vanity:", StringComparison.Ordinal))
                return string.Equals(w.Vanity, key.Substring(7), StringComparison.OrdinalIgnoreCase);
            if (key.StartsWith("name:", StringComparison.Ordinal))
                return NormalizeName(w.Nickname) == key.Substring(5);
            return false;
        }

        // Winners lists link to /profiles/<SteamID64>, so a custom /id/<name> link is turned into its
        // SteamID64 once (Steam's public profile XML). Falls back to the custom name if that fails.
        private static async Task<string> ResolveIdentityKeyAsync(string input)
        {
            string key = IdentityKey(input);
            if (!key.StartsWith("vanity:", StringComparison.Ordinal)) return key;
            string vanity = key.Substring(7);
            lock (VanityCache) { string known; if (VanityCache.TryGetValue(vanity, out known)) return known; }
            string resolved = key;
            try
            {
                PageFetch f = await FetchPageAsync("https://steamcommunity.com/id/" + Uri.EscapeDataString(vanity) + "/?xml=1", 256 * 1024, false);
                Match m = f.Body == null ? Match.Empty : SteamXmlId64Regex.Match(f.Body);
                if (m.Success) resolved = "id:" + m.Groups[1].Value;
            }
            catch (Exception ex) { Diag.Swallow("Looking up the Steam profile " + vanity, ex); }
            lock (VanityCache) VanityCache[vanity] = resolved;
            return resolved;
        }

        // Reads the winners list of each ended giveaway that still needs it and records your prizes.
        // A page is read again only while its list may still be published (14 days after it ended) or
        // when the Steam identity in Settings changed. Returns how many new wins were found.
        internal static async Task<int> CheckWinsAsync(AppData data)
        {
            string input = AppSettings.Current.SteamIdentity;
            if (data == null || string.IsNullOrWhiteSpace(input)) return 0;
            string key = await ResolveIdentityKeyAsync(input);
            if (key.Length == 0) return 0;

            DateTime now = DateTime.UtcNow;
            List<GiveawayItem> due = data.Items.Where(delegate(GiveawayItem i)
            {
                if (i == null || !string.Equals(i.Status, "ended", StringComparison.OrdinalIgnoreCase)) return false;
                if (!string.Equals(i.WinIdentity, key, StringComparison.Ordinal)) return true;
                return string.IsNullOrEmpty(i.ResultsCheckedAt) && now - GiveawayInfo.Recency(i) < ResultsWaitWindow;
            }).ToList();
            if (due.Count == 0) return 0;

            phase = "Checking winners lists for your prizes";
            ActivityLog.Write("WINS", "Checking " + due.Count + " ended giveaway" + (due.Count == 1 ? "" : "s") + " for your prizes");
            SemaphoreSlim gate = new SemaphoreSlim(AppSettings.Current.ProbeConcurrency, AppSettings.Current.ProbeConcurrency);
            Interlocked.Add(ref checksTotal, due.Count);
            List<Task<List<GiveawayWinner>>> reads = due.Select(delegate(GiveawayItem i) { return ReadWinnersAsync(i.Url, gate); }).ToList();
            List<GiveawayWinner>[] lists = await Task.WhenAll(reads);

            int newWins = 0;
            string stamp = now.ToString("o");
            for (int n = 0; n < due.Count; n++)
            {
                GiveawayItem item = due[n];
                List<GiveawayWinner> winners = lists[n];
                if (winners == null) continue;          // page not read: try again next time
                item.WinIdentity = key;
                if (winners.Count == 0) continue;       // no winners list on the page yet
                string prize = string.Join("; ", winners.Where(delegate(GiveawayWinner w) { return IsWinFor(w, key); })
                    .Select(delegate(GiveawayWinner w) { return w.Prize; }).ToArray());
                if (prize.Length > 0 && string.IsNullOrEmpty(item.WonPrize))
                {
                    newWins++;
                    ActivityLog.Write("WON", item.Creator + " " + item.Url + " — " + prize);
                }
                item.WonPrize = prize;
                item.ResultsCheckedAt = stamp;
            }
            ActivityLog.Write("WINS", "Winners lists checked; " + newWins + " new win" + (newWins == 1 ? "" : "s"));
            return newWins;
        }

        private static async Task<List<GiveawayWinner>> ReadWinnersAsync(string url, SemaphoreSlim gate)
        {
            await gate.WaitAsync();
            try
            {
                PageFetch f = await FetchPageAsync(url, MaxPageBytes, true);
                if (f.Status < 200 || f.Status > 299 || f.Body == null) return null;
                return ParseWinners(f.Body);
            }
            catch (Exception ex)
            {
                Diag.Swallow("Reading the winners list of " + url, ex);
                return null;
            }
            finally
            {
                Interlocked.Increment(ref checksDone);
                gate.Release();
            }
        }
    }
}

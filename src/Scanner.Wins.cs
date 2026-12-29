using System;
using System.Collections.Concurrent;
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
    // skin's picture (club-skin-in-table) or, for free coins, the coin icon; ended pages also list everyone
    // else, without a prize.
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
        // A skin in the page's prize list: type, name and, when given, its condition ("Minimal Wear").
        private static readonly Regex PrizeCardRegex = new Regex(@"<p\b[^>]*\bclub-h4-title\b[^>]*>(.{0,400}?)</p>\s*<h3\b[^>]*\bclub-h4-title\b[^>]*>(.{0,400}?)</h3>\s*(?:<p\b[^>]*\bclub-text-16-caps[^>]*>(.{0,200}?)</p>)?",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex ConditionRegex = new Regex(@"factory new|minimal wear|field-tested|well-worn|battle-scarred", RegexOptions.IgnoreCase | RegexOptions.Compiled);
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
            if (string.IsNullOrEmpty(html) || PrizeStart(html) < 0) return winners;
            Dictionary<string, string> conditions = PrizeConditions(html);
            MatchCollection rows = DivRowRegex.Matches(html);
            for (int n = 0; n < rows.Count; n++)
            {
                int from = rows[n].Index + rows[n].Length;
                int to = n + 1 < rows.Count ? rows[n + 1].Index : html.Length;
                string row = html.Substring(from, to - from);
                int skin = PrizeStart(row);
                if (skin < 0) continue; // took part, won nothing
                // The prize cell ends where the next cell starts (after the last row the page goes on).
                int end = row.IndexOf("club-table__cell", skin, StringComparison.OrdinalIgnoreCase);
                string prizeCell = end < 0 ? row.Substring(skin, Math.Min(4000, row.Length - skin)) : row.Substring(skin, end - skin);
                List<string> titles = CellTextRegex.Matches(prizeCell).Cast<Match>()
                    .Select(delegate(Match m) { return CleanText(m.Groups[1].Value); })
                    .Where(delegate(string t) { return t.Length > 0; }).ToList();
                Match profile = WinnerProfileRegex.Match(row, 0, skin);
                if (titles.Count == 0 || !profile.Success) continue;
                string condition;
                // Some names have it already: "Doppler (Factory New) Phase 3".
                if (titles.Count == 2 && !ConditionRegex.IsMatch(titles[1]) &&
                    conditions.TryGetValue(titles[0] + "\n" + titles[1], out condition) && condition.Length > 0) titles.Add(condition);
                GiveawayWinner w = new GiveawayWinner();
                SetProfile(w, profile);
                Match nick = CellTextRegex.Match(row, profile.Index, skin - profile.Index);
                w.Nickname = nick.Success ? CleanText(nick.Groups[1].Value) : "";
                w.Prize = FormatPrize(titles);
                winners.Add(w);
            }
            return winners;
        }

        // The condition of each skin in the page's prize list, by "type\nname". The winners table leaves it out.
        // Empty when the list gives none, or shows the same skin in two conditions: never a guess.
        private static Dictionary<string, string> PrizeConditions(string html)
        {
            Dictionary<string, string> conditions = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (Match card in PrizeCardRegex.Matches(html))
            {
                string skin = CleanText(card.Groups[1].Value) + "\n" + CleanText(card.Groups[2].Value);
                string condition = CleanText(card.Groups[3].Value), known;
                if (conditions.TryGetValue(skin, out known) && !string.Equals(known, condition, StringComparison.OrdinalIgnoreCase)) condition = "";
                conditions[skin] = condition;
            }
            return conditions;
        }

        // A skin you won that was saved without its condition: its page is read again, at most once a day.
        internal static bool ConditionMissing(GiveawayItem item, DateTime now)
        {
            if (string.IsNullOrEmpty(item.WonPrize)) return false;
            DateTime read;
            if (DateTime.TryParse(item.ResultsCheckedAt, CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out read) &&
                now - read.ToUniversalTime() < TimeSpan.FromDays(1)) return false;
            return item.WonPrize.Split(';').Any(delegate(string prize) { return prize.Contains(" | ") && !ConditionRegex.IsMatch(prize); });
        }

        // Where a prize starts: the skin's picture, or the coin icon of a "500 free coins" prize.
        private static int PrizeStart(string html)
        {
            int skin = html.IndexOf("club-skin-in-table", StringComparison.OrdinalIgnoreCase);
            int coin = html.IndexOf("#image-club-coin\"", StringComparison.OrdinalIgnoreCase);
            return skin < 0 ? coin : coin < 0 ? skin : Math.Min(skin, coin);
        }

        // The Steam IDs of everyone on the page, winner or not, whose name is the one you typed.
        internal static List<string> SteamIdsNamed(string html, string key)
        {
            List<string> ids = new List<string>();
            if (string.IsNullOrEmpty(html) || !key.StartsWith("name:", StringComparison.Ordinal)) return ids;
            MatchCollection rows = DivRowRegex.Matches(html);
            for (int n = 0; n < rows.Count; n++)
            {
                int from = rows[n].Index + rows[n].Length;
                string row = html.Substring(from, (n + 1 < rows.Count ? rows[n + 1].Index : html.Length) - from);
                GiveawayWinner w = new GiveawayWinner();
                Match profile = WinnerProfileRegex.Match(row);
                SetProfile(w, profile);
                if (w.SteamId == null || !SteamId64Regex.IsMatch(w.SteamId)) continue;
                Match nick = CellTextRegex.Match(row, profile.Index);
                w.Nickname = nick.Success ? CleanText(nick.Groups[1].Value) : "";
                if (IsWinFor(w, key)) ids.Add(w.SteamId);
            }
            return ids;
        }

        // "★ Talon Knife", "Fade", "Minimal Wear" -> "★ Talon Knife | Fade (Minimal Wear)"; "500", "free coins" -> "500 free coins".
        internal static string FormatPrize(List<string> titles)
        {
            string prize = titles[0];
            if (titles.Count == 2 && Regex.IsMatch(prize, @"^\d[\d.,\s]*$")) return prize + " " + titles[1];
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
            // A failed lookup is not remembered, so the next check tries Steam again.
            if (resolved != key) lock (VanityCache) VanityCache[vanity] = resolved;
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
            if (key.StartsWith("vanity:", StringComparison.Ordinal))
            {
                // Winners lists link to Steam ID numbers, so an unresolved custom link would find nothing and
                // mark every page as checked. Try again on the next check instead.
                ActivityLog.Write("WARN", "Could not look up your Steam profile; winners lists will be checked next time");
                return 0;
            }

            // A Steam name only matches the pages that show the name you had when that giveaway was drawn.
            // Once a name match shows your Steam ID, it is kept with the checked pages ("name:x#id:7656...")
            // and pages that show an older name are matched by that ID.
            string learned = StoredLearnedId(key, data.Items);
            string identity = IdentityWithLearnedId(key, learned);
            DateTime now = DateTime.UtcNow;
            Func<GiveawayItem, bool> isDue = delegate(GiveawayItem i)
            {
                if (i == null || !string.Equals(i.Status, "ended", StringComparison.OrdinalIgnoreCase)) return false;
                if (!string.Equals(i.WinIdentity, identity, StringComparison.Ordinal)) return true;
                return string.IsNullOrEmpty(i.ResultsCheckedAt) && now - GiveawayInfo.Recency(i) < ResultsWaitWindow || ConditionMissing(i, now);
            };
            List<GiveawayItem> due = data.Items.Where(isDue).ToList();
            if (due.Count == 0) return 0;
            // Your own wins, read again only for the skin's condition. Such a check never takes a win away.
            HashSet<GiveawayItem> known = new HashSet<GiveawayItem>(due.Where(delegate(GiveawayItem i)
                { return !string.IsNullOrEmpty(i.WonPrize) && string.Equals(i.WinIdentity, identity, StringComparison.Ordinal); }));

            phase = "Checking winners lists for your prizes";
            ActivityLog.Write("WINS", "Checking " + due.Count + " ended giveaway" + (due.Count == 1 ? "" : "s") + " for your prizes");
            SemaphoreSlim gate = new SemaphoreSlim(AppSettings.Current.ProbeConcurrency, AppSettings.Current.ProbeConcurrency);
            ConcurrentBag<string> named = new ConcurrentBag<string>();
            Func<List<GiveawayItem>, Task<List<GiveawayWinner>[]>> readAll = delegate(List<GiveawayItem> items)
            {
                Interlocked.Add(ref checksTotal, items.Count);
                return Task.WhenAll(items.Select(delegate(GiveawayItem i) { return ReadWinnersAsync(i.Url, gate, key, named); }));
            };
            // A different Steam profile: its own wins are shown from here on, the other profile's are kept aside.
            foreach (GiveawayItem i in due) SwitchProfile(i, identity);
            List<List<GiveawayWinner>> lists = (await readAll(due)).ToList();

            if (learned == null && key.StartsWith("name:", StringComparison.Ordinal))
            {
                learned = LearnSteamId(key, lists);
                // No win under this name: taking part is enough to know the account, but only when every ended
                // giveaway was read and exactly one account has the name.
                if (learned == null && due.Count == data.Items.Count(delegate(GiveawayItem i) { return i != null && string.Equals(i.Status, "ended", StringComparison.OrdinalIgnoreCase); }))
                    learned = OnlyId(named);
                if (learned != null)
                {
                    identity = IdentityWithLearnedId(key, learned);
                    ActivityLog.Write("WINS", "Your Steam name matched one Steam account; pages that show an older name are checked again by it");
                    HashSet<GiveawayItem> read = new HashSet<GiveawayItem>(due);
                    List<GiveawayItem> more = data.Items.Where(delegate(GiveawayItem i) { return !read.Contains(i) && isDue(i); }).ToList();
                    if (more.Count > 0)
                    {
                        lists.AddRange(await readAll(more));
                        due.AddRange(more);
                    }
                }
            }

            int newWins = 0;
            string stamp = now.ToString("o");
            for (int n = 0; n < due.Count; n++)
            {
                GiveawayItem item = due[n];
                List<GiveawayWinner> winners = lists[n];
                SwitchProfile(item, identity);
                if (winners == null) continue;          // page not read: try again next time
                item.WinIdentity = identity;
                if (winners.Count == 0) continue;       // no winners list on the page yet
                string prize = string.Join("; ", winners.Where(delegate(GiveawayWinner w) { return IsMine(w, key, learned); })
                    .Select(delegate(GiveawayWinner w) { return w.Prize; }).ToArray());
                if (prize.Length == 0 && known.Contains(item)) prize = item.WonPrize;
                if (prize.Length > 0 && string.IsNullOrEmpty(item.WonPrize))
                {
                    newWins++;
                    ActivityLog.Write("WON", item.Creator + " " + item.Url + " — " + prize);
                }
                item.WonPrize = KeepPrizeDetail(item.WonPrize, prize);
                item.ResultsCheckedAt = stamp;
            }
            ActivityLog.Write("WINS", "Winners lists checked; " + newWins + " new win" + (newWins == 1 ? "" : "s"));
            return newWins;
        }

        // The redesigned winners lists often leave out the skin's condition ("Minimal Wear"); a re-check
        // must not shorten a prize saved earlier with it.
        internal static string KeepPrizeDetail(string saved, string found)
        {
            if (!string.IsNullOrEmpty(saved) && !string.IsNullOrEmpty(found) && saved.Length > found.Length &&
                saved.StartsWith(found, StringComparison.Ordinal)) return saved;
            return found;
        }

        // Your prize: matched by what you typed, or by the Steam ID learned from a name match.
        internal static bool IsMine(GiveawayWinner w, string key, string learnedId)
        {
            return IsWinFor(w, key) || (learnedId != null && w != null && string.Equals(w.SteamId, learnedId, StringComparison.Ordinal));
        }

        internal static string IdentityWithLearnedId(string key, string learnedId)
        {
            return (learnedId == null ? key : key + "#id:" + learnedId) + WinRules;
        }

        // Added to the identity saved with a checked page. Changing it re-reads every winners list once:
        // "#2" since coin prizes count as wins.
        private const string WinRules = "#2";

        // Whose results a page's WinIdentity stands for: "id:<SteamID64>" when known, otherwise what was typed.
        internal static string ProfileOf(string winIdentity)
        {
            string s = winIdentity ?? "";
            if (s.EndsWith(WinRules, StringComparison.Ordinal)) s = s.Substring(0, s.Length - WinRules.Length);
            Match id = Regex.Match(s, @"(?:^|#)(id:7656\d{13})$");
            return id.Success ? id.Groups[1].Value : s;
        }

        // ProfileWins holds one "<profile>\t<prize>" line per Steam profile, so wins found for one profile are
        // still there after another one was set in Settings.
        internal static string ProfileWin(string profileWins, string profile)
        {
            foreach (string line in (profileWins ?? "").Split('\n'))
                if (line.StartsWith(profile + "\t", StringComparison.Ordinal)) return line.Substring(profile.Length + 1);
            return "";
        }

        internal static string WithProfileWin(string profileWins, string profile, string prize)
        {
            if (string.IsNullOrEmpty(profile) || string.IsNullOrEmpty(prize)) return profileWins;
            string kept = KeepPrizeDetail(ProfileWin(profileWins, profile), prize);
            List<string> lines = (profileWins ?? "").Split('\n').Where(delegate(string l) { return l.Length > 0 && !l.StartsWith(profile + "\t", StringComparison.Ordinal); }).ToList();
            lines.Add(profile + "\t" + kept);
            return string.Join("\n", lines.ToArray());
        }

        internal static string JoinProfileWins(string a, string b)
        {
            foreach (string line in (b ?? "").Split('\n'))
            {
                int tab = line.IndexOf('\t');
                if (tab <= 0) continue;
                string profile = line.Substring(0, tab), mine = ProfileWin(a, profile), theirs = line.Substring(tab + 1);
                if (mine.Length == 0 || KeepPrizeDetail(theirs, mine) == theirs) a = WithProfileWin(a, profile, theirs);
            }
            return a;
        }

        internal static void SwitchProfile(GiveawayItem item, string identity)
        {
            string from = ProfileOf(item.WinIdentity), to = ProfileOf(identity);
            // The same person: nothing saved yet, or a name whose Steam ID is known now.
            if (from.Length == 0 || from == to || identity.StartsWith(from + "#id:", StringComparison.Ordinal)) return;
            item.ProfileWins = WithProfileWin(item.ProfileWins, from, item.WonPrize);
            item.WonPrize = ProfileWin(item.ProfileWins, to);
            item.ResultsCheckedAt = null;
            item.WinIdentity = to; // not the full identity, so the page is still due until it was read
        }

        internal static string OnlyId(IEnumerable<string> ids)
        {
            List<string> all = ids.Distinct(StringComparer.Ordinal).Take(2).ToList();
            return all.Count == 1 ? all[0] : null;
        }

        // The Steam ID learned earlier for this name, kept with the pages checked for it.
        internal static string StoredLearnedId(string key, IEnumerable<GiveawayItem> items)
        {
            if (!key.StartsWith("name:", StringComparison.Ordinal)) return null;
            string prefix = key + "#id:";
            foreach (GiveawayItem i in items)
                if (i != null && i.WinIdentity != null && i.WinIdentity.StartsWith(prefix, StringComparison.Ordinal))
                {
                    string id = i.WinIdentity.Substring(prefix.Length).Split('#')[0];
                    if (SteamId64Regex.IsMatch(id)) return id;
                }
            return null;
        }

        // The Steam ID of the winners whose name is the one you typed, only when exactly one account has it
        // (two people with the same name are never guessed between).
        internal static string LearnSteamId(string key, IEnumerable<List<GiveawayWinner>> lists)
        {
            if (!key.StartsWith("name:", StringComparison.Ordinal)) return null;
            HashSet<string> ids = new HashSet<string>(StringComparer.Ordinal);
            foreach (List<GiveawayWinner> list in lists)
                if (list != null)
                    foreach (GiveawayWinner w in list)
                        if (IsWinFor(w, key) && w.SteamId != null && SteamId64Regex.IsMatch(w.SteamId)) ids.Add(w.SteamId);
            return ids.Count == 1 ? ids.First() : null;
        }

        private static async Task<List<GiveawayWinner>> ReadWinnersAsync(string url, SemaphoreSlim gate, string key, ConcurrentBag<string> named)
        {
            await gate.WaitAsync();
            try
            {
                PageFetch f = await FetchPageAsync(url, MaxPageBytes, true);
                if (f.Status < 200 || f.Status > 299 || f.Body == null) return null;
                // The site's empty template has no winners list yet; it must not count as "checked, not won".
                if (IsEmptyPage(f.Body)) return null;
                foreach (string id in SteamIdsNamed(f.Body, key)) named.Add(id);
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

using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text.RegularExpressions;

namespace SkinClubGiveawayDesktop
{
    // Facts that can be derived from a giveaway's URL and saved fields.
    //
    // Creator pages end with a DDMMYY slug (https://kryoz.club/010926/) and the real entry code
    // always ends with the same slug (LP-KRYOZ-010926). Once a giveaway has ended its page only
    // shows an unrelated code (for example LP-XTVFAGX7QP9W), so a code that does not end with the
    // URL's slug must never replace or masquerade as the entry code.
    public static class GiveawayInfo
    {
        private static readonly Regex UrlSlugRegex = new Regex(@"/(\d{6})(?:/|$|\?)", RegexOptions.Compiled);
        // Some creators drop the date's leading zero: nerdzito.club/021126 uses LP-NERDZITO-21126.
        private static readonly Regex EntryCodeRegex = new Regex(@"^LP-(.+)-(\d{5,6})$", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        public static string UrlSlug(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return null;
            Match m = UrlSlugRegex.Match(url);
            return m.Success ? m.Groups[1].Value : null;
        }

        public static bool HasCode(string code)
        {
            return !string.IsNullOrWhiteSpace(code) && code.Trim() != "-";
        }

        // True when the code can be the entry code of the giveaway at this URL. Entry codes are dated
        // (LP-NAME-DDMMYY). The date usually equals the URL's, but not always: joispoi.club/021126 uses
        // LP-JOISPOI24-011126 and theasylum.club/011126 uses LP-ASYLUM-011226. So any dated code counts;
        // the undated code an ended page shows (LP-XTVFAGX7QP9W) never does.
        public static bool IsEntryCodeFor(string code, string url)
        {
            if (!HasCode(code)) return false;
            string slug = UrlSlug(url);
            return slug == null || EntryCodeRegex.IsMatch(code.Trim());
        }

        public static string EntryCodeOrDash(string code, string url)
        {
            return IsEntryCodeFor(code, url) ? code : "-";
        }

        // DDMMYY slug as a date; DateTime.MinValue when the URL has none.
        public static DateTime GiveawayDate(string url)
        {
            string slug = UrlSlug(url);
            DateTime date;
            if (slug != null && DateTime.TryParseExact(slug, "ddMMyy", CultureInfo.InvariantCulture, DateTimeStyles.None, out date))
                return date;
            return DateTime.MinValue;
        }

        public static string HostKey(string url)
        {
            Uri u;
            if (!Uri.TryCreate(url ?? "", UriKind.Absolute, out u)) return (url ?? "").ToLowerInvariant();
            string host = u.Host.ToLowerInvariant();
            return host.StartsWith("www.") ? host.Substring(4) : host;
        }

        // When a giveaway that was already over the first time it was found ended, for its place in
        // History. Old pages found by the one-time old-giveaway search did not end today: they are
        // placed a month after their dated slug (creator giveaways run about a month), never later
        // than now.
        public static DateTime FirstSeenEnded(string url, DateTime nowUtc)
        {
            DateTime dated = GiveawayDate(url);
            if (dated == DateTime.MinValue) return nowUtc;
            DateTime estimate = DateTime.SpecifyKind(dated.AddMonths(1), DateTimeKind.Utc);
            return estimate < nowUtc ? estimate : nowUtc;
        }

        public static DateTime Recency(GiveawayItem item)
        {
            DateTime timestamp;
            if (DateTime.TryParse(item.HistorySince, CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out timestamp))
                return timestamp.ToUniversalTime();
            if (DateTime.TryParse(item.LastChecked, CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out timestamp))
                return timestamp.ToUniversalTime();
            return DateTime.MinValue;
        }

        // The prize a win notification shows: the latest win's, as on top of the Won tab. Of several prizes won
        // in one giveaway, the first.
        public static string LatestPrize(IEnumerable<GiveawayItem> wins)
        {
            GiveawayItem latest = wins.OrderByDescending(Recency).ThenByDescending(delegate(GiveawayItem i) { return GiveawayDate(i.Url); }).First();
            return latest.WonPrize.Split(';')[0].Trim();
        }

        // The newest giveaway of each creator: highest dated slug, then most recently seen.
        public static List<GiveawayItem> LatestPerCreator(IEnumerable<GiveawayItem> items)
        {
            Dictionary<string, GiveawayItem> best = new Dictionary<string, GiveawayItem>(StringComparer.OrdinalIgnoreCase);
            foreach (GiveawayItem item in items)
            {
                string key = HostKey(item.Url);
                GiveawayItem current;
                if (!best.TryGetValue(key, out current) || IsNewer(item, current)) best[key] = item;
            }
            return best.Values.ToList();
        }

        private static bool IsNewer(GiveawayItem a, GiveawayItem b)
        {
            int byDate = GiveawayDate(a.Url).CompareTo(GiveawayDate(b.Url));
            if (byDate != 0) return byDate > 0;
            return Recency(a) > Recency(b);
        }

        // v2.5.2 and older read the site's empty template (0/0 tickets, 0 people, 0$, no end date) as "sold out"
        // and moved running giveaways to History, which Refresh never reads again. Such an entry goes back to
        // running with its false numbers cleared, so the next Refresh or sync fills in the real ones.
        public static bool IsEmptyRead(string status, string ticket, string deadline)
        {
            return string.Equals(status, "ended", StringComparison.OrdinalIgnoreCase) && (ticket ?? "").Replace(" ", "") == "0/0" &&
                (string.IsNullOrWhiteSpace(deadline) || deadline.Trim() == "-");
        }

        public static bool RepairEmptyReads(AppData data)
        {
            bool changed = false;
            foreach (GiveawayItem item in data.Items)
            {
                if (item == null || !IsEmptyRead(item.Status, item.Ticket, item.Deadline)) continue;
                item.Status = "active";
                item.Ticket = "-";
                item.Participants = null;
                if ((item.MinimumDeposit ?? "").Trim() == "0$") item.MinimumDeposit = "-";
                item.ReadAt = null;
                item.HistorySince = null;
                item.WinIdentity = null;
                changed = true;
            }
            return changed;
        }

        // Fixes saved entries whose promocode was overwritten by an ended page's unrelated code.
        // Where the creator's code pattern is known from another giveaway (LP-<NAME>-<slug>), the
        // missing entry code of an ended giveaway is rebuilt from it. Returns true if anything changed.
        public static bool RepairEntryCodes(AppData data)
        {
            bool changed = false;
            Dictionary<string, string> tokens = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (GiveawayItem item in data.Items)
            {
                if (item == null || !IsEntryCodeFor(item.PromoCode, item.Url) || UrlSlug(item.Url) == null) continue;
                Match m = EntryCodeRegex.Match(item.PromoCode.Trim());
                if (m.Success) tokens[HostKey(item.Url)] = m.Groups[1].Value;
            }

            foreach (GiveawayItem item in data.Items)
            {
                if (item == null) continue;
                string slug = UrlSlug(item.Url);
                if (slug == null) continue;

                if (HasCode(item.PromoCode) && !IsEntryCodeFor(item.PromoCode, item.Url))
                {
                    Match dated = Regex.Match(item.PromoCode.Trim(), @"-(\d{6})$");
                    item.PromoCode = "-";
                    // A code carrying another giveaway's date means the whole record was mixed up.
                    if (dated.Success) item.MinimumDeposit = "-";
                    changed = true;
                }

                string token;
                if (!HasCode(item.PromoCode) && string.Equals(item.Status, "ended", StringComparison.OrdinalIgnoreCase) &&
                    tokens.TryGetValue(HostKey(item.Url), out token))
                {
                    item.PromoCode = "LP-" + token + "-" + slug;
                    changed = true;
                }
            }
            return changed;
        }
    }
}

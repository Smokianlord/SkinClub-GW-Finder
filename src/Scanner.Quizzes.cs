using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Net;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace SkinClubGiveawayDesktop
{
    // SkinClub community quizzes. The list page (and its /page/2, /page/3, ...) is plain HTML: one
    // <article> card per quiz with its link, title, participants, live/closed state and exact end time.
    // A live quiz's own page lists its prizes.
    public static partial class Scanner
    {
        public const string QuizzesUrl = "https://community.skin.club/en/quizzes";
        private const int MaxQuizPages = 6;

        private static readonly Regex QuizCardRegex = new Regex(@"<article\b.*?</article>", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex QuizLinkRegex = new Regex(@"href\s*=\s*[""'](https?://community\.skin\.club/[a-z-]+/quizzes/(?!page/)[^""'/?#]+)/?[""']", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // Every link in a card. The title is the card's last text link to the quiz that is not a tag
        // ("live", "Quizzes"); the site wraps it in <h2> on some cards and in a <div> on others.
        private static readonly Regex QuizAnchorRegex = new Regex(@"<a\b([^>]*)>(.*?)</a>", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static string QuizTitle(string card, string url)
        {
            string title = "";
            foreach (Match a in QuizAnchorRegex.Matches(card))
            {
                string attributes = a.Groups[1].Value;
                if (attributes.IndexOf(url, StringComparison.OrdinalIgnoreCase) < 0) continue;
                if (attributes.IndexOf("club-tag", StringComparison.OrdinalIgnoreCase) >= 0) continue;
                string text = WebUtility.HtmlDecode(Regex.Replace(a.Groups[2].Value, @"<[^>]+>", " "));
                text = Regex.Replace(text, @"\s+", " ").Trim();
                if (text.Length > 0) title = text;
            }
            return title;
        }
        private static readonly Regex QuizPeopleRegex = new Regex(@"club-giveaway-ticket-info__col[^>]*>\s*<div[^>]*>[^<]*</div>\s*<div[^>]*>\s*([0-9][0-9.,\s]*)<", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex QuizEndRegex = new Regex(@"data-countdown-ticket\s*=\s*[""']([^""']+)[""']", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex QuizClosedRegex = new Regex(@"club-giveaway-ticket-info--closed", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex QuizFirstPrizeRegex = new Regex(@"1st(?:\s*[-–]\s*\d+(?:st|nd|rd|th))?\s+places?\s+(.{3,90}?)\s+(?:\d+(?:st|nd|rd|th)\b|for\s+everyone|take\s+a?\s*part|step\s+1)", RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);

        // The layout used since December 2026: "place 1 prize 1 $359 Nomad Knife Doppler Phase 1 place 1 prize 2 ...".
        private static readonly Regex QuizPlaceOnePrizeRegex = new Regex(@"\bplace\s+1(?:\s*[-–]\s*\d+)?\s+prize\s+\d+\s+(.{3,120}?)\s+(?=place\s+\d+(?:\s*[-–]\s*\d+)?\s+prize\s+\d|for\s+everyone|take\s+a?\s*part|step\s+1)", RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);

        // Quiz cards on one list page, in page order.
        internal static List<GiveawayItem> ParseQuizList(string html, DateTime nowUtc)
        {
            List<GiveawayItem> quizzes = new List<GiveawayItem>();
            if (string.IsNullOrEmpty(html)) return quizzes;
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Match card in QuizCardRegex.Matches(html))
            {
                string block = card.Value;
                if (block.IndexOf("club-giveaway-ticket-info", StringComparison.OrdinalIgnoreCase) < 0) continue;
                Match link = QuizLinkRegex.Match(block);
                if (!link.Success) continue;
                string url = link.Groups[1].Value;
                if (!seen.Add(url)) continue;

                string name = QuizTitle(block, url);
                if (name.Length == 0)
                {
                    // No readable title: fall back to the link's last part ("road-to-singapore-major").
                    string slug = url.Substring(url.LastIndexOf('/') + 1).Replace('-', ' ');
                    name = CultureInfo.InvariantCulture.TextInfo.ToTitleCase(slug);
                }
                Match people = QuizPeopleRegex.Match(block);
                string count = people.Success ? Regex.Replace(people.Groups[1].Value, @"[^0-9]", "") : "";

                bool live = !QuizClosedRegex.IsMatch(block);
                string deadline = "Ended";
                string endsAt = null;
                Match end = QuizEndRegex.Match(block);
                DateTime ends;
                if (end.Success && DateTime.TryParse(end.Groups[1].Value, CultureInfo.InvariantCulture,
                        DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out ends))
                {
                    endsAt = ends.ToString("o");
                    if (ends <= nowUtc) live = false;
                    else if (live) deadline = ends.ToLocalTime().ToString("MMM d, yyyy", CultureInfo.InvariantCulture).ToUpperInvariant();
                }
                else if (live) deadline = "-"; // live, but the page gives no end time

                quizzes.Add(new GiveawayItem
                {
                    Creator = name.Length == 0 ? "Quiz" : name, Url = url, Status = live ? "active" : "ended",
                    Ticket = count.Length == 0 ? "-" : count, PromoCode = "-", MinimumDeposit = "-", PrizePool = "-",
                    Deadline = deadline, EndsAt = endsAt, Source = "quiz", LastChecked = nowUtc.ToString("o")
                });
            }
            return quizzes;
        }

        private static readonly Regex QuizEndsDateRegex = new Regex(@"\bends\s+(\d{4}-\d{2}-\d{2})\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // When a quiz ends, from its own page: the exact countdown time while it is live, otherwise the
        // "ends 2026-11-12" date, at 23:59 UTC like every quiz the site shows with a time.
        internal static string QuizEndFromPage(string html)
        {
            if (string.IsNullOrEmpty(html)) return null;
            DateTime when;
            Match exact = QuizEndRegex.Match(html);
            if (exact.Success && DateTime.TryParse(exact.Groups[1].Value, CultureInfo.InvariantCulture,
                    DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out when))
                return when.ToString("o");
            Match day = QuizEndsDateRegex.Match(HtmlToText(html).Replace('\n', ' '));
            if (day.Success && DateTime.TryParseExact(day.Groups[1].Value + " 23:59", "yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture,
                    DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out when))
                return when.ToString("o");
            return null;
        }

        // "1st place Huntsman Knife Tiger Tooth Factory New 2nd place ..." on a quiz's own page. A place can
        // be shared ("1st - 2nd places ...") and, in the newer layout, have several prizes: all are joined.
        internal static string QuizFirstPrize(string html)
        {
            if (string.IsNullOrEmpty(html)) return "-";
            string text = HtmlToText(html).Replace('\n', ' ');
            List<string> prizes = new List<string>();
            foreach (Match p in QuizPlaceOnePrizeRegex.Matches(text)) prizes.Add(CleanQuizPrize(p.Groups[1].Value));
            if (prizes.Count == 0)
            {
                Match m = QuizFirstPrizeRegex.Match(text);
                if (m.Success) prizes.Add(CleanQuizPrize(m.Groups[1].Value));
            }
            prizes.RemoveAll(string.IsNullOrEmpty);
            return prizes.Count == 0 ? "-" : string.Join(" + ", prizes.ToArray());
        }

        // Merchandise is given as "100% promocode <item>": only the item is of interest.
        private static string CleanQuizPrize(string raw)
        {
            string prize = Regex.Replace(raw, @"\s+", " ").Trim().TrimStart('★', ' ');
            return Regex.Replace(prize, @"^100\s*%\s*promo\s?code\s+", "", RegexOptions.IgnoreCase);
        }

        // Reads every list page and the 1st-place prizes. On any failure the saved
        // list is kept as it is, so a network hiccup never empties the Quizzes tab.
        internal static async Task RefreshQuizzesAsync(AppData data)
        {
            try
            {
                List<GiveawayItem> found = new List<GiveawayItem>();
                HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                for (int page = 1; page <= MaxQuizPages; page++)
                {
                    string url = page == 1 ? QuizzesUrl : QuizzesUrl + "/page/" + page;
                    PageFetch fetched = await FetchPageAsync(url, MaxDiscoveryBytes, false);
                    if (fetched.Status < 200 || fetched.Status > 299 || fetched.Body == null)
                    {
                        if (page == 1) { ActivityLog.Write("ERROR", "Quizzes page answered HTTP " + fetched.Status + "; keeping the saved quizzes"); return; }
                        break;
                    }
                    foreach (GiveawayItem quiz in ParseQuizList(fetched.Body, DateTime.UtcNow))
                        if (seen.Add(quiz.Url)) found.Add(quiz);
                    if (fetched.Body.IndexOf("/quizzes/page/" + (page + 1), StringComparison.OrdinalIgnoreCase) < 0) break;
                }
                if (found.Count == 0) { ActivityLog.Write("WARN", "No quizzes found on the quizzes page; keeping the saved quizzes"); return; }

                // Keep prizes and end times already known. A quiz's own page is read while it is live
                // (its prize can still change) and, once closed, only while its prize or end time is missing.
                Dictionary<string, GiveawayItem> old = new Dictionary<string, GiveawayItem>(StringComparer.OrdinalIgnoreCase);
                if (data.Quizzes != null) foreach (GiveawayItem q in data.Quizzes) if (q != null && q.Url != null) old[q.Url] = q;
                List<Task> prizeReads = new List<Task>();
                SemaphoreSlim gate = new SemaphoreSlim(3, 3);
                foreach (GiveawayItem quiz in found)
                {
                    GiveawayItem known;
                    if (old.TryGetValue(quiz.Url, out known))
                    {
                        if (HasValue(known.PrizePool)) quiz.PrizePool = known.PrizePool;
                        if (string.IsNullOrWhiteSpace(quiz.EndsAt)) quiz.EndsAt = known.EndsAt;
                    }
                    bool needPrize = quiz.Status == "active" || !HasValue(quiz.PrizePool);
                    bool needEnd = string.IsNullOrWhiteSpace(quiz.EndsAt);
                    if (!needPrize && !needEnd) continue;
                    GiveawayItem target = quiz;
                    prizeReads.Add(Task.Run(async delegate
                    {
                        await gate.WaitAsync();
                        try
                        {
                            PageFetch detail = await FetchPageAsync(target.Url, MaxDiscoveryBytes, false);
                            if (detail.Body != null)
                            {
                                if (needPrize)
                                {
                                    string prize = QuizFirstPrize(detail.Body);
                                    if (HasValue(prize)) target.PrizePool = prize; // unreadable: the saved one stays
                                }
                                if (needEnd) target.EndsAt = QuizEndFromPage(detail.Body);
                            }
                        }
                        catch (Exception ex) { Diag.Swallow("Reading the prizes of " + target.Url, ex); }
                        finally { gate.Release(); }
                    }));
                }
                await Task.WhenAll(prizeReads);
                data.Quizzes = found;
                ActivityLog.Write("SCAN", "Quizzes: " + found.Count + " listed, " + found.Count(delegate(GiveawayItem q) { return q.Status == "active"; }) + " live");
            }
            catch (Exception ex)
            {
                ActivityLog.Write("ERROR", "Quizzes could not be read (saved list kept): " + ex.Message);
            }
        }
    }
}

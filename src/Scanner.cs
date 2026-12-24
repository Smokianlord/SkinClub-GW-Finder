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
        public static readonly SemaphoreSlim ScanLock = new SemaphoreSlim(1, 1);

        // Built-in creators. Every creator site runs on the same SkinClub server, so a guessed domain can
        // be confirmed by where it points. Any other creator domain that is saved (a link added by hand or
        // found by Deep Search) is probed automatically as well, so this list does not have to be complete.
        private static readonly Dictionary<string, string> BuiltInCreators = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            // Pages in Spanish, Portuguese, Turkish and Arabic (added November 2026).
            {"Peereira", "peereira.club"}, {"Neok", "neok.club"}, {"Lekoen", "lekoen.club"},
            {"Lukinhas", "lukinhas.club"}, {"Garmour", "garmour.club"}, {"Pinkdrive", "pinkdrive.club"},
            {"BrunoCS2", "brunocs2.club"}, {"TACO", "thetaco.club"}, {"Paulinhoeletric", "paulinho.club"},
            {"Vitokng", "vitokng.club"}, {"Wtcn", "wtcn.club"}, {"Imorr", "imorr.club"},
            {"Skinwin", "skinwin.club"}, {"Maherco", "maherco.club"}, {"Elfanta", "elfanta.club"},
            {"Anomaly", "anomaly.club"}, {"Blarg", "blarg.club"}, {"Bomman", "bomman.club"},
            {"bysTaXx", "bystaxx.club"}, {"DEVNGUYEN", "devnguyen.club"}, {"DrewCS2", "drewcs2.club"}, {"DrewUnboxing", "drewunboxing.club"},
            {"ErycTriceps", "eryctriceps.club"}, {"HaiX", "haix.club"}, {"Jon Sandman", "jonsandman.club"},
            {"McNasty", "mcnasty.club"}, {"MrTweeday", "mrtweeday.club"}, {"NadeKing", "nadeking.club"},
            {"RickyWorld", "rickyworld.club"}, {"SAMZ", "samz.club"}, {"shynW", "shynw.club"},
            {"SwaggerSouls", "swagger.club"}, {"Tarifa", "tarifa.club"}, {"TheSparkles", "thesparkles.club"},
            {"Tuitenbo", "tuitenbo.club"}, {"Viruzz", "viruzz.club"}, {"Znorux", "znorux.club"},
            {"THE ASH", "theash.club"}, {"TheDooo", "thedooo.club"}, {"Yumi", "tooyumi.club"},
            {"Yinger", "yinger.club"}, {"Dona", "thedona.club"}, {"WaffleXD", "wafflecs.club"},
            {"Kryoz", "kryoz.club"}, {"Python", "thepython.club"}, {"JOISPOI24", "joispoi.club"},
            {"Joaco", "joaco.club"}, {"iNoToRiOuS", "inotorious.club"}, {"TCK10", "tck10.club"},
            {"Karrigan", "karrigan.club"}, {"Theasylum", "theasylum.club"},
            {"Thewindoh", "thewindoh.club"},
            // Found December 2026 by looking up creator names on the shared giveaway server.
            {"BLACK", "blackcs.club"}, {"Deni", "deni.club"}, {"Guizzi", "guizzi.club"},
            {"Hexawi", "hexawi.club"}, {"HOLMESO", "holmeso.club"}, {"KASSAD", "kassadcs2.club"},
            {"LIONHEARTZ CS", "lionheartzcs.club"}, {"LousyBucket", "lousybucket.club"}, {"LoveBup", "lovebup.club"},
            {"Nerdzito", "nerdzito.club"}, {"peacemaker", "thepeacemaker.club"}, {"SAVAGECS", "savagecs.club"},
            {"SrzRox", "srzrox.club"}, {"TodoCS2", "todocs2.club"}, {"togsfps", "togsfps.club"},
            {"AustinCS", "austincs.club"}, {"Freakazoid", "thefreakazoid.club"}, {"oAlexCS", "oalexcs.club"}, {"ValGang", "valgang.club"},
            {"AdilsWrld", "adilswrld.club"}, {"MattCS", "mattcs.club"}, {"LUCAS1", "thelucas.club"}, {"michel", "themichel.club"},
            {"NANO", "thenano.club"}, {"roman", "theromans.club"}, {"Trippy", "thetrippy.club"}, {"Zelicon", "zelicon.club"},
            {"DAVOS", "thedavos.club"}, {"ESA", "theesa.club"}, {"Snake", "thesnake.club"}, {"vini", "thevini.club"},
            {"Barisg", "barisg.club"}, {"BigPuffer", "bigpuffer.club"}, {"c0ker", "c0ker.club"}, {"CoconutB", "coconutb.club"},
            {"FranzJ", "franzj.club"}, {"Gattouze", "gattouze.club"}, {"h0nda", "h0nda.club"}, {"Horcus", "horcus.club"},
            {"Chedid", "iamchedid.club"}, {"Imantado", "imantado.club"}, {"Its voo", "itsvoo.club"}, {"Jcorko", "jcorko.club"},
            {"JonVlogs", "jonvlogs.club"}, {"Monkdl", "monkdl.club"}, {"naoww", "naoww.club"}, {"NESTAZZZ", "nestazzz.club"},
            {"pigzadaxd", "pigzadaxd.club"}, {"POKER", "pokersc.club"}, {"RemValorant", "remvalorant.club"}, {"saragalovic", "saragalovic.club"},
            {"Softwilly", "softwilly.club"}, {"SoloBean", "solobean.club"}, {"Unspeakable", "theunspeakable.club"}, {"Zerrgy", "zerrgy.club"},
            {"MojoOnPc", "mojoonpc.club"}
        };

        private static readonly Dictionary<string, string> CreatorDomains = BuiltInCreators;

        private static readonly Dictionary<string, string> DomainCreators = BuildDomainCreators();

        // Skin.Club's public partner page shows a featured subset rather than a
        // complete directory. These names are combined with the creator-domain
        // list below when Deep Search looks through partner social activity.
        private static readonly string[] FeaturedPartnerNames = new string[]
        {
            "ENCE", "G2 Esports", "HLTV", "GamerLegion", "Team Vitality",
            "James BanKs", "apEX", "karrigan", "Mauisnake", "Anders Blume",
            "Astralis", "9INE", "Virre CS2"
        };

        private static readonly Regex SocialUrlRegex = new Regex(
            @"https?://(?:www\.)?(?:(?:youtube\.com|youtu\.be)/[^\s""'<>\\]+|(?:x\.com|twitter\.com)/[^\s""'<>\\]+|t\.me/[^\s""'<>\\]+|(?:discord\.gg|discord\.com)/[^\s""'<>\\]+|instagram\.com/[^\s""'<>\\]+|tiktok\.com/[^\s""'<>\\]+|twitch\.tv/[^\s""'<>\\]+|kick\.com/[^\s""'<>\\]+|facebook\.com/[^\s""'<>\\]+|threads\.net/[^\s""'<>\\]+)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex DirectUrlRegex = new Regex(@"https?://(?:www\.)?([a-z0-9-]+\.club)/(\d{6})/?(?:\?[^\s""'<>\\]*)?", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex VideoIdRegex = new Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"", RegexOptions.Compiled);
        // Status parsing is anchored to the giveaway's own ticket/deadline fields.
        // Generic END/FIN words elsewhere on the page (FAQ, footer, old results,
        // scripts, etc.) must never move a live giveaway into History.
        // Ticket labels seen on creator pages (English, Spanish, Portuguese, Vietnamese, Arabic, Turkish)
        // plus a few likely translations. Pages in any other language fall back to TicketGenericRegex.
        private const string TicketLabels =
            @"tickets?\s*(?:left|remaining|restantes)?|(?:boletos|entradas|ingressos|participaciones)\s+(?:restantes|disponibles)|tickets?\s+disponibles|bilhetes?\s+(?:restantes|dispon[ií]veis)|" +
            @"v[eé]\s*(?:c[oò]n\s+l[aạ]i|con\s+lai)|التذاكر\s+المتبقية|kalan\s+bilet(?:ler)?|bilet(?:ler)?\s+kalan|" +
            @"billets?\s+restants|verbleibende\s+tickets|biglietti\s+rimanenti|pozosta[łl]e\s+bilety|осталось\s+билетов|билет(?:ов|ы)?\s+осталось";
        private static readonly Regex TicketLineRegex = new Regex(
            @"^[ \t]*(?:" + TicketLabels.Replace(@"\s", @"[ \t]") + @")[ \t]*[:\-]?[ \t]*([\d.,]+)[ \t]*/[ \t]*([\d.,]+)[ \t]*$",
            RegexOptions.IgnoreCase | RegexOptions.Multiline | RegexOptions.Compiled);
        private static readonly Regex TicketFallbackRegex = new Regex(
            @"(?:" + TicketLabels + @")\s*[:\-]?\s*([\d.,]+)\s*/\s*([\d.,]+)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // Any language: a line that is just "<label>: 974 / 1000". Prize lines never have this shape.
        private static readonly Regex TicketGenericRegex = new Regex(
            @"^[ \t]*[^\d\r\n:/$€£]{3,40}:[ \t]*([\d.,]+)[ \t]*/[ \t]*([\d.,]+)[ \t]*$",
            RegexOptions.Multiline | RegexOptions.Compiled);
        // The page design used since December 2026. Its values sit in labelled boxes, so they are read by
        // their place in the page and not by the label's wording, which differs per language:
        // <span class="club-metadata__label">boletos restantes</span> <strong class="club-metadata__value">792/1000</strong>
        private static readonly Regex MetadataRegex = new Regex(
            @"club-metadata__label[""'][^>]*>([^<]*)</span>\s*<\w+\b([^>]*\bclub-metadata__value\b[^>]*)>([^<]*)<",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex MetadataTicketRegex = new Regex(@"^([\d.,]+)\s*/\s*([\d.,]+)$", RegexOptions.Compiled);
        private static readonly Regex MetadataCountRegex = new Regex(@"^\d{1,3}(?:[.,\s]?\d{3})*$", RegexOptions.Compiled);
        // data-countdown-short="2027-01-07T23:58:00+00:00": the exact end.
        private static readonly Regex MetadataCountdownRegex = new Regex(@"data-countdown-short\s*=\s*[""']([^""']+)[""']", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // The status tag: "live", "red" (closed) or "comming" (the site's spelling: not started yet).
        private static readonly Regex StatusTagRegex = new Regex(@"club-tag--status-([a-z]+)", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex PrizeLabelRegex = new Regex(
            @"club-label__text[""'][^>]*>[^<]*?((?:US)?\$\s*[0-9][0-9,.]*|[0-9][0-9,.]*\s*(?:\$|USD))[^<]*<", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // The earlier design carried its exact end in the HTML, whatever its language:
        // <b class="giveaway-timecomplete" data-giveaway-complete-date="13.11.2026" data-giveaway-complete-time="23:59">
        // The visible countdown is filled from this by JavaScript, so no browser is needed to read it.
        private static readonly Regex CompleteDateRegex = new Regex(
            @"data-giveaway-complete-date\s*=\s*[""']\s*(\d{1,2})[./-](\d{1,2})[./-](\d{4})\s*[""']",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // Labels of a giveaway's countdown in the languages creator pages use: English, Spanish,
        // Portuguese, Vietnamese, Arabic (seen on maherco.club), Turkish, French, German, Italian,
        // Polish, Russian. A page whose label was missing here could never be read as ended.
        private const string DeadlineLabels =
            @"time\s+to\s+completion|time\s+remaining|remaining\s+time|tiempo\s+restante|tempo\s+restante|" +
            @"th(?:ờ|o)i\s+gian\s+c(?:ò|o)n\s+l(?:ạ|a)i|deadline|ends?\s+in|ending\s+in|" +
            @"الوقت\s+المتبقي(?:\s+حتى\s+النهاية)?|(?:bitişe\s+|bitime\s+)?kalan\s+s[üu]re|temps\s+restant|" +
            @"verbleibende\s+zeit|restzeit|tempo\s+rimanente|pozosta[łl]y\s+czas|осталось\s+времени|оставшееся\s+время";
        private static readonly Regex DeadlineLineRegex = new Regex(
            @"^[ \t]*(?:" + DeadlineLabels.Replace(@"\s", @"[ \t]") + @")[ \t]*[:\-]?[ \t]*([^\r\n|]{0,80})[ \t]*$",
            RegexOptions.IgnoreCase | RegexOptions.Multiline | RegexOptions.Compiled);
        // The label on its own line and the value ("46", "END", "النهاية", ...) on the next one.
        private static readonly Regex DeadlineNextLineRegex = new Regex(
            @"^[ \t]*(?:" + DeadlineLabels.Replace(@"\s", @"[ \t]") + @")[ \t]*[:\-]?[ \t]*\r?\n(?:[ \t]*\r?\n)?[ \t]*([^\r\n|]{1,80})",
            RegexOptions.IgnoreCase | RegexOptions.Multiline | RegexOptions.Compiled);
        private static readonly Regex ExactEndedValueRegex = new Regex(
            @"^\s*(?:end|ended|fin|fim|finished|k[eế]t\s*th[uú]c|ket\s*thuc|cerrado|cerrada|terminado|terminada|finalizado|finalizada|encerrado|encerrada|acabou|conclu[ií]do|conclu[ií]da|termin[eé]e?|beendet|ende|bitti|[bB][iİıI][tT][iİıI][sşSŞ]|sona\s+erdi|zako[nń]czon[ey]|завершен[оа]?|завершён|окончен[оа]?|конец|النهاية|انتهى|انتهت|منتهي)\s*[.!]*\s*$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex CountdownUnitRegex = new Regex(
            @"(\d+(?:[.,]\d+)?)\s*(days?|d[ií]as?|dias?|d|hours?|hrs?|horas?|h|minutes?|mins?|minutos?|m|seconds?|secs?|segundos?|s)\b",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex CountdownClockRegex = new Regex(
            @"^\s*(?:(\d+)\s*[: ]\s*)?(\d{1,2}):(\d{2}):(\d{2})\s*$",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex HiddenAbsoluteDeadlineRegex = new Regex(
            @"(?:end(?:[-_ ]?(?:date|time|at))?|endsAt|endDate|deadline|expires?(?:[-_ ]?(?:date|time|at))?|finish(?:[-_ ]?(?:date|time|at))?|data-end(?:[-_](?:date|time|at))?)\s*[^0-9]{0,18}([0-9]{4}-[0-9]{2}-[0-9]{2}(?:[T ][0-9]{2}:[0-9]{2}(?::[0-9]{2})?(?:\.[0-9]+)?(?:Z|[+\-][0-9]{2}:?[0-9]{2})?)?)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex HiddenUnixDeadlineRegex = new Regex(
            @"(?:end(?:[-_ ]?(?:time|at))?|deadline|expires?(?:[-_ ]?(?:time|at))?|finish(?:[-_ ]?(?:time|at))?|data-end(?:[-_](?:time|at))?)\s*[^0-9]{0,18}([0-9]{10,13})",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex RemainingSecondsRegex = new Regex(
            @"(?:timeRemaining|remainingTime|secondsLeft|seconds_left|time_left|timeLeft)\s*[^0-9]{0,18}([0-9]{1,8})",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex RemainingHoursRegex = new Regex(
            @"(?:hoursRemaining|remainingHours|hoursLeft|hours_left|remaining_hours|timeToCompletionHours|time_to_completion_hours|hoursToCompletion|completionHours|completion_hours|timeToCompletion|time_to_completion|remainingTimeHours|timeRemainingHours|hoursUntilEnd|hours_until_end|hoursToEnd|hours_to_end|endInHours|end_in_hours)\s*[""']?\s*[:=]\s*[""']?\s*([0-9]+(?:[.,][0-9]+)?)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex RemainingHoursNearLabelRegex = new Regex(
            @"(?:time\s*to\s*completion|time\s*remaining|remaining\s*time|ends?\s*in|deadline|completion)[^0-9]{0,120}([0-9]+(?:[.,][0-9]+)?)\s*(?:hours?|hrs?|hr|h)\b",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex RemainingBareHoursNearLabelRegex = new Regex(
            @"(?:time\s*to\s*completion|timeToCompletion|time_to_completion|remainingHours|hoursRemaining|hoursLeft|hours_left|hoursToCompletion|completionHours|hoursUntilEnd|hoursToEnd|endInHours)[^0-9]{0,80}([0-9]+(?:[.,][0-9]+)?)",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
        private static readonly Regex DeadlineNextValueRegex = new Regex(
            @"(?:time[ \t]+to[ \t]+completion|time[ \t]+remaining|deadline|ends?[ \t]+in|ending[ \t]+in)[ \t]*[:\-]?[ \t]*(?:\r?\n[ \t]*){0,2}(END|ENDED|[0-9]+(?:[.,][0-9]+)?(?:[ \t]*(?:days?|d|hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s))?(?:[ \t]+[0-9]+(?:[.,][0-9]+)?[ \t]*(?:days?|d|hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s))*|[0-9]{1,3}:[0-9]{2}(?::[0-9]{2})?)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        // Current SkinClub pages render the countdown as, for example:
        // "TIME TO COMPLETION: 161H 59M 2S". Keep this parser deliberately
        // anchored to that visible label so unrelated hidden timestamps cannot
        // be mistaken for the giveaway deadline.
        private static readonly Regex VisibleCompletionTimerRegex = new Regex(
            @"time\s*to\s*completion\s*:?\s*([0-9]+(?:[.,][0-9]+)?)\s*(?:hours?|hrs?|hr|h)\s*(?:([0-9]+(?:[.,][0-9]+)?)\s*(?:minutes?|mins?|min|m)\s*)?(?:([0-9]+(?:[.,][0-9]+)?)\s*(?:seconds?|secs?|sec|s))?",
            RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);

        private static readonly HttpClient Client = MakeClient();
        // HTTP discovery stays concurrent. Rendered pages run in parallel up to BrowserConcurrency,
        // each in its own Windows job that caps that browser's processes and memory.
        private static readonly SemaphoreSlim RenderFallbackThrottle =
            new SemaphoreSlim(AppSettings.Current.BrowserConcurrency, AppSettings.Current.BrowserConcurrency);
        // Live progress for the Logs tab: page checks in flight, finished, and expected this scan.
        private static int activeChecks, checksDone, checksTotal;
        public static int ActiveChecks { get { return Volatile.Read(ref activeChecks); } }
        public static int ChecksDone { get { return Volatile.Read(ref checksDone); } }
        public static int ChecksTotal { get { return Volatile.Read(ref checksTotal); } }
        private static void ResetChecks(int total)
        {
            Volatile.Write(ref checksDone, 0);
            Volatile.Write(ref checksTotal, total);
        }

        // Set while the user's own Refresh / Deep Search runs: every active page's timer is read again
        // and the render cache is bypassed. Automatic refreshes leave it off and re-read on a schedule.
        public static volatile bool RecheckDeadlines;

        // Set while the Refresh button runs: a quick look at the saved pages only (tickets left, deadline,
        // ended or not), read from the page itself. No browser is opened, so it takes seconds; a missing
        // promocode or deposit is left for Deep Search and the automatic checks to fill in.
        public static volatile bool QuickRefresh;

        // Background (automatic) renders use at most two browsers so a periodic re-check never spikes
        // memory; a user-started scan may use all of them.
        private static readonly SemaphoreSlim BackgroundRenderGate = new SemaphoreSlim(2, 2);

        // Whether to open the page in a browser to read its countdown. Page text that already contains a
        // deadline is authoritative; a countdown that only appears after JavaScript runs can change (a
        // giveaway can be extended), so a saved deadline is re-read when it is old or when forced.
        internal static bool NeedsDeadlineRender(bool activePage, bool deadlineFromPage, bool haveCarriedDeadline,
            DateTime? lastRenderedAtUtc, bool recentlyRendered, bool forceRecheck, TimeSpan recheckAfter, DateTime nowUtc)
        {
            if (!activePage || deadlineFromPage) return false;
            if (!haveCarriedDeadline) return !recentlyRendered || forceRecheck;
            return forceRecheck || !lastRenderedAtUtc.HasValue || nowUtc - lastRenderedAtUtc.Value > recheckAfter;
        }

        // Whether the automatic timer should run a Deep Search (which finds new giveaways) instead of
        // a Refresh (which only re-checks saved ones). Due when the last completed Deep Search is older
        // than the interval or never happened. A failed attempt also waits a full interval, so an
        // offline PC or a rate-limited search site is not hit again on every timer tick.
        internal static bool AutoDeepSearchDue(string lastDeepScanIso, DateTime? lastAttemptUtc, int intervalMinutes, DateTime nowUtc)
        {
            if (intervalMinutes <= 0) return false;
            TimeSpan interval = TimeSpan.FromMinutes(intervalMinutes);
            if (lastAttemptUtc.HasValue && nowUtc - lastAttemptUtc.Value < interval) return false;
            DateTime last;
            if (string.IsNullOrWhiteSpace(lastDeepScanIso) ||
                !DateTime.TryParse(lastDeepScanIso, System.Globalization.CultureInfo.InvariantCulture,
                    System.Globalization.DateTimeStyles.RoundtripKind, out last))
                return true;
            return nowUtc - last.ToUniversalTime() >= interval;
        }

        // What the scanner is doing right now, for the Logs tab ("Idle" when nothing runs).
        private static volatile string phase = "Idle";
        public static string Phase { get { return phase; } }
        private static int sourcesRead;
        public static int SourcesRead { get { return Volatile.Read(ref sourcesRead); } }

        private static int queuedRenders;
        public static int QueuedRenders { get { return Volatile.Read(ref queuedRenders); } }
        private static readonly object RenderCacheGate = new object();
        private static readonly Dictionary<string, Tuple<DateTime, RenderedFields>> RenderCache =
            new Dictionary<string, Tuple<DateTime, RenderedFields>>(StringComparer.OrdinalIgnoreCase);
        private static readonly TimeSpan RenderCacheLifetime = TimeSpan.FromMinutes(10);
        // How long to wait before launching the browser again for a page whose
        // promocode / deposit / deadline could not be found on the last attempt.
        private static readonly TimeSpan MetadataRetryInterval = TimeSpan.FromHours(AppSettings.Current.MetadataRetryHours);
        // Snapshot of already-saved items, keyed by GiveawayKey, for the scan in progress.
        private static volatile Dictionary<string, GiveawayItem> KnownItems;

        // Upper bounds on how much of a response is ever held in memory. Giveaway pages are small;
        // YouTube watch pages are large, but the description sits near the top of the document.
        private const int MaxPageBytes = 1024 * 1024;
        private const int MaxDiscoveryBytes = 2 * 1024 * 1024;

        private static async Task<string> ReadBodyCappedAsync(HttpResponseMessage response, int maxBytes)
        {
            using (Stream stream = await response.Content.ReadAsStreamAsync())
            using (MemoryStream buffer = new MemoryStream())
            {
                byte[] chunk = new byte[16 * 1024];
                int total = 0, read;
                while (total < maxBytes && (read = await stream.ReadAsync(chunk, 0, Math.Min(chunk.Length, maxBytes - total))) > 0)
                {
                    buffer.Write(chunk, 0, read);
                    total += read;
                }
                Encoding encoding = Encoding.UTF8;
                string charset = response.Content.Headers.ContentType == null ? null : response.Content.Headers.ContentType.CharSet;
                if (!string.IsNullOrWhiteSpace(charset))
                {
                    try { encoding = Encoding.GetEncoding(charset.Trim('"', '\'')); }
                    catch (ArgumentException) { }
                }
                return encoding.GetString(buffer.GetBuffer(), 0, (int)buffer.Length);
            }
        }

        private sealed class PageFetch
        {
            public int Status;
            public string FinalUrl;
            public string Body;
        }

        private const int FetchAttempts = 3;
        internal const string SlowSiteMessage = "Site took too long to answer";
        private static readonly Dictionary<string, SemaphoreSlim> HostGates = new Dictionary<string, SemaphoreSlim>(StringComparer.OrdinalIgnoreCase);

        // Many checks against one site at once make it slow or drop connections, and a dropped
        // check looks the same as "no giveaway here". Cap simultaneous requests per site.
        private static SemaphoreSlim HostGate(string url)
        {
            string host = GiveawayInfo.HostKey(url);
            lock (HostGates)
            {
                SemaphoreSlim gate;
                if (!HostGates.TryGetValue(host, out gate))
                {
                    int limit = AppSettings.Current.PerHostConcurrency;
                    gate = new SemaphoreSlim(limit, limit);
                    HostGates[host] = gate;
                }
                return gate;
            }
        }

        // Headers first (a 404 is rejected without downloading a body), body capped, at most a few
        // requests per site, and failures that are not the site answering "no" (timeouts, resets,
        // 429, 5xx) are retried with a growing pause before giving up.
        private static async Task<PageFetch> FetchPageAsync(string url, int maxBytes, bool requireSameUrl)
        {
            SemaphoreSlim gate = HostGate(url);
            await gate.WaitAsync();
            try
            {
                ServerLimiter server = await ServerLimiter.ForUrlAsync(url);
                Exception last = null;
                for (int attempt = 1; attempt <= FetchAttempts; attempt++)
                {
                    bool retry = false;
                    // The place at the server is held only while a request runs, not during the pause before a retry.
                    bool struggled = false;
                    if (server != null) await server.EnterAsync();
                    try
                    {
                        using (HttpResponseMessage r = await Client.GetAsync(url, HttpCompletionOption.ResponseHeadersRead))
                        {
                            int code = (int)r.StatusCode;
                            struggled = code == 429 || code >= 500;
                            if ((code == 429 || code >= 500) && attempt < FetchAttempts) retry = true;
                            else
                            {
                                PageFetch fetched = new PageFetch { Status = code, FinalUrl = r.RequestMessage.RequestUri.ToString() };
                                // A giveaway page that redirects elsewhere is not that giveaway: skip its body.
                                if (r.IsSuccessStatusCode && (!requireSameUrl || string.Equals(GiveawayKey(url), GiveawayKey(fetched.FinalUrl), StringComparison.OrdinalIgnoreCase)))
                                    fetched.Body = await ReadBodyCappedAsync(r, maxBytes);
                                if (fetched.Body != null && IsEmptyPage(fetched.Body)) struggled = true;
                                return fetched;
                            }
                        }
                    }
                    catch (HttpRequestException ex) { last = ex; retry = true; }
                    // HttpClient reports its timeout as "A task was canceled", which says nothing to a reader of the log.
                    catch (TaskCanceledException ex) { last = new TimeoutException(SlowSiteMessage, ex); retry = true; struggled = true; }
                    catch (IOException ex) { last = ex; retry = true; struggled = true; }
                    finally
                    {
                        if (server != null && server.Exit(struggled))
                            ActivityLog.Write("SLOW", "The giveaway server is struggling; now asking for " + server.Limit + " pages at once");
                    }
                    if (retry && attempt == FetchAttempts && last != null) throw last;
                    if (retry) await Task.Delay(400 * attempt * attempt);
                }
                throw last ?? new IOException("No response from " + url);
            }
            finally { gate.Release(); }
        }

        private static Dictionary<string, GiveawayItem> IndexKnown(AppData data)
        {
            Dictionary<string, GiveawayItem> map = new Dictionary<string, GiveawayItem>(StringComparer.OrdinalIgnoreCase);
            foreach (GiveawayItem i in data.Items)
                if (i != null && !string.IsNullOrWhiteSpace(i.Url)) map[GiveawayKey(i.Url)] = i;
            return map;
        }

        private static Dictionary<string, string> BuildDomainCreators()
        {
            Dictionary<string, string> map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (KeyValuePair<string, string> kv in CreatorDomains) map[kv.Value] = kv.Key;
            return map;
        }

        private static List<string> PartnerSearchNames()
        {
            HashSet<string> names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string name in CreatorDomains.Keys) names.Add(name);
            foreach (string name in FeaturedPartnerNames) names.Add(name);
            return names.OrderBy(delegate(string x) { return x; }, StringComparer.OrdinalIgnoreCase).ToList();
        }

        private static List<string> ExtractSocialUrls(string raw)
        {
            List<string> urls = new List<string>();
            string normalized = NormalizeDiscoveryHtml(raw);
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Match m in SocialUrlRegex.Matches(normalized))
            {
                string url = WebUtility.HtmlDecode(m.Value).Trim().TrimEnd('.', ',', ';', ')', ']', '}');
                if (url.Length == 0 || !seen.Add(url)) continue;
                urls.Add(url);
            }
            return urls;
        }

        private static HttpClient MakeClient()
        {
            // TLS 1.2 plus 1.3 where Windows supports it; a site that only speaks 1.3 would otherwise be unreachable.
            try { ServicePointManager.SecurityProtocol = (SecurityProtocolType)(3072 | 12288); }
            catch (NotSupportedException) { ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; }
            ServicePointManager.DefaultConnectionLimit = 128;
            HttpClientHandler h = new HttpClientHandler();
            h.AllowAutoRedirect = true;
            h.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            HttpClient c = new HttpClient(h);
            c.Timeout = TimeSpan.FromSeconds(AppSettings.Current.HttpTimeoutSeconds);
            c.DefaultRequestHeaders.TryAddWithoutValidation("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/152 Safari/537.36");
            c.DefaultRequestHeaders.TryAddWithoutValidation("Accept-Language", "en-US,en;q=0.9");
            return c;
        }

        public static string InferCreator(string url, string fallback)
        {
            try
            {
                Uri u = new Uri(url);
                string host = u.Host.ToLowerInvariant();
                if (host.StartsWith("www.")) host = host.Substring(4);
                string creator;
                if (DomainCreators.TryGetValue(host, out creator)) return creator;
                if (!string.IsNullOrWhiteSpace(fallback)) return fallback;
                string stem = host.Split('.')[0].Replace('-', ' ').Replace('_', ' ');
                if (stem.Length == 0) return "Unknown";
                return System.Globalization.CultureInfo.InvariantCulture.TextInfo.ToTitleCase(stem);
            }
            catch { return string.IsNullOrWhiteSpace(fallback) ? "Unknown" : fallback; }
        }

        private static string NormalizeDiscoveryHtml(string s)
        {
            if (s == null) return "";
            string normalized = s.Replace("\\u002F", "/").Replace("\\u002f", "/")
                    .Replace("\\u003A", ":").Replace("\\u003a", ":")
                    .Replace("\\u0026", "&")
                    .Replace("\\/", "/");
            normalized = WebUtility.HtmlDecode(normalized);
            try { normalized = Uri.UnescapeDataString(normalized); } catch { }
            return normalized;
        }

        private static string GiveawayKey(string url)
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
                string value = url.Trim();
                int q = value.IndexOf('?');
                if (q >= 0) value = value.Substring(0, q);
                return value.TrimEnd('/').ToLowerInvariant();
            }
        }

        private static string CleanDiscoveredUrl(string rawUrl)
        {
            if (string.IsNullOrWhiteSpace(rawUrl)) return rawUrl;
            string url = WebUtility.HtmlDecode(rawUrl).Trim().TrimEnd('.', ',', ';', ')', ']', '}');
            try
            {
                Uri u = new Uri(url);
                string path = u.GetLeftPart(UriPartial.Path);
                if (!path.EndsWith("/")) path += "/";
                return path;
            }
            catch
            {
                return url;
            }
        }

        private static List<Candidate> ExtractDirectUrls(string raw, string source)
        {
            List<Candidate> list = new List<Candidate>();
            // Most fetched pages (search results, social posts) contain no giveaway domain at all;
            // skip the decode/regex work, and its temporary string copies, for those.
            if (string.IsNullOrEmpty(raw) || raw.IndexOf(".club", StringComparison.OrdinalIgnoreCase) < 0) return list;
            string normalized = NormalizeDiscoveryHtml(raw);
            MatchCollection matches = DirectUrlRegex.Matches(normalized);
            HashSet<string> seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Match m in matches)
            {
                string url = CleanDiscoveredUrl(m.Value);
                string key = GiveawayKey(url);
                if (key.Length == 0 || !seen.Add(key)) continue;
                list.Add(new Candidate(InferCreator(url, null), url, source));
            }
            return list;
        }

    }
}

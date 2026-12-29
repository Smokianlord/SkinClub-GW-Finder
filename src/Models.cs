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
    public class GiveawayItem
    {
        public string Creator { get; set; }
        public string Url { get; set; }
        public string Status { get; set; }
        public string Ticket { get; set; }
        // How many people take part, for example "27"; null when the page does not say.
        public string Participants { get; set; }
        public string PromoCode { get; set; }
        public string MinimumDeposit { get; set; }
        // Total value of the giveaway's prizes in USD, for example "1,000$"; "-" or empty when unknown.
        public string PrizePool { get; set; }
        public string Deadline { get; set; }
        public string LastChecked { get; set; }
        // When the page was last really read as a giveaway (ISO UTC). LastChecked also moves when a check
        // fails, so it must not decide which device has the newer numbers: sync compares ReadAt.
        public string ReadAt { get; set; }
        public string Source { get; set; }
        public string Error { get; set; }
        public bool Joined { get; set; }
        public string JoinedAt { get; set; }
        public string HistorySince { get; set; }
        public string RenderedAt { get; set; }
        // Quizzes only: when the quiz ends or ended, as an ISO UTC time. Used to order closed quizzes
        // from the most recently ended to the oldest.
        public string EndsAt { get; set; }
        // Your prize(s) in this giveaway, from its winners list, for example "★ Talon Knife | Fade (Minimal
        // Wear)". Empty when the list was read and you are not on it; null when it was not read yet.
        public string WonPrize { get; set; }
        // When the winners list was found on the page (ISO UTC); null while it has not been published.
        public string ResultsCheckedAt { get; set; }
        // The Steam identity (see WinIdentity) the page was last checked for, so a changed one re-checks.
        public string WinIdentity { get; set; }
        // Wins found for other Steam profiles set earlier (see Scanner.ProfileWin); shown again for that profile.
        public string ProfileWins { get; set; }
        // Set when a check failed to read the page at all; never saved.
        [System.Web.Script.Serialization.ScriptIgnore]
        public bool Unreachable { get; set; }
    }

    public class AppData
    {
        public List<GiveawayItem> Items { get; set; }
        // SkinClub community quizzes (community.skin.club/en/quizzes). Each one reuses GiveawayItem:
        // Creator = quiz title, Ticket = number of participants, PrizePool = 1st-place prize,
        // Deadline = end date or "Ended", Status = "active" (live) or "ended" (closed).
        public List<GiveawayItem> Quizzes { get; set; }
        public string LastScan { get; set; }
        public string LastDeepScan { get; set; }
        // When a Deep Search last included YouTube and web search (see Scanner.WebSearchDue).
        public string LastWebSearch { get; set; }
        // Creator sites already searched for their old giveaways (back to Scanner.ArchiveStart) by the
        // History tab's "Find old giveaways". Each site is searched once; one with unreadable pages is
        // left off so the next press tries it again. Deep Search never does this search.
        public List<string> ArchivedHosts { get; set; }

        public AppData()
        {
            Items = new List<GiveawayItem>();
            Quizzes = new List<GiveawayItem>();
            ArchivedHosts = new List<string>();
        }
    }

    public class Candidate
    {
        public string Creator;
        public string Url;
        public string Source;

        public Candidate(string creator, string url, string source)
        {
            Creator = creator;
            Url = url;
            Source = source;
        }
    }

    public class ParseResult
    {
        public string Status;
        public string Ticket;
        public string PromoCode;
        public string MinimumDeposit;
        public string PrizePool;
        public string Deadline;
        public int? Remaining;
        public int? Total;
        public string Participants = "-";
        // The site's empty template (0/0 tickets, no end date), served while its data is unavailable.
        public bool EmptyPage;
    }

    public class RenderedFields
    {
        public string Deadline = "-";
        public string PromoCode = "-";
        public string MinimumDeposit = "-";
    }

}

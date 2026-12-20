using System;
using System.Collections.Generic;
using System.Net;
using System.Net.Sockets;
using System.Threading.Tasks;

namespace SkinClubGiveawayDesktop
{
    // How many requests one server gets at once. The limit halves when the server struggles (a timeout,
    // 429/5xx or an empty page) and grows back by one after a run of good answers.
    public sealed class ServerLimiter
    {
        public const int MaxAtOnce = 8;
        public const int MinAtOnce = 2;
        private const int AnswersToGrow = 12;
        // Requests sent together fail together; they count as one sign of trouble.
        private static readonly TimeSpan SlowDownPause = TimeSpan.FromSeconds(3);

        private readonly object gate = new object();
        private readonly Queue<TaskCompletionSource<bool>> waiting = new Queue<TaskCompletionSource<bool>>();
        private int running;
        private int limit = MaxAtOnce;
        private int goodAnswers;
        private DateTime lastSlowDown = DateTime.MinValue;

        public int Limit { get { lock (gate) return limit; } }
        public int Running { get { lock (gate) return running; } }

        public Task EnterAsync()
        {
            lock (gate)
            {
                if (running < limit) { running++; return Task.FromResult(true); }
                TaskCompletionSource<bool> turn = new TaskCompletionSource<bool>();
                waiting.Enqueue(turn);
                return turn.Task;
            }
        }

        // Returns true when this answer lowered the limit. Every EnterAsync needs exactly one Exit.
        public bool Exit(bool struggled) { return Exit(struggled, DateTime.UtcNow); }

        internal bool Exit(bool struggled, DateTime nowUtc)
        {
            bool lowered = false;
            List<TaskCompletionSource<bool>> next = new List<TaskCompletionSource<bool>>();
            lock (gate)
            {
                running--;
                if (struggled)
                {
                    goodAnswers = 0;
                    if (limit > MinAtOnce && nowUtc - lastSlowDown >= SlowDownPause)
                    {
                        limit = Math.Max(MinAtOnce, limit / 2);
                        lastSlowDown = nowUtc;
                        lowered = true;
                    }
                }
                else if (limit < MaxAtOnce && ++goodAnswers >= AnswersToGrow)
                {
                    goodAnswers = 0;
                    limit++;
                }
                while (running < limit && waiting.Count > 0) { running++; next.Add(waiting.Dequeue()); }
            }
            // Outside the lock and on other threads: a waiter's work must not run inside this call.
            foreach (TaskCompletionSource<bool> turn in next)
            {
                TaskCompletionSource<bool> mine = turn;
                Task.Run(delegate { mine.SetResult(true); });
            }
            return lowered;
        }

        private static readonly object MapGate = new object();
        private static readonly Dictionary<string, Task<string>> Addresses = new Dictionary<string, Task<string>>(StringComparer.OrdinalIgnoreCase);
        private static readonly Dictionary<string, ServerLimiter> Servers = new Dictionary<string, ServerLimiter>(StringComparer.OrdinalIgnoreCase);

        // Nearly all creator sites (<name>.club) share one server, so they are counted together by address.
        // Other sites (YouTube, Telegram, Steam, ...) only have the per-site limit: null.
        public static async Task<ServerLimiter> ForUrlAsync(string url)
        {
            string host = GiveawayInfo.HostKey(url);
            if (string.IsNullOrEmpty(host) || !host.EndsWith(".club", StringComparison.OrdinalIgnoreCase)) return null;
            Task<string> lookup;
            lock (MapGate)
            {
                if (!Addresses.TryGetValue(host, out lookup)) Addresses[host] = lookup = AddressAsync(host);
            }
            string address = await lookup;
            if (address == null)
            {
                // A failed lookup is tried again next time; until then the site counts as its own server.
                lock (MapGate) Addresses.Remove(host);
                address = host;
            }
            return ForServer(address);
        }

        internal static ServerLimiter ForServer(string address)
        {
            lock (MapGate)
            {
                ServerLimiter limiter;
                if (!Servers.TryGetValue(address, out limiter)) Servers[address] = limiter = new ServerLimiter();
                return limiter;
            }
        }

        private static async Task<string> AddressAsync(string host)
        {
            try
            {
                List<string> all = new List<string>();
                foreach (IPAddress a in await Dns.GetHostAddressesAsync(host))
                    if (a.AddressFamily == AddressFamily.InterNetwork) all.Add(a.ToString());
                all.Sort(StringComparer.Ordinal);
                return all.Count == 0 ? null : all[0];
            }
            catch (SocketException) { return null; }
            catch (ArgumentException) { return null; }
        }
    }
}

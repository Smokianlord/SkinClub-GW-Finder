using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Text;

namespace SkinClubGiveawayDesktop
{
    // Standalone ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1..15)
    public static class QrEncoder
    {
        // (totalCodewords, ecPerBlock, numBlocksGroup1, dataPerBlockG1, numBlocksGroup2, dataPerBlockG2) for ECC Level M
        private static readonly int[][] VersionTableM = new int[][]
        {
            null,
            new[] {  26, 10, 1, 16, 0,  0 }, // V1 (21x21)
            new[] {  44, 16, 1, 28, 0,  0 }, // V2 (25x25)
            new[] {  70, 26, 1, 44, 0,  0 }, // V3 (29x29)
            new[] { 100, 18, 2, 32, 0,  0 }, // V4 (33x33)
            new[] { 134, 24, 2, 43, 0,  0 }, // V5 (37x37)
            new[] { 172, 16, 4, 27, 0,  0 }, // V6 (41x41)
            new[] { 196, 18, 4, 31, 0,  0 }, // V7 (45x45)
            new[] { 242, 22, 2, 38, 2, 39 }, // V8 (49x49)
            new[] { 292, 22, 3, 36, 2, 37 }, // V9 (53x53)
            new[] { 346, 26, 4, 43, 1, 44 }, // V10 (57x57)
            new[] { 404, 30, 1, 50, 4, 51 }, // V11 (61x61)
            new[] { 466, 22, 6, 36, 2, 37 }, // V12 (65x65)
            new[] { 532, 22, 8, 37, 1, 38 }, // V13 (69x69)
            new[] { 581, 24, 4, 40, 5, 41 }, // V14 (73x73)
            new[] { 655, 24, 5, 41, 5, 42 }, // V15 (77x77)
        };

        private static readonly int[][] AlignmentPositions = new int[][]
        {
            null,
            new int[0],
            new[] { 6, 18 },
            new[] { 6, 22 },
            new[] { 6, 26 },
            new[] { 6, 30 },
            new[] { 6, 34 },
            new[] { 6, 22, 38 },
            new[] { 6, 24, 42 },
            new[] { 6, 26, 46 },
            new[] { 6, 28, 50 },
            new[] { 6, 30, 54 },
            new[] { 6, 32, 58 },
            new[] { 6, 34, 62 },
            new[] { 6, 26, 46, 66 },
            new[] { 6, 26, 48, 70 },
        };

        private static readonly int[] GfExp = new int[512];
        private static readonly int[] GfLog = new int[256];

        static QrEncoder()
        {
            int x = 1;
            for (int i = 0; i < 255; i++)
            {
                GfExp[i] = x;
                GfLog[x] = i;
                x <<= 1;
                if ((x & 0x100) != 0) x ^= 0x11D;
            }
            for (int i = 255; i < 512; i++) GfExp[i] = GfExp[i - 255];
        }

        private static int GfMul(int a, int b)
        {
            if (a == 0 || b == 0) return 0;
            return GfExp[GfLog[a] + GfLog[b]];
        }

        private static int[] RsGeneratorPoly(int degree)
        {
            int[] poly = new int[] { 1 };
            for (int i = 0; i < degree; i++)
            {
                int[] next = new int[poly.Length + 1];
                int factor = GfExp[i];
                for (int j = 0; j < poly.Length; j++)
                {
                    next[j] ^= poly[j];
                    next[j + 1] ^= GfMul(poly[j], factor);
                }
                poly = next;
            }
            return poly;
        }

        private static byte[] RsComputeRemainder(byte[] data, int ecLen)
        {
            int[] gen = RsGeneratorPoly(ecLen);
            int[] msg = new int[data.Length + ecLen];
            for (int i = 0; i < data.Length; i++) msg[i] = data[i] & 0xFF;
            for (int i = 0; i < data.Length; i++)
            {
                int coef = msg[i];
                if (coef == 0) continue;
                for (int j = 0; j < gen.Length; j++)
                {
                    msg[i + j] ^= GfMul(gen[j], coef);
                }
            }
            byte[] rem = new byte[ecLen];
            for (int i = 0; i < ecLen; i++) rem[i] = (byte)msg[data.Length + i];
            return rem;
        }

        public static bool[,] Encode(string text)
        {
            byte[] utf8 = Encoding.UTF8.GetBytes(text ?? "");
            int version = -1;
            for (int v = 1; v < VersionTableM.Length; v++)
            {
                int[] row = VersionTableM[v];
                int dataCapacityBytes = row[2] * row[3] + row[4] * row[5];
                int charCountBits = v <= 9 ? 8 : 16;
                int neededBits = 4 + charCountBits + utf8.Length * 8;
                if (neededBits <= dataCapacityBytes * 8)
                {
                    version = v;
                    break;
                }
            }
            if (version < 0) throw new ArgumentException("QR payload too long (" + utf8.Length + " bytes)");

            int[] spec = VersionTableM[version];
            int totalDataBytes = spec[2] * spec[3] + spec[4] * spec[5];
            int ecPerBlock = spec[1];

            // Build data bit stream
            List<int> bits = new List<int>(totalDataBytes * 8);
            AppendBits(bits, 4, 4); // Byte mode
            AppendBits(bits, utf8.Length, version <= 9 ? 8 : 16);
            foreach (byte b in utf8) AppendBits(bits, b, 8);
            int maxDataBits = totalDataBytes * 8;
            int term = Math.Min(4, maxDataBits - bits.Count);
            AppendBits(bits, 0, term);
            while (bits.Count % 8 != 0) bits.Add(0);
            int padIdx = 0;
            while (bits.Count < maxDataBits)
            {
                AppendBits(bits, (padIdx++ % 2 == 0) ? 0xEC : 0x11, 8);
            }

            byte[] dataBytes = new byte[totalDataBytes];
            for (int i = 0; i < totalDataBytes; i++)
            {
                int val = 0;
                for (int b = 0; b < 8; b++) val = (val << 1) | bits[i * 8 + b];
                dataBytes[i] = (byte)val;
            }

            // Split blocks & compute ECC
            List<byte[]> dataBlocks = new List<byte[]>();
            List<byte[]> ecBlocks = new List<byte[]>();
            int offset = 0;
            for (int i = 0; i < spec[2]; i++)
            {
                byte[] blk = new byte[spec[3]];
                Array.Copy(dataBytes, offset, blk, 0, spec[3]);
                offset += spec[3];
                dataBlocks.Add(blk);
                ecBlocks.Add(RsComputeRemainder(blk, ecPerBlock));
            }
            for (int i = 0; i < spec[4]; i++)
            {
                byte[] blk = new byte[spec[5]];
                Array.Copy(dataBytes, offset, blk, 0, spec[5]);
                offset += spec[5];
                dataBlocks.Add(blk);
                ecBlocks.Add(RsComputeRemainder(blk, ecPerBlock));
            }

            // Interleave codewords
            List<byte> allCodewords = new List<byte>(spec[0]);
            int maxDataLen = Math.Max(spec[3], spec[5]);
            for (int col = 0; col < maxDataLen; col++)
                foreach (byte[] blk in dataBlocks)
                    if (col < blk.Length) allCodewords.Add(blk[col]);
            for (int col = 0; col < ecPerBlock; col++)
                foreach (byte[] blk in ecBlocks)
                    allCodewords.Add(blk[col]);

            int size = 17 + version * 4;
            bool[,] modules = new bool[size, size];
            bool[,] isFunc = new bool[size, size];

            PlaceFinder(modules, isFunc, 0, 0);
            PlaceFinder(modules, isFunc, size - 7, 0);
            PlaceFinder(modules, isFunc, 0, size - 7);

            // Separators + timing
            for (int i = 0; i < 8; i++)
            {
                SetFunc(modules, isFunc, 7, i, false);
                SetFunc(modules, isFunc, i, 7, false);
                SetFunc(modules, isFunc, size - 8, i, false);
                SetFunc(modules, isFunc, size - 1 - i, 7, false);
                SetFunc(modules, isFunc, 7, size - 1 - i, false);
                SetFunc(modules, isFunc, i, size - 8, false);
            }
            for (int i = 8; i < size - 8; i++)
            {
                bool black = (i % 2 == 0);
                SetFunc(modules, isFunc, i, 6, black);
                SetFunc(modules, isFunc, 6, i, black);
            }
            // Dark module
            SetFunc(modules, isFunc, 8, 4 * version + 9, true);

            // Alignment patterns
            int[] align = AlignmentPositions[version];
            for (int i = 0; i < align.Length; i++)
            {
                for (int j = 0; j < align.Length; j++)
                {
                    int cx = align[i], cy = align[j];
                    if ((cx == 6 && cy == 6) || (cx == 6 && cy == size - 7) || (cx == size - 7 && cy == 6)) continue;
                    PlaceAlignment(modules, isFunc, cx, cy);
                }
            }

            // Reserve format info + version info
            for (int i = 0; i < 9; i++)
            {
                if (i != 6) { isFunc[8, i] = true; isFunc[i, 8] = true; }
            }
            for (int i = 0; i < 8; i++)
            {
                isFunc[size - 1 - i, 8] = true;
                isFunc[8, size - 1 - i] = true;
            }
            if (version >= 7)
            {
                int verBits = ComputeVersionInfoBits(version);
                for (int i = 0; i < 18; i++)
                {
                    bool bit = ((verBits >> i) & 1) != 0;
                    int a = size - 11 + (i % 3), b = i / 3;
                    SetFunc(modules, isFunc, a, b, bit);
                    SetFunc(modules, isFunc, b, a, bit);
                }
            }

            // Place data bits in zig-zag
            List<int> streamBits = new List<int>(allCodewords.Count * 8 + 7);
            foreach (byte cw in allCodewords) AppendBits(streamBits, cw, 8);
            int bitIdx = 0;
            bool up = true;
            for (int right = size - 1; right >= 1; right -= 2)
            {
                if (right == 6) right = 5;
                for (int vert = 0; vert < size; vert++)
                {
                    int y = up ? (size - 1 - vert) : vert;
                    for (int dx = 0; dx < 2; dx++)
                    {
                        int x = right - dx;
                        if (isFunc[x, y]) continue;
                        bool bit = bitIdx < streamBits.Count && streamBits[bitIdx++] == 1;
                        modules[x, y] = bit;
                    }
                }
                up = !up;
            }

            // Pick best mask
            int bestMask = 0;
            int bestScore = int.MaxValue;
            for (int mask = 0; mask < 8; mask++)
            {
                bool[,] cand = (bool[,])modules.Clone();
                ApplyMask(cand, isFunc, mask);
                WriteFormatBits(cand, 0, mask); // ECC Level M = format indicator 00 (0)
                int score = PenaltyScore(cand);
                if (score < bestScore) { bestScore = score; bestMask = mask; }
            }

            ApplyMask(modules, isFunc, bestMask);
            WriteFormatBits(modules, 0, bestMask);
            return modules;
        }

        public static Bitmap RenderBitmap(string text, int pixelSize, Color darkColor, Color lightColor)
        {
            bool[,] matrix = Encode(text);
            int n = matrix.GetLength(0);
            int quiet = 4;
            int total = n + quiet * 2;
            int modPx = Math.Max(2, pixelSize / total);
            int drawSize = modPx * total;
            int offset = Math.Max(0, (pixelSize - drawSize) / 2);
            Bitmap bmp = new Bitmap(pixelSize, pixelSize);
            using (Graphics g = Graphics.FromImage(bmp))
            {
                g.Clear(lightColor);
                using (SolidBrush dark = new SolidBrush(darkColor))
                {
                    for (int y = 0; y < n; y++)
                    {
                        for (int x = 0; x < n; x++)
                        {
                            if (!matrix[x, y]) continue;
                            g.FillRectangle(dark, offset + (x + quiet) * modPx, offset + (y + quiet) * modPx, modPx, modPx);
                        }
                    }
                }
            }
            return bmp;
        }

        private static void AppendBits(List<int> list, int value, int count)
        {
            for (int i = count - 1; i >= 0; i--) list.Add((value >> i) & 1);
        }

        private static void SetFunc(bool[,] m, bool[,] f, int x, int y, bool val)
        {
            m[x, y] = val;
            f[x, y] = true;
        }

        private static void PlaceFinder(bool[,] m, bool[,] f, int x0, int y0)
        {
            for (int dy = 0; dy < 7; dy++)
                for (int dx = 0; dx < 7; dx++)
                {
                    bool black = dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4);
                    SetFunc(m, f, x0 + dx, y0 + dy, black);
                }
        }

        private static void PlaceAlignment(bool[,] m, bool[,] f, int cx, int cy)
        {
            for (int dy = -2; dy <= 2; dy++)
                for (int dx = -2; dx <= 2; dx++)
                {
                    bool black = Math.Max(Math.Abs(dx), Math.Abs(dy)) != 1;
                    SetFunc(m, f, cx + dx, cy + dy, black);
                }
        }

        private static int ComputeVersionInfoBits(int version)
        {
            int rem = version;
            for (int i = 0; i < 12; i++) rem = (rem << 1) ^ (((rem >> 11) & 1) * 0x1F25);
            return (version << 12) | rem;
        }

        private static void WriteFormatBits(bool[,] m, int eccIndicator, int mask)
        {
            int data = (eccIndicator << 3) | mask;
            int rem = data;
            for (int i = 0; i < 10; i++) rem = (rem << 1) ^ (((rem >> 9) & 1) * 0x537);
            int bits = ((data << 10) | rem) ^ 0x5412;
            int size = m.GetLength(0);

            for (int i = 0; i <= 5; i++) m[8, i] = ((bits >> i) & 1) != 0;
            m[8, 7] = ((bits >> 6) & 1) != 0;
            m[8, 8] = ((bits >> 7) & 1) != 0;
            m[7, 8] = ((bits >> 8) & 1) != 0;
            for (int i = 9; i < 15; i++) m[14 - i, 8] = ((bits >> i) & 1) != 0;

            for (int i = 0; i < 8; i++) m[size - 1 - i, 8] = ((bits >> i) & 1) != 0;
            for (int i = 8; i < 15; i++) m[8, size - 15 + i] = ((bits >> i) & 1) != 0;
        }

        private static void ApplyMask(bool[,] m, bool[,] f, int mask)
        {
            int size = m.GetLength(0);
            for (int y = 0; y < size; y++)
            {
                for (int x = 0; x < size; x++)
                {
                    if (f[x, y]) continue;
                    bool invert;
                    switch (mask)
                    {
                        case 0: invert = (x + y) % 2 == 0; break;
                        case 1: invert = y % 2 == 0; break;
                        case 2: invert = x % 3 == 0; break;
                        case 3: invert = (x + y) % 3 == 0; break;
                        case 4: invert = (y / 2 + x / 3) % 2 == 0; break;
                        case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                        case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                        default: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                    }
                    if (invert) m[x, y] = !m[x, y];
                }
            }
        }

        private static int PenaltyScore(bool[,] m)
        {
            int size = m.GetLength(0);
            int score = 0;
            // Rule 1: runs of 5+
            for (int y = 0; y < size; y++)
            {
                int runX = 1, runY = 1;
                for (int x = 1; x < size; x++)
                {
                    if (m[x, y] == m[x - 1, y]) { runX++; if (runX == 5) score += 3; else if (runX > 5) score++; } else runX = 1;
                    if (m[y, x] == m[y, x - 1]) { runY++; if (runY == 5) score += 3; else if (runY > 5) score++; } else runY = 1;
                }
            }
            // Rule 2: 2x2 blocks
            for (int y = 0; y < size - 1; y++)
                for (int x = 0; x < size - 1; x++)
                    if (m[x, y] == m[x + 1, y] && m[x, y] == m[x, y + 1] && m[x, y] == m[x + 1, y + 1]) score += 3;
            // Rule 3: finder-like pattern 1:1:3:1:1
            for (int y = 0; y < size; y++)
                for (int x = 0; x <= size - 11; x++)
                {
                    if (IsFinderLikeRow(m, x, y) || IsFinderLikeCol(m, y, x)) score += 40;
                }
            // Rule 4: dark ratio
            int dark = 0;
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) if (m[x, y]) dark++;
            int pct = (dark * 100) / (size * size);
            int diff = Math.Abs(pct - 50) / 5;
            score += diff * 10;
            return score;
        }

        private static bool IsFinderLikeRow(bool[,] m, int x, int y)
        {
            bool[] p1 = { true, false, true, true, true, false, true, false, false, false, false };
            bool[] p2 = { false, false, false, false, true, false, true, true, true, false, true };
            bool m1 = true, m2 = true;
            for (int i = 0; i < 11; i++) { if (m[x + i, y] != p1[i]) m1 = false; if (m[x + i, y] != p2[i]) m2 = false; }
            return m1 || m2;
        }

        private static bool IsFinderLikeCol(bool[,] m, int x, int y)
        {
            bool[] p1 = { true, false, true, true, true, false, true, false, false, false, false };
            bool[] p2 = { false, false, false, false, true, false, true, true, true, false, true };
            bool m1 = true, m2 = true;
            for (int i = 0; i < 11; i++) { if (m[x, y + i] != p1[i]) m1 = false; if (m[x, y + i] != p2[i]) m2 = false; }
            return m1 || m2;
        }
    }
}

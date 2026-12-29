using System;
using System.IO;
using System.Text;

namespace SkinClubGiveawayDesktop
{
    // Writes the app's JSON files so that a crash or power cut can never leave the only copy damaged:
    // the new text is written and flushed to disk under another name first, then swapped in, and the
    // previous version stays next to it as <file>.bak.
    internal static class SafeFile
    {
        public static void Write(string path, string text, Encoding encoding)
        {
            string dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            string temp = path + ".tmp";
            using (FileStream file = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                byte[] mark = encoding.GetPreamble();
                file.Write(mark, 0, mark.Length);
                byte[] bytes = encoding.GetBytes(text);
                file.Write(bytes, 0, bytes.Length);
                // To the disk itself, not only to Windows' cache: a power cut right after the swap must
                // not leave a file full of zeros.
                file.Flush(true);
            }
            if (!File.Exists(path)) { File.Move(temp, path); return; }
            if (LooksWhole(path)) { File.Replace(temp, path, path + ".bak"); return; }
            // The file being replaced is damaged. It must not become the backup: the good .bak stays.
            KeepDamagedCopy(path);
            File.Delete(path);
            File.Move(temp, path);
        }

        // A copy of a file that cannot be read, kept for recovery.
        public static void KeepDamagedCopy(string path)
        {
            File.Copy(path, path + ".corrupt-" + DateTime.UtcNow.ToString("yyyyMMddHHmmssfff"), false);
        }

        // Cheap check of a JSON file's two ends: a file cut short or filled with zeros fails it.
        public static bool LooksWhole(string path)
        {
            using (FileStream file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            {
                if (file.Length < 2) return false;
                byte[] head = new byte[(int)Math.Min(16, file.Length)], tail = new byte[head.Length];
                file.Read(head, 0, head.Length);
                file.Seek(-tail.Length, SeekOrigin.End);
                file.Read(tail, 0, tail.Length);
                string first = Encoding.UTF8.GetString(head).TrimStart('\uFEFF', ' ', '\r', '\n', '\t');
                string last = Encoding.UTF8.GetString(tail).TrimEnd(' ', '\r', '\n', '\t');
                return (first.StartsWith("{", StringComparison.Ordinal) && last.EndsWith("}", StringComparison.Ordinal)) ||
                       (first.StartsWith("[", StringComparison.Ordinal) && last.EndsWith("]", StringComparison.Ordinal));
            }
        }

        // Another program (a backup tool, an antivirus scan) can hold the file for a moment. That is not
        // damage: wait for it, and give up with the real error rather than treat the data as lost.
        public static string ReadPatiently(string path)
        {
            for (int attempt = 1; ; attempt++)
            {
                try { return File.ReadAllText(path, Encoding.UTF8); }
                catch (FileNotFoundException) { throw; }
                catch (IOException) { if (attempt == 15) throw; }
                catch (UnauthorizedAccessException) { if (attempt == 15) throw; }
                System.Threading.Thread.Sleep(200);
            }
        }
    }
}

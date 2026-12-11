using System;
using System.Drawing;
using System.Linq;
using System.Windows.Forms;

namespace SkinClubGiveawayDesktop
{
    public sealed class QrSyncTabView : Panel
    {
        private readonly WirelessSyncService service;
        private readonly Func<AppData> getLivePrimary;

        private PictureBox qrPicture;
        private Label qrHintLabel;
        private Label urlLabel;
        private UiButton qrModeBtn;
        private UiPicker profilePicker;
        private Label userIdLabel;
        private Label statsLabel;
        private Label serverStatusLabel;
        private Label lastSyncLabel;
        private UiButton scanWifiBtn;
        private CheckBox legacyCheck;
        private TextBox syncLogBox;
        private bool showingApkQr;
        private bool updatingPicker;

        public QrSyncTabView(WirelessSyncService syncService, Func<AppData> getPrimary)
        {
            service = syncService;
            getLivePrimary = getPrimary;
            Dock = DockStyle.Fill;
            BackColor = Ui.Surface;
            Padding = new Padding(20, 16, 20, 16);

            BuildLayout();

            service.OnLog += delegate(string line)
            {
                if (IsDisposed || !IsHandleCreated) return;
                BeginInvoke(new Action(delegate { AppendSyncLog(line); }));
            };
            service.OnStateChanged += delegate
            {
                if (IsDisposed || !IsHandleCreated) return;
                BeginInvoke(new Action(RefreshState));
            };
        }

        private void BuildLayout()
        {
            TableLayoutPanel root = new TableLayoutPanel();
            root.Dock = DockStyle.Fill;
            root.BackColor = Ui.Surface;
            root.ColumnCount = 2;
            root.RowCount = 1;
            root.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 332F));
            root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100F));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));
            Controls.Add(root);

            // Left Card: QR Display + APK Toggle
            Panel qrCard = new Panel();
            qrCard.Dock = DockStyle.Fill;
            qrCard.BackColor = Ui.Bg;
            qrCard.Padding = new Padding(18, 12, 18, 12);
            qrCard.Margin = new Padding(0, 0, 16, 0);
            root.Controls.Add(qrCard, 0, 0);

            TableLayoutPanel qrInner = new TableLayoutPanel();
            qrInner.Dock = DockStyle.Fill;
            qrInner.BackColor = Ui.Bg;
            qrInner.ColumnCount = 1;
            qrInner.RowCount = 5;
            qrInner.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100F));
            // The QR code takes the room left over by the fixed rows below it, so nothing overlaps
            // when the window is short; it never grows past 190 px.
            qrInner.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));
            qrInner.RowStyles.Add(new RowStyle(SizeType.Absolute, 42F));
            qrInner.RowStyles.Add(new RowStyle(SizeType.Absolute, 38F));
            qrInner.RowStyles.Add(new RowStyle(SizeType.Absolute, 6F));
            qrInner.RowStyles.Add(new RowStyle(SizeType.Absolute, 46F));
            qrCard.Controls.Add(qrInner);

            Panel qrFrame = new Panel();
            qrFrame.Size = new Size(190, 190);
            qrFrame.Anchor = AnchorStyles.None;
            qrInner.Resize += delegate
            {
                int side = Math.Max(90, Math.Min(190, qrInner.Height - (42 + 38 + 6 + 46) - 8));
                qrFrame.Size = new Size(side, side);
            };
            qrFrame.BackColor = Color.White;
            qrFrame.Padding = new Padding(6);
            qrPicture = new PictureBox();
            qrPicture.Dock = DockStyle.Fill;
            qrPicture.SizeMode = PictureBoxSizeMode.Zoom;
            qrPicture.BackColor = Color.White;
            qrFrame.Controls.Add(qrPicture);
            qrInner.Controls.Add(qrFrame, 0, 0);

            qrHintLabel = new Label();
            qrHintLabel.Dock = DockStyle.Fill;
            qrHintLabel.ForeColor = Ui.Cyan;
            qrHintLabel.Font = new Font("Segoe UI", 9F, FontStyle.Bold);
            qrHintLabel.TextAlign = ContentAlignment.MiddleCenter;
            qrInner.Controls.Add(qrHintLabel, 0, 1);

            urlLabel = new Label();
            urlLabel.Dock = DockStyle.Fill;
            urlLabel.ForeColor = Ui.Muted;
            urlLabel.Font = Ui.MonoFont(9F);
            urlLabel.TextAlign = ContentAlignment.MiddleCenter;
            urlLabel.Cursor = Cursors.Hand;
            urlLabel.Click += delegate
            {
                string ip = WirelessSyncService.LocalIpv4Addresses().FirstOrDefault() ?? "127.0.0.1";
                string u = showingApkQr ? service.BuildApkDownloadUrl() : ("http://" + ip + ":" + WirelessSyncService.DefaultPort);
                try { Clipboard.SetText(u); AppendSyncLog("Copied URL: " + u); } catch { }
            };
            qrInner.Controls.Add(urlLabel, 0, 2);

            qrInner.Controls.Add(new Panel { Dock = DockStyle.Fill, BackColor = Ui.Bg }, 0, 3);

            // The two QR actions sit side by side under the code.
            TableLayoutPanel qrActions = new TableLayoutPanel();
            qrActions.Dock = DockStyle.Fill;
            qrActions.Margin = new Padding(0);
            qrActions.BackColor = Ui.Bg;
            qrActions.ColumnCount = 2;
            qrActions.RowCount = 1;
            qrActions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50F));
            qrActions.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 50F));
            qrActions.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));
            qrInner.Controls.Add(qrActions, 0, 4);

            qrModeBtn = UiButton.Create("Get App QR", UiButtonKind.Primary, 0);
            qrModeBtn.Dock = DockStyle.Fill;
            qrModeBtn.Margin = new Padding(0, 2, 5, 0);
            qrModeBtn.FlatBackground = true;
            qrModeBtn.Click += delegate { showingApkQr = !showingApkQr; RefreshQr(); };
            qrActions.Controls.Add(qrModeBtn, 0, 0);

            UiButton rotateBtn = UiButton.Create("New Secret", UiButtonKind.Ghost, 0);
            rotateBtn.Dock = DockStyle.Fill;
            rotateBtn.Margin = new Padding(5, 2, 0, 0);
            rotateBtn.FlatBackground = true;
            rotateBtn.Click += delegate { service.RotateToken(); };
            qrActions.Controls.Add(rotateBtn, 1, 0);

            // Right Panel: Multi-User Identity + Flush Action Grid + Logs
            TableLayoutPanel right = new TableLayoutPanel();
            right.Dock = DockStyle.Fill;
            right.BackColor = Ui.Bg;
            right.Padding = new Padding(20, 14, 20, 14);
            right.Margin = Padding.Empty;
            right.ColumnCount = 1;
            right.RowCount = 6;
            right.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100F));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 20F));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 44F));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 82F));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 46F));
            right.RowStyles.Add(new RowStyle(SizeType.Absolute, 28F));
            right.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));
            root.Controls.Add(right, 1, 0);

            Label profHeader = new Label();
            profHeader.Text = "USER PROFILE (UNIQUE DATA ID)";
            profHeader.Dock = DockStyle.Fill;
            profHeader.Margin = Padding.Empty;
            profHeader.ForeColor = Ui.Pink;
            profHeader.Font = Ui.DisplayFont(9F);
            profHeader.TextAlign = ContentAlignment.MiddleLeft;
            right.Controls.Add(profHeader, 0, 0);

            // Row 1: Precisely aligned User Picker + Buttons + ID
            TableLayoutPanel profTable = new TableLayoutPanel();
            profTable.Dock = DockStyle.Fill;
            profTable.BackColor = Ui.Bg;
            profTable.Margin = Padding.Empty;
            profTable.ColumnCount = 4;
            profTable.RowCount = 1;
            profTable.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 270F));
            profTable.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 118F));
            profTable.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 104F));
            profTable.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100F));
            profTable.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));

            profilePicker = new UiPicker();
            profilePicker.Dock = DockStyle.Fill;
            profilePicker.Margin = new Padding(0, 4, 8, 4);
            profilePicker.FlatBackground = true;
            profilePicker.SelectedIndexChanged += delegate
            {
                if (updatingPicker) return;
                int idx = profilePicker.SelectedIndex;
                if (idx >= 0 && idx < service.Config.Profiles.Count)
                    service.SwitchActiveProfile(service.Config.Profiles[idx].UserId);
            };

            UiButton addUserBtn = UiButton.Create("+ New User", UiButtonKind.Ghost, 0);
            addUserBtn.Dock = DockStyle.Fill;
            addUserBtn.Margin = new Padding(0, 4, 8, 4);
            addUserBtn.FlatBackground = true;
            addUserBtn.Click += delegate { PromptNewUser(); };

            UiButton renameBtn = UiButton.Create("Rename", UiButtonKind.Ghost, 0);
            renameBtn.Dock = DockStyle.Fill;
            renameBtn.Margin = new Padding(0, 4, 12, 4);
            renameBtn.FlatBackground = true;
            renameBtn.Click += delegate { PromptRenameUser(); };

            userIdLabel = new Label();
            userIdLabel.Dock = DockStyle.Fill;
            userIdLabel.Margin = Padding.Empty;
            userIdLabel.TextAlign = ContentAlignment.MiddleLeft;
            userIdLabel.ForeColor = Ui.Cyan;
            userIdLabel.Font = Ui.MonoFont(9.5F);
            userIdLabel.AutoEllipsis = true;
            userIdLabel.Cursor = Cursors.Hand;
            userIdLabel.Click += delegate
            {
                try { Clipboard.SetText(service.ActiveProfile.UserId); AppendSyncLog("Copied User ID: " + service.ActiveProfile.UserId); } catch { }
            };

            profTable.Controls.Add(profilePicker, 0, 0);
            profTable.Controls.Add(addUserBtn, 1, 0);
            profTable.Controls.Add(renameBtn, 2, 0);
            profTable.Controls.Add(userIdLabel, 3, 0);
            right.Controls.Add(profTable, 0, 1);

            // Row 2: Status summary block (exact flush left/right alignment)
            TableLayoutPanel infoBox = new TableLayoutPanel();
            infoBox.Dock = DockStyle.Fill;
            infoBox.BackColor = Ui.Surface;
            infoBox.Padding = new Padding(14, 6, 14, 6);
            infoBox.Margin = new Padding(0, 4, 0, 6);
            infoBox.ColumnCount = 1;
            infoBox.RowCount = 3;
            infoBox.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100F));
            infoBox.RowStyles.Add(new RowStyle(SizeType.Percent, 34F));
            infoBox.RowStyles.Add(new RowStyle(SizeType.Percent, 33F));
            infoBox.RowStyles.Add(new RowStyle(SizeType.Percent, 33F));
            statsLabel = new Label { Dock = DockStyle.Fill, ForeColor = Ui.Text, Font = Ui.DisplayFont(9.5F), TextAlign = ContentAlignment.MiddleLeft };
            serverStatusLabel = new Label { Dock = DockStyle.Fill, ForeColor = Ui.Lime, Font = new Font("Segoe UI", 9F), TextAlign = ContentAlignment.MiddleLeft };
            lastSyncLabel = new Label { Dock = DockStyle.Fill, ForeColor = Ui.Muted, Font = new Font("Segoe UI", 9F), TextAlign = ContentAlignment.MiddleLeft, AutoEllipsis = true };
            infoBox.Controls.Add(statsLabel, 0, 0);
            infoBox.Controls.Add(serverStatusLabel, 0, 1);
            infoBox.Controls.Add(lastSyncLabel, 0, 2);
            right.Controls.Add(infoBox, 0, 2);

            // Row 3: 4 Equal-Width Aligned Action Buttons (flush with infoBox and logWrap)
            TableLayoutPanel actionGrid = new TableLayoutPanel();
            actionGrid.Dock = DockStyle.Fill;
            actionGrid.BackColor = Ui.Bg;
            actionGrid.Margin = Padding.Empty;
            actionGrid.ColumnCount = 4;
            actionGrid.RowCount = 1;
            for (int c = 0; c < 4; c++) actionGrid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 25F));
            actionGrid.RowStyles.Add(new RowStyle(SizeType.Percent, 100F));

            scanWifiBtn = UiButton.Create("Find Phone on Wi-Fi", UiButtonKind.Primary, 0);
            scanWifiBtn.Dock = DockStyle.Fill;
            scanWifiBtn.Margin = new Padding(0, 3, 6, 3);
            scanWifiBtn.FlatBackground = true;
            scanWifiBtn.Click += async delegate
            {
                scanWifiBtn.Enabled = false;
                await service.ScanSubnetAndSyncPhonesAsync();
                scanWifiBtn.Enabled = true;
            };

            UiButton fwBtn = UiButton.Create("Allow Firewall", UiButtonKind.Ghost, 0);
            fwBtn.Dock = DockStyle.Fill;
            fwBtn.Margin = new Padding(6, 3, 6, 3);
            fwBtn.FlatBackground = true;
            fwBtn.Click += delegate
            {
                try { WirelessSyncService.OpenFirewallPortWithUac(); AppendSyncLog("Windows Firewall rule allowed on port " + WirelessSyncService.DefaultPort); }
                catch (Exception ex) { AppendSyncLog("Firewall permission canceled/failed: " + ex.Message); }
            };

            UiButton importBtn = UiButton.Create("Import List", UiButtonKind.Ghost, 0);
            importBtn.Dock = DockStyle.Fill;
            importBtn.Margin = new Padding(6, 3, 6, 3);
            importBtn.FlatBackground = true;
            importBtn.Click += delegate { PromptImportGiveawayList(); };

            UiButton exportBtn = UiButton.Create("Export List", UiButtonKind.Ghost, 0);
            exportBtn.Dock = DockStyle.Fill;
            exportBtn.Margin = new Padding(6, 3, 0, 3);
            exportBtn.FlatBackground = true;
            exportBtn.Click += delegate { PromptExportGiveawayList(); };

            actionGrid.Controls.Add(scanWifiBtn, 0, 0);
            actionGrid.Controls.Add(fwBtn, 1, 0);
            actionGrid.Controls.Add(importBtn, 2, 0);
            actionGrid.Controls.Add(exportBtn, 3, 0);
            right.Controls.Add(actionGrid, 0, 3);

            // Row 4: Clean option row
            legacyCheck = new CheckBox();
            // Over Wi-Fi the QR token is always required; this only covers a phone on a USB cable.
            legacyCheck.Text = "Allow sync over a USB cable without scanning the QR code";
            legacyCheck.Checked = service.AllowLegacyFirstMigration;
            legacyCheck.Dock = DockStyle.Fill;
            legacyCheck.ForeColor = Ui.Muted;
            legacyCheck.Font = new Font("Segoe UI", 9F);
            legacyCheck.Margin = new Padding(2, 0, 0, 2);
            legacyCheck.CheckedChanged += delegate { service.AllowLegacyFirstMigration = legacyCheck.Checked; };
            right.Controls.Add(legacyCheck, 0, 4);

            // Row 5: Sync Log area (exact flush left/right alignment)
            Panel logWrap = new Panel();
            logWrap.Dock = DockStyle.Fill;
            logWrap.BackColor = Color.FromArgb(16, 14, 34);
            logWrap.Padding = new Padding(12);
            logWrap.Margin = new Padding(0, 4, 0, 0);
            syncLogBox = new TextBox();
            syncLogBox.Multiline = true;
            syncLogBox.ReadOnly = true;
            syncLogBox.ScrollBars = ScrollBars.Vertical;
            syncLogBox.Dock = DockStyle.Fill;
            syncLogBox.BorderStyle = BorderStyle.None;
            syncLogBox.BackColor = Color.FromArgb(16, 14, 34);
            syncLogBox.ForeColor = Color.FromArgb(190, 186, 235);
            syncLogBox.Font = Ui.MonoFont(9.5F);
            syncLogBox.Text = "[" + DateTime.Now.ToString("HH:mm:ss") + "] Wireless Sync integrated inside SkinClub GW Finder." + Environment.NewLine;
            Ui.DarkScrollBars(syncLogBox);
            logWrap.Controls.Add(syncLogBox);
            right.Controls.Add(logWrap, 0, 5);
        }

        public void RefreshState()
        {
            updatingPicker = true;
            try
            {
                profilePicker.Items.Clear();
                int selIdx = 0;
                for (int i = 0; i < service.Config.Profiles.Count; i++)
                {
                    SyncUserProfile p = service.Config.Profiles[i];
                    profilePicker.Items.Add(p.DisplayName + (p.IsPrimaryPc ? " [Main PC]" : " [User]"));
                    if (p.UserId == service.Config.ActiveUserId) selIdx = i;
                }
                if (profilePicker.Items.Count > 0) profilePicker.SelectedIndex = selIdx;
            }
            finally
            {
                updatingPicker = false;
            }

            SyncUserProfile active = service.ActiveProfile;
            userIdLabel.Text = "ID: " + active.UserId + " (click to copy)";
            AppData live = getLivePrimary != null ? getLivePrimary() : null;
            Tuple<int, int, int> st = service.GetProfileStats(active, live);
            statsLabel.Text = string.Format("{0}:  {1} giveaways  \u00b7  {2} quizzes  \u00b7  {3} joined", active.DisplayName, st.Item1, st.Item2, st.Item3);

            string lanIp = WirelessSyncService.LocalIpv4Addresses().FirstOrDefault() ?? "127.0.0.1";
            if (service.IsListening)
            {
                serverStatusLabel.Text = "Wi-Fi Server Online: http://" + lanIp + ":" + WirelessSyncService.DefaultPort;
                serverStatusLabel.ForeColor = Ui.Lime;
            }
            else
            {
                serverStatusLabel.Text = "Wi-Fi Server Offline" + (string.IsNullOrEmpty(service.LastListenError) ? "" : " (" + service.LastListenError + ")");
                serverStatusLabel.ForeColor = Ui.Gold;
            }
            lastSyncLabel.Text = "Last sync: " + service.LastSyncSummary;
            RefreshQr();
        }

        private void RefreshQr()
        {
            try
            {
                string payload = showingApkQr ? service.BuildApkDownloadUrl() : service.BuildQrPayloadJson();
                Image prev = qrPicture.Image;
                qrPicture.Image = QrEncoder.RenderBitmap(payload, 178, Color.FromArgb(18, 16, 38), Color.White);
                if (prev != null) prev.Dispose();

                string lanIp = WirelessSyncService.LocalIpv4Addresses().FirstOrDefault() ?? "127.0.0.1";
                if (showingApkQr)
                {
                    qrHintLabel.Text = "Phone Camera: Install Mobile v2.5.0\nSame package, preserves existing data";
                    urlLabel.Text = service.BuildApkDownloadUrl() + "\n(click to copy)";
                    qrModeBtn.Text = "Sync QR";
                }
                else
                {
                    qrHintLabel.Text = "Mobile: SYNC \u2192 Scan QR Code\n" + service.ActiveProfile.DisplayName + " (" + service.ActiveProfile.UserId + ")";
                    urlLabel.Text = "http://" + lanIp + ":" + WirelessSyncService.DefaultPort + "\n(click to copy LAN URL)";
                    qrModeBtn.Text = "Get App QR";
                }
            }
            catch (Exception ex)
            {
                AppendSyncLog("QR render error: " + ex.Message);
            }
        }

        private void PromptNewUser()
        {
            string name = AskInput("New Sync User", "Enter a display name for the isolated User ID:");
            if (!string.IsNullOrWhiteSpace(name)) service.CreateProfile(name);
        }

        private void PromptRenameUser()
        {
            string name = AskInput("Rename User", "Enter display name:", service.ActiveProfile.DisplayName);
            if (!string.IsNullOrWhiteSpace(name)) service.RenameActiveProfile(name);
        }

        private void PromptImportGiveawayList()
        {
            using (OpenFileDialog dlg = new OpenFileDialog())
            {
                dlg.Title = "Import Giveaway List";
                dlg.Filter = "Giveaway List (*.json)|*.json|All Files (*.*)|*.*";
                if (dlg.ShowDialog(this) != DialogResult.OK) return;
                try { service.ImportGiveawayList(dlg.FileName); }
                catch (Exception ex) { MessageBox.Show(this, ex.Message, "Import failed", MessageBoxButtons.OK, MessageBoxIcon.Warning); }
            }
        }

        private void PromptExportGiveawayList()
        {
            using (SaveFileDialog dlg = new SaveFileDialog())
            {
                dlg.Title = "Export Giveaway List";
                dlg.FileName = "giveaway-list.json";
                dlg.Filter = "Giveaway List (*.json)|*.json";
                if (dlg.ShowDialog(this) != DialogResult.OK) return;
                try
                {
                    AppData live = getLivePrimary != null ? getLivePrimary() : null;
                    service.ExportGiveawayList(dlg.FileName, live);
                }
                catch (Exception ex) { MessageBox.Show(this, ex.Message, "Export failed", MessageBoxButtons.OK, MessageBoxIcon.Warning); }
            }
        }

        private string AskInput(string title, string prompt, string initial = "")
        {
            using (ThemedForm f = new ThemedForm())
            {
                f.Text = title;
                f.ClientSize = new Size(360, 148);
                f.StartPosition = FormStartPosition.CenterParent;
                f.FormBorderStyle = FormBorderStyle.FixedDialog;
                f.MaximizeBox = false;
                f.MinimizeBox = false;
                f.BackColor = Ui.Surface;
                f.ForeColor = Ui.Text;

                Label lbl = new Label { Text = prompt, Location = new Point(16, 16), Size = new Size(328, 22), ForeColor = Ui.TextSoft };
                TextBox tb = new TextBox { Text = initial, Location = new Point(16, 46), Size = new Size(328, 26), BackColor = Ui.Surface2, ForeColor = Ui.Text, BorderStyle = BorderStyle.FixedSingle };
                UiButton ok = UiButton.Create("OK", UiButtonKind.Primary, 96);
                ok.Location = new Point(248, 92);
                ok.DialogResult = DialogResult.OK;
                f.Controls.AddRange(new Control[] { lbl, tb, ok });
                f.AcceptButton = ok;
                return f.ShowDialog(this) == DialogResult.OK ? tb.Text : null;
            }
        }

        private void AppendSyncLog(string line)
        {
            if (syncLogBox.TextLength > 24000) syncLogBox.Clear();
            syncLogBox.AppendText(line + Environment.NewLine);
        }
    }
}

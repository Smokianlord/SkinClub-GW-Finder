using System;
using System.Drawing;
using System.Windows.Forms;

namespace SkinClubGiveawayDesktop
{
    // Edits the options a user may want to change. The browser used for page details is chosen
    // automatically (Edge first), and new creators are found by Deep Search, so neither is set here.
    // History keeps every giveaway, so it has no size limit to set either.
    public class SettingsForm : ThemedForm
    {
        protected override bool HeroArt { get { return false; } }
        private readonly NumericUpDown refreshMinutes = MakeNumber(1, 1440);
        private readonly NumericUpDown deepSearchMinutes = MakeNumber(0, 1440);
        private readonly CheckBox notifications = new CheckBox();
        private readonly CheckBox latestOnly = new CheckBox();
        private readonly CheckBox startWithWindows = new CheckBox();
        private readonly TextField steamField = new TextField(false);

        public SettingsForm()
        {
            Text = "Settings";
            ClientSize = new Size(560, 428);
            StartPosition = FormStartPosition.CenterParent;
            Font = new Font("Segoe UI", 9F);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            MinimizeBox = false;
            ShowInTaskbar = false;
            Icon = Ui.AppIcon;

            AppSettings s = AppSettings.Current;

            Label title = new Label();
            title.Text = "SETTINGS";
            title.SetBounds(28, 22, 504, 34);
            title.Font = Ui.DisplayFont(17F);
            title.ForeColor = Ui.Text;
            title.BackColor = Color.Transparent;
            Controls.Add(title);

            Controls.Add(MakeLabel("RECHECK SAVED GIVEAWAYS EVERY (MINUTES)", 72));
            refreshMinutes.Value = s.RefreshMinutes;
            refreshMinutes.SetBounds(28, 94, 120, 28);
            Controls.Add(refreshMinutes);

            Controls.Add(MakeLabel("SEARCH FOR NEW GIVEAWAYS EVERY (MINUTES, 15 OR MORE, 0 = OFF)", 138));
            deepSearchMinutes.Value = s.AutoDeepSearchMinutes;
            deepSearchMinutes.SetBounds(28, 160, 120, 28);
            Controls.Add(deepSearchMinutes);

            notifications.Text = "Show a Windows notification when a new giveaway appears or one ends today";
            notifications.Checked = s.Notifications;
            notifications.AutoSize = true;
            notifications.Location = new Point(28, 206);
            notifications.ForeColor = Ui.Text;
            notifications.BackColor = Color.Transparent;
            Controls.Add(notifications);

            latestOnly.Text = "History shows only each creator's latest giveaway (older ones stay saved)";
            latestOnly.Checked = s.HistoryLatestOnly;
            latestOnly.AutoSize = true;
            latestOnly.Location = new Point(28, 230);
            latestOnly.ForeColor = Ui.Text;
            latestOnly.BackColor = Color.Transparent;
            Controls.Add(latestOnly);

            startWithWindows.Text = "Start with Windows, hidden in the tray, and keep checking in the background";
            startWithWindows.Checked = s.StartWithWindows;
            startWithWindows.AutoSize = true;
            startWithWindows.Location = new Point(28, 254);
            startWithWindows.ForeColor = Ui.Text;
            startWithWindows.BackColor = Color.Transparent;
            Controls.Add(startWithWindows);

            // Your Steam account, so ended giveaways' winners lists can be checked for your prizes.
            Controls.Add(MakeLabel("YOUR STEAM PROFILE LINK (BEST) OR STEAM NAME, FOR THE WON TAB", 294));
            steamField.SetBounds(28, 316, 504, 38);
            steamField.Placeholder = "Paste your steamcommunity.com profile link";
            steamField.Input.Text = s.SteamIdentity ?? "";
            Controls.Add(steamField);

            UiButton cancel = UiButton.Create("Cancel", UiButtonKind.Ghost, 96);
            cancel.Location = new Point(28 + 504 - 96 - 12 - 96, 376);
            cancel.DialogResult = DialogResult.Cancel;
            UiButton save = UiButton.Create("Save", UiButtonKind.Primary, 96);
            save.Location = new Point(28 + 504 - 96, 376);
            save.DialogResult = DialogResult.OK;
            Controls.Add(cancel);
            Controls.Add(save);
            AcceptButton = save;
            CancelButton = cancel;
        }

        // Applies and saves the dialog's values. Called only when the user pressed Save.
        public void Apply()
        {
            AppSettings s = AppSettings.Current;
            s.RefreshMinutes = (int)refreshMinutes.Value;
            s.AutoDeepSearchMinutes = (int)deepSearchMinutes.Value;
            s.Notifications = notifications.Checked;
            s.HistoryLatestOnly = latestOnly.Checked;
            s.StartWithWindows = startWithWindows.Checked;
            s.SteamIdentity = steamField.Input.Text;
            s.Save();
        }

        private static NumericUpDown MakeNumber(int min, int max)
        {
            NumericUpDown n = new NumericUpDown();
            n.Minimum = min;
            n.Maximum = max;
            n.BackColor = Ui.Surface2;
            n.ForeColor = Ui.Text;
            n.BorderStyle = BorderStyle.FixedSingle;
            return n;
        }

        private static Label MakeLabel(string text, int y)
        {
            return Ui.FieldLabel(text, y);
        }
    }
}

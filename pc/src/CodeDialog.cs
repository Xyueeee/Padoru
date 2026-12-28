using System.Drawing;
using System.Linq;
using System.Windows.Forms;

namespace Padoru
{
    /// <summary>
    /// Asks for the code on the phone. Typing it, unlike a Yes button, can't be done without looking at the phone, or by a
    /// key press that was meant for a game.
    /// </summary>
    sealed class CodeDialog : Form
    {
        public CodeDialog(string phone, string code)
        {
            Text = "Pair a phone";
            Font = new Font("Segoe UI", 11);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(380, 260);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = ShowInTaskbar = false;
            StartPosition = FormStartPosition.CenterParent;

            var question = new Label
            {
                Text = "\"" + phone + "\" wants to control games on this PC over Wi-Fi. To allow it, type the code it shows.",
                UseMnemonic = false,
                Bounds = new Rectangle(16, 12, 348, 112)
            };
            var input = new TextBox
            {
                AccessibleName = "Code",
                MaxLength = 7,
                TextAlign = HorizontalAlignment.Center,
                Font = new Font("Segoe UI", 16),
                Bounds = new Rectangle(110, 128, 160, 36)
            };
            var wrong = new Label { ForeColor = Color.Firebrick, TextAlign = ContentAlignment.MiddleCenter, Bounds = new Rectangle(16, 170, 348, 28) };
            var pair = new Button { Text = "Pair", Bounds = new Rectangle(168, 210, 92, 34) };
            var cancel = new Button { Text = "Cancel", DialogResult = DialogResult.Cancel, Bounds = new Rectangle(272, 210, 92, 34) };
            pair.Click += delegate
            {
                if (new string(input.Text.Where(char.IsDigit).ToArray()) == code) DialogResult = DialogResult.OK;
                else wrong.Text = "That isn't the code. Check the phone.";
                input.SelectAll();
                input.Focus();
            };
            input.TextChanged += delegate { wrong.Text = ""; };
            Controls.AddRange(new Control[] { question, input, wrong, pair, cancel });
            AcceptButton = pair;
            CancelButton = cancel;
        }
    }
}

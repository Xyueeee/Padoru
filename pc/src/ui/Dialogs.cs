using System.Linq;
using System.Windows;
using System.Windows.Controls;

namespace Padoru
{
    /// <summary>Asks the user in a small window, in front of the main one.</summary>
    sealed class Dialogs : IAsk
    {
        readonly Window owner;
        Window code; // The one that asks for a code, while it's open.
        bool isStopped;

        public Dialogs(Window owner)
        {
            this.owner = owner;
        }

        public void Tell(string text) { Accept(Open(text, "OK", false)).ShowDialog(); }

        public bool Confirm(string text, string yes) { return Accept(Open(text, yes, true)).ShowDialog() == true; }

        /// <summary>
        /// Typing the code, unlike a Yes button, can't be done without looking at the phone, or by a key press that was meant
        /// for a game.
        /// </summary>
        public bool? AskCode(string phone, string expected)
        {
            if (owner.WindowState == WindowState.Minimized) owner.WindowState = WindowState.Normal;
            owner.Activate();
            Window dialog = Open("\"" + phone + "\" wants to control games on this PC over Wi-Fi. To allow it, type the code it shows.", "Pair", true);
            dialog.Title = "Pair a phone";
            var input = dialog.Find<TextBox>("Code");
            var wrong = dialog.Find<TextBlock>("Wrong");
            dialog.Find<StackPanel>("CodePart").Show(true);
            dialog.Find<Button>("Yes").Click += (sender, e) =>
            {
                if (new string(input.Text.Where(char.IsDigit).ToArray()) == expected) return;
                e.Handled = true;
                wrong.Text = "That isn't the code. Check the phone.";
                input.SelectAll();
                input.Focus();
            };
            input.TextChanged += delegate { wrong.Text = ""; };
            input.Loaded += delegate { input.Focus(); };
            isStopped = false;
            code = dialog;
            bool isAllowed = Accept(dialog).ShowDialog() == true;
            code = null;
            return isStopped ? (bool?)null : isAllowed;
        }

        public void StopAskingCode()
        {
            if (code == null) return;
            isStopped = true;
            code.Close();
        }

        Window Open(string text, string yes, bool canCancel)
        {
            var dialog = (Window)Ui.Load("Dialog");
            Ui.MatchTitle(dialog);
            if (owner.IsVisible)
            {
                dialog.Owner = owner;
                dialog.WindowStartupLocation = owner.WindowState == WindowState.Minimized ? WindowStartupLocation.CenterScreen : WindowStartupLocation.CenterOwner;
            }
            dialog.Find<TextBlock>("Message").Text = text;
            var agree = dialog.Find<Button>("Yes");
            agree.Content = yes;
            agree.IsCancel = !canCancel;
            dialog.Find<Button>("No").Show(canCancel);
            dialog.ContentRendered += delegate { if (Focused(dialog) == null) agree.Focus(); };
            return dialog;
        }

        static object Focused(Window dialog) { return System.Windows.Input.FocusManager.GetFocusedElement(dialog); }

        /// <summary>Closes the window with a yes, unless something handled the click before.</summary>
        static Window Accept(Window dialog)
        {
            dialog.Find<Button>("Yes").Click += delegate { dialog.DialogResult = true; };
            return dialog;
        }
    }
}

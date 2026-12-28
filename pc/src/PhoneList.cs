using System;
using System.Collections.Generic;
using System.Drawing;
using System.Windows.Forms;

namespace Padoru
{
    /// <summary>The phones paired over Wi-Fi, each with a button to unpair it.</summary>
    sealed class PhoneList : TableLayoutPanel
    {
        /// <summary>Called with a phone's id.</summary>
        public event Action<string> Unpair;

        public PhoneList()
        {
            ColumnCount = 3;
            AutoScroll = true;
            // Always leaves room for the scroll bar, which would otherwise cover the buttons.
            Padding = new Padding(0, 0, SystemInformation.VerticalScrollBarWidth, 0);
            ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        }

        /// <param name="names">By phone id.</param>
        /// <param name="connected">The id of the phone in use, if any.</param>
        public void Fill(IEnumerable<KeyValuePair<string, string>> names, string connected)
        {
            SuspendLayout();
            while (Controls.Count > 0) Controls[0].Dispose();
            RowStyles.Clear();
            RowCount = 0;
            foreach (var phone in names)
            {
                string id = phone.Key;
                var unpair = new Button { Text = "Unpair", AccessibleName = "Unpair " + phone.Value, AutoSize = true, FlatStyle = FlatStyle.Flat };
                unpair.Click += delegate { if (Unpair != null) Unpair(id); };
                RowStyles.Add(new RowStyle(SizeType.AutoSize));
                Label name = Cell(phone.Value);
                name.AutoSize = false;
                name.AutoEllipsis = true; // Shows the rest when pointed at.
                name.Anchor |= AnchorStyles.Right;
                Controls.Add(name, 0, RowCount);
                name.Height = name.PreferredHeight; // Only right once it has the window's font.
                Controls.Add(Cell(id == connected ? "Connected" : "Not connected"), 1, RowCount);
                Controls.Add(unpair, 2, RowCount);
                RowCount++;
            }
            if (RowCount == 0)
            {
                Label none = Cell("None yet. To add one, open Padoru on the phone and pick this PC.");
                RowStyles.Add(new RowStyle(SizeType.AutoSize));
                Controls.Add(none, 0, RowCount++);
                SetColumnSpan(none, 3);
            }
            RowCount++; // An empty last row takes up the space that's left.
            ResumeLayout();
        }

        static Label Cell(string text)
        {
            return new Label { Text = text, UseMnemonic = false, AutoSize = true, Anchor = AnchorStyles.Left, Margin = new Padding(0, 6, 12, 6) };
        }
    }
}

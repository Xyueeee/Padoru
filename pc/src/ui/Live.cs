using System;
using System.Collections.Generic;
using System.Windows.Automation.Peers;
using System.Windows.Controls;

namespace Padoru
{
    /// <summary>
    /// Something that changes many times a second. Windows would tell other programs about every single change, on the window's own
    /// thread, which made it freeze. So screen readers get it as one thing, and what it shows when they ask. Public, as the layout
    /// files need that.
    /// </summary>
    public sealed class Live : ContentControl
    {
        /// <summary>Says in words what it shows now.</summary>
        public Func<string> Describe { get; set; }

        protected override AutomationPeer OnCreateAutomationPeer() { return new Peer(this); }

        sealed class Peer : FrameworkElementAutomationPeer
        {
            readonly Live owner;

            public Peer(Live owner) : base(owner) { this.owner = owner; }

            protected override List<AutomationPeer> GetChildrenCore() { return null; }

            protected override AutomationControlType GetAutomationControlTypeCore() { return AutomationControlType.Image; }

            protected override string GetHelpTextCore() { return owner.Describe == null ? "" : owner.Describe(); }
        }
    }
}

using System;
using System.IO;
using System.IO.Pipes;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    static class PhonePadTests
    {
        /// <summary>A pipe stands in for the phone.</summary>
        public static void Run(Action<string, object, object> check)
        {
            string name = "PadoruTest-" + Guid.NewGuid();
            using (var phone = new NamedPipeServerStream(name, PipeDirection.InOut, 1, PipeTransmissionMode.Byte, PipeOptions.Asynchronous))
            {
                SafeFileHandle handle = Devices.Open(@"\\.\pipe\" + name, Devices.ReadWrite, Devices.Overlapped);
                phone.WaitForConnection();
                string result = "didn't notice";
                try
                {
                    using (var pad = new PhonePad(handle, true))
                    {
                        pad.Read(50);
                        IAsyncResult asked = phone.BeginRead(new byte[2], 0, 2, null, null);
                        check("a phone isn't disturbed until it's picked", false, asked.AsyncWaitHandle.WaitOne(100));
                        pad.IsPicked = true;
                        pad.Read(50); // Asks for the phone's input.
                        check("and asked once it is", 2, phone.EndRead(asked));
                        phone.Disconnect();
                        Thread.Sleep(PhonePad.ClaimMs + 50); // Until it asks again.
                        pad.Read(50);
                    }
                }
                catch (Exception e)
                {
                    result = e is IOException ? "disconnected" : e.ToString();
                }
                check("a phone that leaves just disconnects", "disconnected", result);

                const string start = @"\\?\hid#{00001124-0000-1000-8000-00805f9b34fb}_vid&0001001d_pid&1200";
                check("both channels belong to one phone", BluetoothPhones.Phone(start + "&col01#a&158296de&1&0000#{x}"),
                    BluetoothPhones.Phone(start + "&Col02#a&158296de&1&0001#{x}"));
                check("another phone of the same model doesn't", false, BluetoothPhones.Phone(start + "&col01#a&158296de&1&0000#{x}")
                    == BluetoothPhones.Phone(start + "&col02#a&258296de&1&0001#{x}"));
            }
        }
    }
}

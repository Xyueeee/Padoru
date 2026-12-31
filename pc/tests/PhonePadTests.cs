using System;
using System.IO;
using System.IO.Pipes;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    static class PhonePadTests
    {
        /// <summary>Writing to a phone that left makes Windows call it back, which gets in the way once it calls by itself.</summary>
        static void SaysNothingToOneThatLeft(Action<string, object, object> check)
        {
            string name = "PadoruTest-" + Guid.NewGuid();
            using (var phone = new NamedPipeServerStream(name, PipeDirection.InOut, 1, PipeTransmissionMode.Byte, PipeOptions.Asynchronous))
            {
                SafeFileHandle handle = Devices.Open(@"\\.\pipe\" + name, Devices.ReadWrite, Devices.Overlapped);
                phone.WaitForConnection();
                bool isThere = false;
                var pad = new PhonePad(handle, true) { IsPicked = true, IsThere = () => isThere };
                var heard = new byte[2];
                IAsyncResult asked = phone.BeginRead(heard, 0, 2, null, null);
                pad.Read(50);
                pad.Message = 5;
                pad.Read(50);
                pad.Tell(6);
                check("a phone that left isn't asked or told anything", false, asked.AsyncWaitHandle.WaitOne(100));
                isThere = true;
                pad.Read(50);
                check("what it should hear waits until it's back", "2 5", phone.EndRead(asked) + " " + heard[1]);
                isThere = false;
                asked = phone.BeginRead(heard, 0, 2, null, null);
                pad.Dispose();
                check("closing says nothing to it either", 0, phone.EndRead(asked));
            }
        }

        /// <summary>While a phone leaves, Windows says for a moment longer that it's there.</summary>
        static void SpeaksRightAfterThePhone(Action<string, object, object> check)
        {
            string name = "PadoruTest-" + Guid.NewGuid();
            using (var phone = new NamedPipeServerStream(name, PipeDirection.InOut, 1, PipeTransmissionMode.Byte, PipeOptions.Asynchronous))
            {
                SafeFileHandle handle = Devices.Open(@"\\.\pipe\" + name, Devices.ReadWrite, Devices.Overlapped);
                phone.WaitForConnection();
                using (var pad = new PhonePad(handle, true) { IsPicked = true, MayClaim = false })
                {
                    var heard = new byte[2];
                    IAsyncResult told = phone.BeginRead(heard, 0, 2, null, null);
                    phone.BeginWrite(new byte[14], 0, 14, null, null);
                    pad.Read(500);
                    Thread.Sleep(60);
                    pad.Message = 5;
                    pad.Read(10);
                    check("a phone that may just be leaving isn't told anything", false, told.AsyncWaitHandle.WaitOne(50));
                    phone.BeginWrite(new byte[14], 0, 14, null, null);
                    pad.Read(500);
                    pad.Read(10);
                    check("it is right after it was heard", 5, told.AsyncWaitHandle.WaitOne(500) ? heard[1] : 0);
                    phone.EndRead(told);
                    told = phone.BeginRead(heard, 0, 2, null, null);
                    Thread.Sleep(300);
                    pad.Message = 6;
                    pad.Read(10);
                    check("and so is one that's connected but only answers", 6, told.AsyncWaitHandle.WaitOne(500) ? heard[1] : 0);
                    phone.EndRead(told);

                    told = phone.BeginRead(heard, 0, 2, null, null);
                    var goodbye = new byte[14];
                    goodbye[0] = 2;
                    goodbye[3] = 0x18;
                    phone.BeginWrite(goodbye, 0, 14, null, null);
                    pad.Read(500);
                    pad.Message = 7;
                    pad.Read(10);
                    pad.Tell(7);
                    check("one that said it leaves isn't, although it was just heard", false, told.AsyncWaitHandle.WaitOne(50));
                    check("it may still take that back", false, pad.HasLeft);
                    Thread.Sleep(450);
                    check("once it's quiet, it left", true, pad.HasLeft);
                    phone.BeginWrite(new byte[] { 2, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }, 0, 14, null, null);
                    pad.Read(500);
                    pad.Read(10);
                    check("it's back", false, pad.HasLeft);
                    check("until it's back", 7, told.AsyncWaitHandle.WaitOne(500) ? heard[1] : 0);
                    phone.EndRead(told);

                    // Its id has the same bit there: f122334455667788.
                    var identity = new byte[] { 2, 0, 0x80, 0xf1, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88, 0x5a, 0, 0 };
                    for (int i = 3; i < 11; i++) identity[11] ^= identity[i];
                    told = phone.BeginRead(heard, 0, 2, null, null);
                    phone.BeginWrite(identity, 0, 14, null, null);
                    check("a phone can say who it is", "f122334455667788", ModeSync.IdentityOf(pad.Read(500)));
                    pad.Tell(8);
                    check("which doesn't mean that it leaves", 8, told.AsyncWaitHandle.WaitOne(500) ? heard[1] : 0);
                    if (told.IsCompleted) phone.EndRead(told);
                }
            }
        }

        /// <summary>A pipe stands in for the phone.</summary>
        public static void Run(Action<string, object, object> check)
        {
            SaysNothingToOneThatLeft(check);
            SpeaksRightAfterThePhone(check);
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

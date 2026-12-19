using System.Runtime.InteropServices;
using System.Text;

namespace FluxShell.Desktop.Services;

/// <summary>Windows DPAPI (CurrentUser) protection. Secrets are never stored in plaintext.</summary>
internal static class SecretProtector
{
    [StructLayout(LayoutKind.Sequential)]
    struct DataBlob
    {
        public int cbData;
        public IntPtr pbData;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool CryptProtectData(ref DataBlob dataIn, string? description, IntPtr entropy, IntPtr reserved,
        IntPtr prompt, int flags, out DataBlob dataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern bool CryptUnprotectData(ref DataBlob dataIn, IntPtr description, IntPtr entropy, IntPtr reserved,
        IntPtr prompt, int flags, out DataBlob dataOut);

    [DllImport("kernel32.dll")]
    static extern IntPtr LocalFree(IntPtr memory);

    const int UiForbidden = 0x1;

    internal static string Protect(string plaintext)
    {
        if (string.IsNullOrEmpty(plaintext)) return "";
        byte[] bytes = Encoding.UTF8.GetBytes(plaintext);
        var input = new DataBlob { cbData = bytes.Length, pbData = Marshal.AllocHGlobal(bytes.Length) };
        try
        {
            Marshal.Copy(bytes, 0, input.pbData, bytes.Length);
            if (!CryptProtectData(ref input, "FluxShell", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UiForbidden, out var output))
                throw new InvalidOperationException("DPAPI protection failed / Ошибка защиты DPAPI: " + Marshal.GetLastWin32Error());
            try
            {
                byte[] encrypted = new byte[output.cbData];
                Marshal.Copy(output.pbData, encrypted, 0, encrypted.Length);
                return Convert.ToBase64String(encrypted);
            }
            finally { if (output.pbData != IntPtr.Zero) LocalFree(output.pbData); }
        }
        finally
        {
            Array.Clear(bytes);
            if (input.pbData != IntPtr.Zero) { for (int i = 0; i < input.cbData; i++) Marshal.WriteByte(input.pbData, i, 0); Marshal.FreeHGlobal(input.pbData); }
        }
    }

    internal static string Unprotect(string protectedBase64)
    {
        if (string.IsNullOrEmpty(protectedBase64)) return "";
        byte[] encrypted;
        try { encrypted = Convert.FromBase64String(protectedBase64); }
        catch (FormatException) { return ""; }
        var input = new DataBlob { cbData = encrypted.Length, pbData = Marshal.AllocHGlobal(encrypted.Length) };
        try
        {
            Marshal.Copy(encrypted, 0, input.pbData, encrypted.Length);
            if (!CryptUnprotectData(ref input, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UiForbidden, out var output))
                return "";
            try
            {
                byte[] plain = new byte[output.cbData];
                Marshal.Copy(output.pbData, plain, 0, plain.Length);
                try { return Encoding.UTF8.GetString(plain); }
                finally { Array.Clear(plain); }
            }
            finally { if (output.pbData != IntPtr.Zero) LocalFree(output.pbData); }
        }
        finally
        {
            if (input.pbData != IntPtr.Zero) { for (int i = 0; i < input.cbData; i++) Marshal.WriteByte(input.pbData, i, 0); Marshal.FreeHGlobal(input.pbData); }
        }
    }

    internal static string ProtectBytes(byte[] data)
    {
        var input = new DataBlob { cbData = data.Length, pbData = Marshal.AllocHGlobal(Math.Max(1, data.Length)) };
        try
        {
            if (data.Length > 0) Marshal.Copy(data, 0, input.pbData, data.Length);
            if (!CryptProtectData(ref input, "FluxShell", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UiForbidden, out var output))
                throw new InvalidOperationException("DPAPI protection failed: " + Marshal.GetLastWin32Error());
            try
            {
                byte[] encrypted = new byte[output.cbData];
                Marshal.Copy(output.pbData, encrypted, 0, encrypted.Length);
                return Convert.ToBase64String(encrypted);
            }
            finally { if (output.pbData != IntPtr.Zero) LocalFree(output.pbData); }
        }
        finally { Marshal.FreeHGlobal(input.pbData); }
    }

    internal static byte[] UnprotectBytes(string protectedBase64)
    {
        if (string.IsNullOrEmpty(protectedBase64)) return [];
        byte[] encrypted = Convert.FromBase64String(protectedBase64);
        var input = new DataBlob { cbData = encrypted.Length, pbData = Marshal.AllocHGlobal(encrypted.Length) };
        try
        {
            Marshal.Copy(encrypted, 0, input.pbData, encrypted.Length);
            if (!CryptUnprotectData(ref input, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, UiForbidden, out var output))
                throw new InvalidOperationException("DPAPI unprotection failed: " + Marshal.GetLastWin32Error());
            try
            {
                byte[] plain = new byte[output.cbData];
                Marshal.Copy(output.pbData, plain, 0, plain.Length);
                return plain;
            }
            finally { if (output.pbData != IntPtr.Zero) LocalFree(output.pbData); }
        }
        finally { Marshal.FreeHGlobal(input.pbData); }
    }
}

using System.Text;

namespace FluxShell.Desktop.Services;

/// <summary>Minimal QR Code encoder (byte mode, versions 1-6, ECC L) used for local pairing QR codes.</summary>
internal static class QrCode
{
    static readonly int[] DataCodewords = [0, 19, 34, 55, 80, 108, 136];
    static readonly int[] EccCodewords = [0, 7, 10, 15, 20, 26, 18];
    static readonly int[] Blocks = [0, 1, 1, 1, 1, 1, 2];
    static readonly int[] Alignment = [0, 0, 18, 22, 26, 30, 34];

    internal static bool[,] Encode(string text)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(text);
        int version = -1;
        for (int v = 1; v <= 6; v++)
        {
            int requiredBits = 4 + 8 + bytes.Length * 8;
            if (requiredBits <= DataCodewords[v] * 8) { version = v; break; }
        }
        if (version < 0) throw new ArgumentException("QR payload too large");
        var dataBits = new List<bool>();
        void Append(int value, int count) { for (int i = count - 1; i >= 0; i--) dataBits.Add(((value >> i) & 1) != 0); }
        Append(4, 4);
        Append(bytes.Length, 8);
        foreach (byte b in bytes) Append(b, 8);
        int capacityBits = DataCodewords[version] * 8;
        for (int i = 0; i < 4 && dataBits.Count < capacityBits; i++) dataBits.Add(false);
        while (dataBits.Count % 8 != 0) dataBits.Add(false);
        var data = new List<byte>();
        for (int i = 0; i < dataBits.Count; i += 8)
        {
            int val = 0;
            for (int j = 0; j < 8; j++) val = (val << 1) | (dataBits[i + j] ? 1 : 0);
            data.Add((byte)val);
        }
        byte[] pads = [0xEC, 0x11];
        int padIndex = 0;
        while (data.Count < DataCodewords[version]) data.Add(pads[padIndex++ % 2]);

        int blockCount = Blocks[version];
        int eccLen = EccCodewords[version];
        int rawCodewords = DataCodewords[version] + blockCount * eccLen;
        // version 6 has 2 blocks of 68 data codewords; versions 1-5 single block.
        var dataBlocks = new List<byte[]>();
        var eccBlocks = new List<byte[]>();
        int offset = 0;
        for (int b = 0; b < blockCount; b++)
        {
            int len = DataCodewords[version] / blockCount;
            // v6: 136 / 2 = 68 exactly. All supported multi-block versions divide evenly.
            var block = data.Skip(offset).Take(len).ToArray();
            offset += len;
            dataBlocks.Add(block);
            eccBlocks.Add(ReedSolomon(block, eccLen));
        }
        var codewords = new List<byte>(rawCodewords);
        int maxDataLen = dataBlocks.Max(b => b.Length);
        for (int i = 0; i < maxDataLen; i++)
            foreach (var block in dataBlocks) if (i < block.Length) codewords.Add(block[i]);
        for (int i = 0; i < eccLen; i++)
            foreach (var block in eccBlocks) codewords.Add(block[i]);

        int size = 17 + 4 * version;
        var modules = new bool[size, size];
        var isFunction = new bool[size, size];
        void Set(int row, int col, bool dark) { if (row >= 0 && row < size && col >= 0 && col < size) { modules[row, col] = dark; isFunction[row, col] = true; } }
        void DrawFinder(int row, int col)
        {
            for (int dy = -4; dy <= 4; dy++)
                for (int dx = -4; dx <= 4; dx++)
                {
                    int dist = Math.Max(Math.Abs(dx), Math.Abs(dy));
                    Set(row + dy, col + dx, dist != 2 && dist != 4);
                }
        }
        DrawFinder(3, 3);
        DrawFinder(3, size - 4);
        DrawFinder(size - 4, 3);
        for (int i = 8; i < size - 8; i++)
        {
            Set(6, i, i % 2 == 0);
            Set(i, 6, i % 2 == 0);
        }
        if (version >= 2)
        {
            int pos = Alignment[version];
            foreach (int cy in new[] { 6, size - 7 })
                foreach (int cx in new[] { 6, size - 7 })
                {
                    if ((cy == 6 && cx == 6) || (cy == 6 && cx == size - 7) || (cy == size - 7 && cx == 6)) continue;
                    for (int dy = -2; dy <= 2; dy++)
                        for (int dx = -2; dx <= 2; dx++)
                            Set(pos + dy, pos + dx, Math.Max(Math.Abs(dx), Math.Abs(dy)) != 1);
                }
        }
        // Reserve format information modules.
        for (int i = 0; i <= 8; i++) { Set(8, i, false); Set(i, 8, false); }
        for (int i = 0; i < 8; i++) Set(size - 1 - i, 8, false);
        for (int i = 8; i < 15; i++) Set(8, size - 15 + i, false);
        Set(size - 8, 8, true);

        var bits = new List<bool>(codewords.Count * 8);
        foreach (byte cw in codewords) for (int i = 7; i >= 0; i--) bits.Add(((cw >> i) & 1) != 0);
        int bitIndex = 0;
        for (int right = size - 1; right >= 1; right -= 2)
        {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++)
            {
                for (int j = 0; j < 2; j++)
                {
                    int x = right - j;
                    bool upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (isFunction[y, x]) continue;
                    bool bit = bitIndex < bits.Count && bits[bitIndex++];
                    bool mask = (x + y) % 2 == 0; // mask pattern 0
                    modules[y, x] = bit ^ mask;
                }
            }
        }
        // Format info for ECC level L (format bits 01) and mask 0.
        int dataFormat = 0b01;
        int rem = dataFormat;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >> 9) * 0x537);
        int format = ((dataFormat << 10) | rem) ^ 0x5412;
        bool FormatBit(int i) => ((format >> i) & 1) != 0;
        for (int i = 0; i <= 5; i++) modules[i, 8] = FormatBit(i);
        modules[7, 8] = FormatBit(6);
        modules[8, 8] = FormatBit(7);
        modules[8, 7] = FormatBit(8);
        for (int i = 9; i < 15; i++) modules[8, 14 - i] = FormatBit(i);
        for (int i = 0; i < 8; i++) modules[8, size - 1 - i] = FormatBit(i);
        for (int i = 8; i < 15; i++) modules[size - 15 + i, 8] = FormatBit(i);
        return modules;
    }

    static byte[] ReedSolomon(byte[] data, int degree)
    {
        // Generator polynomial coefficients (monic, without leading term).
        byte[] gen = new byte[degree];
        gen[degree - 1] = 1;
        byte root = 1;
        for (int i = 0; i < degree; i++)
        {
            for (int j = 0; j < degree; j++)
            {
                gen[j] = GfMul(gen[j], root);
                if (j + 1 < degree) gen[j] ^= gen[j + 1];
            }
            root = GfMul(root, 2);
        }
        byte[] ecc = new byte[degree];
        foreach (byte b in data)
        {
            byte factor = (byte)(b ^ ecc[0]);
            Array.Copy(ecc, 1, ecc, 0, degree - 1);
            ecc[degree - 1] = 0;
            for (int i = 0; i < degree; i++) ecc[i] ^= GfMul(gen[i], factor);
        }
        return ecc;
    }

    static byte GfMul(byte a, byte b)
    {
        int result = 0;
        for (int i = 0; i < 8; i++)
        {
            if ((b & 1) != 0) result ^= a;
            bool high = (a & 0x80) != 0;
            a <<= 1;
            if (high) a ^= 0x1D;
            b >>= 1;
        }
        return (byte)result;
    }
}

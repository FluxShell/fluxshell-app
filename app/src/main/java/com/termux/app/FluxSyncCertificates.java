package com.termux.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Builds the minimal self-signed ECDSA P-256 certificate used by the FluxShell sync TLS server. */
final class FluxSyncCertificates {
    private FluxSyncCertificates() {}

    static byte[] der(int tag, byte[]... parts) {
        int length = 0;
        for (byte[] p : parts) length += p.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(length + 4);
        out.write(tag);
        writeLength(out, length);
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) out.write(length);
        else if (length < 0x100) { out.write(0x81); out.write(length); }
        else if (length < 0x10000) { out.write(0x82); out.write(length >>> 8); out.write(length & 0xFF); }
        else { out.write(0x83); out.write(length >>> 16); out.write((length >>> 8) & 0xFF); out.write(length & 0xFF); }
    }

    static byte[] integer(BigInteger value) {
        return der(0x02, value.toByteArray());
    }

    static byte[] integerBytes(byte[] raw) {
        int start = 0;
        while (start < raw.length - 1 && raw[start] == 0) start++;
        boolean zero = (raw[start] & 0x80) != 0;
        byte[] out = new byte[raw.length - start + (zero ? 1 : 0)];
        System.arraycopy(raw, start, out, zero ? 1 : 0, raw.length - start);
        return der(0x02, out);
    }

    static byte[] oid(String dotted) {
        String[] parts = dotted.split("\\.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int first = Integer.parseInt(parts[0]);
        int second = Integer.parseInt(parts[1]);
        out.write(first * 40 + second);
        for (int i = 2; i < parts.length; i++) {
            BigInteger value = new BigInteger(parts[i]);
            if (value.signum() == 0) { out.write(0); continue; }
            byte[] rev = new byte[8];
            int count = 0;
            while (value.signum() > 0) {
                rev[count++] = (byte) (value.intValue() & 0x7F);
                value = value.shiftRight(7);
            }
            for (int j = count - 1; j >= 0; j--) {
                int b = rev[j] & 0x7F;
                if (j != 0) b |= 0x80;
                out.write(b);
            }
        }
        return der(0x06, out.toByteArray());
    }

    static byte[] utf8(String value) { return der(0x0C, value.getBytes(StandardCharsets.UTF_8)); }

    static byte[] utcTime(Date date) {
        SimpleDateFormat format = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return der(0x17, format.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    static byte[] bitString(byte[] content, int unusedBits) {
        byte[] combined = new byte[content.length + 1];
        combined[0] = (byte) unusedBits;
        System.arraycopy(content, 0, combined, 1, content.length);
        return der(0x03, combined);
    }

    static byte[] octetString(byte[] content) { return der(0x04, content); }

    static byte[] name() {
        byte[] cn = der(0x30, oid("2.5.4.3"), utf8("FluxShell Sync"));
        byte[] set = der(0x31, cn);
        return der(0x30, set);
    }

    static byte[] algorithmIdentifier() {
        return der(0x30, oid("1.2.840.10045.4.3.2"));
    }

    static byte[] extension(String oid, boolean critical, byte[] value) {
        if (critical) return der(0x30, oid(oid), der(0x01, new byte[]{ (byte) 0xFF }), octetString(value));
        return der(0x30, oid(oid), octetString(value));
    }

    static byte[] createCertificateDer(PublicKey publicKey, PrivateKey privateKey) {
        try {
            byte[] spki = publicKey.getEncoded();
            if (spki == null || spki.length == 0) throw new IllegalArgumentException("Public key unavailable");
            byte[] serialBytes = new byte[16];
            new SecureRandom().nextBytes(serialBytes);
            serialBytes[0] = (byte) ((serialBytes[0] & 0x7F) | 1);
            byte[] serial = integerBytes(serialBytes);
            byte[] alg = algorithmIdentifier();
            byte[] issuer = name();
            Date notBefore = new Date(System.currentTimeMillis() - 24L * 60 * 60 * 1000);
            Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            calendar.setTime(new Date());
            calendar.add(Calendar.YEAR, 2);
            Date notAfter = calendar.getTime();
            byte[] validity = der(0x30, utcTime(notBefore), utcTime(notAfter));

            byte[] basicConstraints = extension("2.5.29.19", true, der(0x30));
            byte[] keyUsage = extension("2.5.29.15", true, bitString(new byte[]{ (byte) 0x80 }, 7));
            byte[] eku = extension("2.5.29.37", false, der(0x30, oid("1.3.6.1.5.5.7.3.1"), oid("1.3.6.1.5.5.7.3.2")));
            byte[] extensions = der(0xA3, der(0x30, basicConstraints, keyUsage, eku));

            byte[] tbs = der(0x30,
                der(0xA0, integer(BigInteger.valueOf(2))),
                serial,
                alg,
                issuer,
                validity,
                issuer,
                spki,
                extensions);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(privateKey);
            signer.update(tbs);
            byte[] signature = signer.sign();
            return der(0x30, tbs, alg, bitString(signature, 0));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot build sync certificate", e);
        }
    }

    static X509Certificate create(PublicKey publicKey, PrivateKey privateKey) {
        return parse(createCertificateDer(publicKey, privateKey));
    }

    static X509Certificate parse(byte[] der) {
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(der));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid certificate", e);
        }
    }
}

package com.termux.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

final class FluxSyncCrypto {
    private FluxSyncCrypto() {}

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final char[] B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64_INV = new int[128];
    static {
        for (int i = 0; i < B64_INV.length; i++) B64_INV[i] = -1;
        for (int i = 0; i < B64.length; i++) B64_INV[B64[i]] = i;
        B64_INV['='] = -2;
    }

    static String base64(byte[] data) {
        if (data == null) return "";
        StringBuilder out = new StringBuilder(((data.length + 2) / 3) * 4);
        for (int i = 0; i < data.length; i += 3) {
            int a = data[i] & 0xFF;
            int b = i + 1 < data.length ? data[i + 1] & 0xFF : 0;
            int c = i + 2 < data.length ? data[i + 2] & 0xFF : 0;
            out.append(B64[a >>> 2]);
            out.append(B64[((a & 3) << 4) | (b >>> 4)]);
            out.append(i + 1 < data.length ? B64[((b & 15) << 2) | (c >>> 6)] : '=');
            out.append(i + 2 < data.length ? B64[c & 63] : '=');
        }
        return out.toString();
    }

    static byte[] unbase64(String text) {
        if (text == null) throw new IllegalArgumentException("Missing base64");
        String value = text.trim();
        if ((value.length() & 3) != 0) throw new IllegalArgumentException("Invalid base64 length");
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length() * 3 / 4);
        for (int i = 0; i < value.length(); i += 4) {
            int a = decodeChar(value.charAt(i));
            int b = decodeChar(value.charAt(i + 1));
            int c = decodeChar(value.charAt(i + 2));
            int d = decodeChar(value.charAt(i + 3));
            if (a < 0 || b < 0 || c == -1 || d == -1) throw new IllegalArgumentException("Invalid base64");
            if (c == -2 && d != -2) throw new IllegalArgumentException("Invalid base64 padding");
            if ((c == -2 || d == -2) && i + 4 != value.length()) throw new IllegalArgumentException("Invalid base64 padding");
            out.write((a << 2) | (b >>> 4));
            if (c >= 0) {
                out.write(((b & 15) << 4) | (c >>> 2));
                if (d >= 0) out.write(((c & 3) << 6) | d);
            }
        }
        return out.toByteArray();
    }

    private static int decodeChar(char c) {
        return c < 128 ? B64_INV[c] : -1;
    }

    static String hex(byte[] data) {
        StringBuilder out = new StringBuilder(data.length * 2);
        for (byte b : data) out.append(HEX[(b >>> 4) & 15]).append(HEX[b & 15]);
        return out.toString();
    }

    static byte[] unhex(String text) {
        if (text == null || (text.length() & 1) != 0) throw new IllegalArgumentException("Invalid hex");
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(text.charAt(i * 2), 16);
            int lo = Character.digit(text.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex");
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    static byte[] sha256(byte[] data) {
        try { return MessageDigest.getInstance("SHA-256").digest(data); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    static String sha256Hex(byte[] data) { return hex(sha256(data)); }

    static String shortFingerprint(String publicKeyBase64) {
        byte[] spki = unbase64(publicKeyBase64);
        byte[] hash = sha256(spki);
        return hex(java.util.Arrays.copyOf(hash, 8));
    }

    static String pairCanonical(String code, String deviceId, String publicKey, String nonce) {
        return "fluxshell-pair-v1\n" + code + "\n" + deviceId + "\n" + publicKey + "\n" + nonce;
    }

    static String pairAckCanonical(String code, String clientDeviceId, String serverDeviceId, String serverPublicKey, String nonce) {
        return "fluxshell-pair-ack-v1\n" + code + "\n" + clientDeviceId + "\n" + serverDeviceId + "\n" + serverPublicKey + "\n" + nonce;
    }

    static String syncCanonical(String deviceId, String nonce, long timestamp, String payloadHash) {
        return "fluxshell-sync-v1\n" + deviceId + "\n" + nonce + "\n" + timestamp + "\n" + payloadHash;
    }

    static String syncResponseCanonical(String serverDeviceId, String clientDeviceId, String nonce, long timestamp, String payloadHash) {
        return "fluxshell-sync-response-v1\n" + serverDeviceId + "\n" + clientDeviceId + "\n" + nonce + "\n" + timestamp + "\n" + payloadHash;
    }

    static String payloadHash(FluxSyncPayload payload) {
        return sha256Hex(FluxSyncJson.serializePayload(payload).getBytes(StandardCharsets.UTF_8));
    }

    static String payloadHashFromJson(String payloadJson) {
        return sha256Hex(payloadJson.getBytes(StandardCharsets.UTF_8));
    }

    static String randomNonce() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return hex(bytes);
    }

    static String signBase64(FluxSyncIdentity identity, String canonical) throws Exception {
        return base64(deriveP1363(identity.signDer(canonical.getBytes(StandardCharsets.UTF_8)), 32));
    }

    static boolean verify(String publicKeyBase64, String canonical, String signatureBase64) {
        try {
            byte[] spki = unbase64(publicKeyBase64);
            byte[] signature = unbase64(signatureBase64);
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
            byte[] der;
            if (signature.length == 64) der = p1363ToDer(signature);
            else if (signature.length > 0 && signature[0] == 0x30) der = signature;
            else return false;
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(der);
        } catch (Exception e) {
            return false;
        }
    }

    static byte[] deriveP1363(byte[] signature, int fieldSize) {
        if (signature == null) throw new IllegalArgumentException("Missing signature");
        if (signature.length == fieldSize * 2) return signature.clone();
        try {
            int[] pos = {0};
            if (signature.length < 2 || (signature[0] & 0xFF) != 0x30) throw new IllegalArgumentException("Invalid DER signature");
            pos[0] = 1;
            int seqLen = readDerLength(signature, pos);
            if (seqLen < 0 || pos[0] + seqLen > signature.length) throw new IllegalArgumentException("Invalid DER signature");
            byte[] r = readDerInteger(signature, pos);
            byte[] s = readDerInteger(signature, pos);
            byte[] out = new byte[fieldSize * 2];
            if (r.length > fieldSize || s.length > fieldSize) throw new IllegalArgumentException("Invalid signature size");
            System.arraycopy(r, 0, out, fieldSize - r.length, r.length);
            System.arraycopy(s, 0, out, fieldSize * 2 - s.length, s.length);
            return out;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid DER signature", e);
        }
    }

    private static int readDerLength(byte[] data, int[] pos) {
        if (pos[0] >= data.length) throw new IllegalArgumentException("Invalid DER length");
        int first = data[pos[0]++] & 0xFF;
        if (first < 0x80) return first;
        int count = first & 0x7F;
        if (count == 0 || count > 2 || pos[0] + count > data.length) throw new IllegalArgumentException("Invalid DER length");
        int length = 0;
        for (int i = 0; i < count; i++) length = (length << 8) | (data[pos[0]++] & 0xFF);
        return length;
    }

    private static byte[] readDerInteger(byte[] data, int[] pos) {
        if (pos[0] >= data.length || (data[pos[0]++] & 0xFF) != 0x02) throw new IllegalArgumentException("Invalid DER integer");
        int len = readDerLength(data, pos);
        if (len <= 0 || pos[0] + len > data.length) throw new IllegalArgumentException("Invalid DER integer");
        int start = pos[0];
        pos[0] += len;
        if ((data[start] & 0x80) != 0) throw new IllegalArgumentException("Negative DER integer");
        while (len > 1 && data[start] == 0) { start++; len--; }
        byte[] out = new byte[len];
        System.arraycopy(data, start, out, 0, len);
        return out;
    }

    static byte[] p1363ToDer(byte[] raw) {
        if (raw == null || (raw.length & 1) != 0) throw new IllegalArgumentException("Invalid P1363 signature");
        int half = raw.length / 2;
        byte[] r = unsignedInteger(raw, 0, half);
        byte[] s = unsignedInteger(raw, half, half);
        int bodyLen = 2 + r.length + 2 + s.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(bodyLen + 4);
        out.write(0x30);
        if (bodyLen < 0x80) out.write(bodyLen);
        else { out.write(0x81); out.write(bodyLen); }
        out.write(0x02); out.write(r.length); out.write(r, 0, r.length);
        out.write(0x02); out.write(s.length); out.write(s, 0, s.length);
        return out.toByteArray();
    }

    private static byte[] unsignedInteger(byte[] raw, int offset, int length) {
        int start = offset;
        int end = offset + length;
        while (start < end - 1 && raw[start] == 0) start++;
        boolean needsZero = (raw[start] & 0x80) != 0;
        byte[] out = new byte[(end - start) + (needsZero ? 1 : 0)];
        if (needsZero) System.arraycopy(raw, start, out, 1, end - start);
        else System.arraycopy(raw, start, out, 0, end - start);
        return out;
    }

    static String publicKeyFromCertificate(java.security.cert.X509Certificate cert) {
        if (cert == null || cert.getPublicKey() == null) return "";
        return base64(cert.getPublicKey().getEncoded());
    }

    static final class PairingQr {
        private PairingQr() {}
        static String build(String host, int port, String code, String fingerprint) {
            return "fluxshell://pair?h=" + escapeUri(host) + "&p=" + port + "&c=" + escapeUri(code) + "&f=" + escapeUri(fingerprint);
        }
        static Parsed parse(String text) {
            if (text == null) return null;
            String value = text.trim();
            int scheme = value.indexOf("://");
            if (scheme <= 0 || !value.substring(0, scheme).equalsIgnoreCase("fluxshell")) return null;
            String rest = value.substring(scheme + 3);
            int query = rest.indexOf('?');
            if (query <= 0 || !rest.substring(0, query).equalsIgnoreCase("pair")) return null;
            String queryText = rest.substring(query + 1);
            java.util.Map<String, String> params = new java.util.HashMap<>();
            for (String pair : queryText.split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                params.put(unescapeUri(pair.substring(0, eq)).toLowerCase(Locale.ROOT), unescapeUri(pair.substring(eq + 1)));
            }
            String host = params.containsKey("h") ? params.get("h") : "";
            String code = params.containsKey("c") ? params.get("c") : "";
            String fingerprint = params.containsKey("f") ? params.get("f").toUpperCase(Locale.ROOT) : "";
            int port;
            try { port = Integer.parseInt(params.containsKey("p") ? params.get("p") : ""); }
            catch (Exception e) { return null; }
            if (host.isEmpty() || port < 1 || port > 65535 || code.isEmpty()) return null;
            if (!fingerprint.isEmpty() && !fingerprint.matches("[0-9A-F]{16}")) return null;
            return new Parsed(host, port, code, fingerprint);
        }
        static final class Parsed {
            final String host, code, fingerprint;
            final int port;
            Parsed(String host, int port, String code, String fingerprint) {
                this.host = host; this.port = port; this.code = code; this.fingerprint = fingerprint;
            }
        }
        static String escapeUri(String value) {
            if (value == null) return "";
            StringBuilder out = new StringBuilder();
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            for (byte b : bytes) {
                int c = b & 0xFF;
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
                    out.append((char) c);
                } else {
                    out.append('%').append(HEX[(c >>> 4) & 15]).append(HEX[c & 15]);
                }
            }
            return out.toString();
        }
        static String unescapeUri(String value) {
            if (value == null) return "";
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '%' && i + 2 < value.length()) {
                    int hi = Character.digit(value.charAt(i + 1), 16);
                    int lo = Character.digit(value.charAt(i + 2), 16);
                    if (hi >= 0 && lo >= 0) {
                        bytes.write((hi << 4) | lo);
                        i += 2;
                        continue;
                    }
                }
                if (bytes.size() > 0) {
                    out.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    bytes.reset();
                }
                out.append(c);
            }
            if (bytes.size() > 0) out.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            return out.toString();
        }
    }
}

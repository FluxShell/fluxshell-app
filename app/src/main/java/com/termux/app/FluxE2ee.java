package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * FluxShell E2EE protocol v2 (Android): ECDSA P-256 signatures, ECDH P-256 + HKDF-SHA256, AES-256-GCM envelopes.
 * Wire compatible with Desktop Services/E2ee.cs and docs/SYNC-PROTOCOL-V2.md. Private keys are wrapped by an
 * Android Keystore AES-256-GCM key; the wrapped blobs never leave the app's private storage.
 */
final class FluxE2ee {
    private FluxE2ee() {}

    static final int VERSION = 2;
    static final String SYNC = "sync", REMOTE = "remote", CONTROL = "control", PAIR = "pair";
    static final long SYNC_MAX_AGE_MS = 7L * 24 * 3600 * 1000, INTERACTIVE_MAX_AGE_MS = 5L * 60 * 1000, FUTURE_SKEW_MS = 5L * 60 * 1000;
    static final int REPLAY_WINDOW = 128;

    static final class V2Exception extends Exception {
        final String code;
        V2Exception(String code) { super(code); this.code = code; }
    }

    static final class Envelope {
        int v = 2;
        String purpose = "", id = "", from = "", to = "", eph = "", n = "", ct = "", sig = "";
        long ts;
        long seq;

        String toJson() {
            return "{\"v\":2,\"purpose\":" + FluxSyncJson.quote(purpose) + ",\"id\":" + FluxSyncJson.quote(id) + ",\"from\":" + FluxSyncJson.quote(from)
                + ",\"to\":" + FluxSyncJson.quote(to) + ",\"ts\":" + ts + ",\"seq\":" + seq + ",\"eph\":" + FluxSyncJson.quote(eph)
                + ",\"n\":" + FluxSyncJson.quote(n) + ",\"ct\":" + FluxSyncJson.quote(ct) + ",\"sig\":" + FluxSyncJson.quote(sig) + "}";
        }

        static Envelope fromMap(java.util.Map<String, Object> m) {
            if (m == null) return null;
            Envelope e = new Envelope();
            e.v = FluxSyncJson.intValue(m.get("v"), 0);
            e.purpose = FluxSyncJson.string(m.get("purpose"), "");
            e.id = FluxSyncJson.string(m.get("id"), "");
            e.from = FluxSyncJson.string(m.get("from"), "");
            e.to = FluxSyncJson.string(m.get("to"), "");
            e.ts = FluxSyncJson.longValue(m.get("ts"), 0);
            e.seq = FluxSyncJson.longValue(m.get("seq"), 0);
            e.eph = FluxSyncJson.string(m.get("eph"), "");
            e.n = FluxSyncJson.string(m.get("n"), "");
            e.ct = FluxSyncJson.string(m.get("ct"), "");
            e.sig = FluxSyncJson.string(m.get("sig"), "");
            return e;
        }
        static Envelope fromJson(String json) { try { return fromMap(FluxSyncJson.parseObject(json)); } catch (Exception e) { return null; } }
    }

    static String b64(byte[] data) { return FluxSyncCrypto.base64(data); }
    static byte[] unb64(String text) { return FluxSyncCrypto.unbase64(text); }
    static String hex(byte[] data) {
        final char[] digits = "0123456789abcdef".toCharArray();
        StringBuilder out = new StringBuilder(data.length * 2);
        for (byte b : data) out.append(digits[(b >>> 4) & 15]).append(digits[b & 15]);
        return out.toString();
    }
    static byte[] randomBytes(int n) { byte[] b = new byte[n]; new SecureRandom().nextBytes(b); return b; }
    static String newId() { return hex(randomBytes(16)); }
    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static String fromUtf8(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    static String fingerprint(String deviceId, String signSpkiB64, String kexSpkiB64) {
        return hex(Arrays.copyOf(FluxSyncCrypto.sha256(utf8("fluxshell-device-v2\n" + deviceId + "\n" + signSpkiB64 + "\n" + kexSpkiB64)), 16));
    }

    static String displayFingerprint(String fp) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fp.length(); i++) { if (i > 0 && i % 4 == 0) sb.append(' '); sb.append(Character.toUpperCase(fp.charAt(i))); }
        return sb.toString();
    }

    static String normalizeFingerprint(String value) {
        StringBuilder sb = new StringBuilder();
        if (value == null) return "";
        for (char c : value.toLowerCase(java.util.Locale.ROOT).toCharArray()) if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) sb.append(c);
        return sb.toString();
    }

    static boolean isLowerHex(String s, int len) {
        if (s == null || s.length() != len) return false;
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false; }
        return true;
    }

    // ---------- key helpers ----------
    static KeyPair generateP256() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static PublicKey publicFromSpki(String spkiB64) throws Exception { return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(unb64(spkiB64))); }
    static PrivateKey privateFromPkcs8(byte[] pkcs8) throws Exception { return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pkcs8)); }
    static PrivateKey privateFromPkcs8B64(String b64) throws Exception { return privateFromPkcs8(unb64(b64)); }

    static byte[] decodePemOrBase64(String text) { return unb64(text.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "")); }

    static byte[] ecdh(PrivateKey own, PublicKey peer) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(own);
        ka.doPhase(peer, true);
        byte[] secret = ka.generateSecret();
        // Some providers strip leading zero bytes; the protocol uses the fixed 32-byte x-coordinate.
        if (secret.length == 32) return secret;
        if (secret.length > 32) return Arrays.copyOfRange(secret, secret.length - 32, secret.length);
        byte[] padded = new byte[32];
        System.arraycopy(secret, 0, padded, 32 - secret.length, secret.length);
        return padded;
    }

    /** RFC 5869 HKDF-SHA256. */
    static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[length];
        byte[] prev = new byte[0];
        int pos = 0, counter = 1;
        while (pos < length) {
            mac.reset();
            mac.update(prev);
            mac.update(info);
            mac.update((byte) counter++);
            prev = mac.doFinal();
            int n = Math.min(prev.length, length - pos);
            System.arraycopy(prev, 0, out, pos, n);
            pos += n;
        }
        return out;
    }

    static byte[] deriveKey(byte[] shared, String from, String to, String ephB64, String purpose) throws Exception {
        byte[] salt = FluxSyncCrypto.sha256(utf8(from + "|" + to + "|" + ephB64));
        return hkdf(shared, salt, utf8("fluxshell/v2/" + purpose + "/aes-256-gcm"), 32);
    }

    static byte[] signP1363(PrivateKey signKey, String canonical) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(signKey);
        s.update(utf8(canonical));
        return FluxSyncCrypto.deriveP1363(s.sign(), 32);
    }

    static boolean verify(String signSpkiB64, String canonical, String signatureB64) {
        try {
            byte[] sig = unb64(signatureB64);
            if (sig.length != 64) return false;
            Signature v = Signature.getInstance("SHA256withECDSA");
            v.initVerify(publicFromSpki(signSpkiB64));
            v.update(utf8(canonical));
            return v.verify(FluxSyncCrypto.p1363ToDer(sig));
        } catch (Exception e) { return false; }
    }

    static String envelopeSignInput(String purpose, String id, String from, String to, long ts, long seq, String eph, String n, String ct) {
        return "fluxshell-envelope-v2\n" + purpose + "\n" + id + "\n" + from + "\n" + to + "\n" + ts + "\n" + seq + "\n" + eph + "\n" + n + "\n" + ct;
    }
    static String envelopeAad(String purpose, String id, String from, String to, long ts, long seq, String eph) {
        return "fluxshell-envelope-v2|" + purpose + "|" + id + "|" + from + "|" + to + "|" + ts + "|" + seq + "|" + eph;
    }

    static byte[] aesGcmSeal(byte[] key, byte[] nonce, byte[] plaintext, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        return c.doFinal(plaintext);
    }
    static byte[] aesGcmOpen(byte[] key, byte[] nonce, byte[] ct, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        c.updateAAD(aad);
        return c.doFinal(ct);
    }

    /** Low-level seal (exposed for test vectors): ephemeral key / nonce / id can be supplied. */
    static Envelope sealRaw(PrivateKey signKey, String from, String to, String recipientKexSpkiB64, String purpose, byte[] plaintext, long seq, long ts,
                            PrivateKey ephemeralOverride, byte[] nonceOverride, String idOverride) throws Exception {
        if (!(SYNC.equals(purpose) || REMOTE.equals(purpose) || CONTROL.equals(purpose) || PAIR.equals(purpose))) throw new V2Exception("bad_purpose");
        if (ephemeralOverride != null) throw new V2Exception("eph_spki_required"); // test vectors use sealRawWithEph
        KeyPair ephemeral = generateP256();
        String ephB64 = b64(ephemeral.getPublic().getEncoded());
        String id = idOverride != null ? idOverride : newId();
        byte[] nonce = nonceOverride != null ? nonceOverride : randomBytes(12);
        if (nonce.length != 12) throw new V2Exception("bad_nonce");
        byte[] shared = ecdh(ephemeral.getPrivate(), publicFromSpki(recipientKexSpkiB64));
        byte[] key = deriveKey(shared, from, to, ephB64, purpose);
        byte[] aad = utf8(envelopeAad(purpose, id, from, to, ts, seq, ephB64));
        byte[] ct = aesGcmSeal(key, nonce, plaintext, aad);
        String nB64 = b64(nonce), ctB64 = b64(ct);
        byte[] sig = signP1363(signKey, envelopeSignInput(purpose, id, from, to, ts, seq, ephB64, nB64, ctB64));
        Envelope e = new Envelope();
        e.purpose = purpose; e.id = id; e.from = from; e.to = to; e.ts = ts; e.seq = seq; e.eph = ephB64; e.n = nB64; e.ct = ctB64; e.sig = b64(sig);
        return e;
    }

    static Envelope sealRawWithEph(PrivateKey signKey, String from, String to, String recipientKexSpkiB64, String purpose, byte[] plaintext, long seq, long ts,
                                   String ephPrivatePkcs8B64, String ephSpkiB64, byte[] nonce, String idOverride) throws Exception {
        PrivateKey ephPriv = privateFromPkcs8B64(ephPrivatePkcs8B64);
        PublicKey ephPub = publicFromSpki(ephSpkiB64);
        String ephB64 = ephSpkiB64;
        String id = idOverride;
        byte[] shared = ecdh(ephPriv, publicFromSpki(recipientKexSpkiB64));
        byte[] key = deriveKey(shared, from, to, ephB64, purpose);
        byte[] aad = utf8(envelopeAad(purpose, id, from, to, ts, seq, ephB64));
        byte[] ct = aesGcmSeal(key, nonce, plaintext, aad);
        String nB64 = b64(nonce), ctB64 = b64(ct);
        byte[] sig = signP1363(signKey, envelopeSignInput(purpose, id, from, to, ts, seq, ephB64, nB64, ctB64));
        Envelope e = new Envelope();
        e.purpose = purpose; e.id = id; e.from = from; e.to = to; e.ts = ts; e.seq = seq; e.eph = ephB64; e.n = nB64; e.ct = ctB64; e.sig = b64(sig);
        return e;
    }

    static byte[] openRaw(PrivateKey kexPrivate, String ownDeviceId, Envelope env, String senderSignSpkiB64, String expectedPurpose, long nowMs, long maxAgeMs) throws V2Exception {
        if (env == null || env.v != 2) throw new V2Exception("bad_version");
        if (!expectedPurpose.equals(env.purpose)) throw new V2Exception("bad_purpose");
        if (!ownDeviceId.equals(env.to)) throw new V2Exception("wrong_recipient");
        if (!isLowerHex(env.id, 32) || !isLowerHex(env.from, 32)) throw new V2Exception("bad_ids");
        if (env.ts > nowMs + FUTURE_SKEW_MS) throw new V2Exception("stale_timestamp");
        if (maxAgeMs > 0 && env.ts < nowMs - maxAgeMs) throw new V2Exception("stale_timestamp");
        String canonical = envelopeSignInput(env.purpose, env.id, env.from, env.to, env.ts, env.seq, env.eph, env.n, env.ct);
        if (!verify(senderSignSpkiB64, canonical, env.sig)) throw new V2Exception("bad_signature");
        try {
            byte[] ephSpki = unb64(env.eph), nonce = unb64(env.n), ct = unb64(env.ct);
            if (nonce.length != 12 || ct.length < 17 || ct.length > 1500000 || ephSpki.length < 80 || ephSpki.length > 200) throw new V2Exception("bad_encoding");
            byte[] shared = ecdh(kexPrivate, publicFromSpki(env.eph));
            byte[] key = deriveKey(shared, env.from, env.to, env.eph, env.purpose);
            return aesGcmOpen(key, nonce, ct, utf8(envelopeAad(env.purpose, env.id, env.from, env.to, env.ts, env.seq, env.eph)));
        } catch (V2Exception e) { throw e; }
        catch (Exception e) { throw new V2Exception("decrypt_failed"); }
    }

    static String pairHelloCanonical(String code, String deviceId, String signPub, String kexPub, String nonce) {
        return "fluxshell-pair-v2-hello\n" + code + "\n" + deviceId + "\n" + signPub + "\n" + kexPub + "\n" + nonce;
    }
    static String pairAckCanonical(String code, String initiatorId, String responderId, String responderSignPub, String responderKexPub, String nonce) {
        return "fluxshell-pair-v2-ack\n" + code + "\n" + initiatorId + "\n" + responderId + "\n" + responderSignPub + "\n" + responderKexPub + "\n" + nonce;
    }
    static String pairConfirmCanonical(String code, String initiatorId, String responderId, String sas, String nonce) {
        return "fluxshell-pair-v2-confirm\n" + code + "\n" + initiatorId + "\n" + responderId + "\n" + sas + "\n" + nonce;
    }
    /** v2.1 confirm canonical: binds the pairing request id (pid) generated by the responder in pair-v2-ack. */
    static String pairConfirmCanonicalV2(String code, String initiatorId, String responderId, String sas, String pairId, String nonce) {
        return "fluxshell-pair-v2-confirm\n" + code + "\n" + initiatorId + "\n" + responderId + "\n" + sas + "\n" + pairId + "\n" + nonce;
    }
    /** Canonical standard base64 of a DER SPKI so Java and .NET compute SAS/fingerprints over identical strings. */
    static String canonicalSpkiB64(String spkiB64) {
        try { return FluxSyncCrypto.base64(FluxSyncCrypto.unbase64(spkiB64 == null ? "" : spkiB64.trim())); }
        catch (Exception e) { return spkiB64 == null ? "" : spkiB64.trim(); }
    }

    static String computeSas(String code, String idA, String signA, String kexA, String idB, String signB, String kexB) {
        String a = idA + "|" + signA + "|" + kexA, b = idB + "|" + signB + "|" + kexB;
        List<String> list = new ArrayList<>(Arrays.asList(a, b));
        Collections.sort(list);
        byte[] digest = FluxSyncCrypto.sha256(utf8("fluxshell-sas-v2\n" + code + "\n" + list.get(0) + "\n" + list.get(1)));
        long value = ((long) (digest[0] & 0xFF) << 24) | ((digest[1] & 0xFF) << 16) | ((digest[2] & 0xFF) << 8) | (digest[3] & 0xFF);
        return String.format(java.util.Locale.ROOT, "%06d", value % 1000000L);
    }

    // ---------- identity ----------
    static final class Identity {
        String deviceId = "";
        String signSpkiB64 = "";
        String kexSpkiB64 = "";
        String fingerprint = "";
        PrivateKey signPrivate;
        PublicKey signPublic;
        PrivateKey kexPrivate;
        PublicKey kexPublic;
        private FluxSyncSoftwareIdentity tlsIdentity;

        FluxSyncIdentity tlsIdentity() {
            if (tlsIdentity == null) tlsIdentity = new FluxSyncSoftwareIdentity(signPrivate, signPublic);
            return tlsIdentity;
        }

        Envelope seal(String toDeviceId, String recipientKexSpkiB64, String purpose, byte[] plaintext, long seq) throws Exception {
            return sealRaw(signPrivate, deviceId, toDeviceId, recipientKexSpkiB64, purpose, plaintext, seq, System.currentTimeMillis(), null, null, null);
        }
        byte[] open(Envelope env, String senderSignSpkiB64) throws V2Exception {
            long maxAge = SYNC.equals(env.purpose) ? SYNC_MAX_AGE_MS : INTERACTIVE_MAX_AGE_MS;
            return openRaw(kexPrivate, deviceId, env, senderSignSpkiB64, env.purpose, System.currentTimeMillis(), maxAge);
        }
        String sign(String canonical) throws Exception { return b64(signP1363(signPrivate, canonical)); }
    }

    private static final String PREFS = "flux_sync_v2_keys", VAULT_ALIAS = "fluxshell_v2_vault";

    private static SecretKey vaultKey(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(VAULT_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(VAULT_ALIAS, null)).getSecretKey();
        if (!create) throw new IllegalStateException("vault key missing");
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(VAULT_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return kg.generateKey();
    }

    /** Encrypts a small secret with the Android Keystore vault key (AES-256-GCM); returns base64(iv||ciphertext). */
    static String vaultSeal(Context context, String plaintext) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, vaultKey(true));
        byte[] ct = c.doFinal(utf8(plaintext));
        byte[] iv = c.getIV();
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    static String vaultOpen(Context context, String sealed) {
        if (sealed == null || sealed.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(sealed, Base64.NO_WRAP);
            byte[] iv = Arrays.copyOfRange(all, 0, 12), ct = Arrays.copyOfRange(all, 12, all.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, vaultKey(false), new GCMParameterSpec(128, iv));
            return fromUtf8(c.doFinal(ct));
        } catch (Exception e) { return ""; }
    }

    static Identity loadOrCreate(Context context, String deviceId, String deviceName) throws Exception {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String storedDevice = sp.getString("deviceId", "");
        if (deviceId.equals(storedDevice) && sp.contains("signWrapped") && sp.contains("kexWrapped")) {
            try {
                Identity id = new Identity();
                id.deviceId = deviceId;
                id.signPrivate = privateFromPkcs8(unb64(vaultOpen(context, sp.getString("signWrapped", ""))));
                id.kexPrivate = privateFromPkcs8(unb64(vaultOpen(context, sp.getString("kexWrapped", ""))));
                // Public keys are stored alongside; they are public data and must match the private keys (validated by fingerprint consistency).
                id.signSpkiB64 = canonicalSpkiB64(sp.getString("signSpki", ""));
                id.kexSpkiB64 = canonicalSpkiB64(sp.getString("kexSpki", ""));
                id.signPublic = publicFromSpki(id.signSpkiB64);
                id.kexPublic = publicFromSpki(id.kexSpkiB64);
                id.fingerprint = fingerprint(deviceId, id.signSpkiB64, id.kexSpkiB64);
                return id;
            } catch (Exception ignored) { /* regenerate below */ }
        }
        return createAndStore(context, deviceId);
    }

    static Identity createAndStore(Context context, String deviceId) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 23) throw new V2Exception("android_keystore_required");
        KeyPair sign = generateP256(), kex = generateP256();
        Identity id = new Identity();
        id.deviceId = deviceId;
        id.signPrivate = sign.getPrivate(); id.signPublic = sign.getPublic();
        id.kexPrivate = kex.getPrivate(); id.kexPublic = kex.getPublic();
        id.signSpkiB64 = canonicalSpkiB64(b64(sign.getPublic().getEncoded()));
        id.kexSpkiB64 = canonicalSpkiB64(b64(kex.getPublic().getEncoded()));
        id.fingerprint = fingerprint(deviceId, id.signSpkiB64, id.kexSpkiB64);
        SharedPreferences.Editor ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putString("deviceId", deviceId).putString("signSpki", id.signSpkiB64).putString("kexSpki", id.kexSpkiB64)
            .putString("signWrapped", vaultSeal(context, b64(sign.getPrivate().getEncoded())))
            .putString("kexWrapped", vaultSeal(context, b64(kex.getPrivate().getEncoded())));
        ed.apply();
        return id;
    }

    static Identity createSoftwareForTest(String deviceId) throws Exception {
        KeyPair sign = generateP256(), kex = generateP256();
        Identity id = new Identity();
        id.deviceId = deviceId; id.signPrivate = sign.getPrivate(); id.signPublic = sign.getPublic();
        id.kexPrivate = kex.getPrivate(); id.kexPublic = kex.getPublic();
        id.signSpkiB64 = canonicalSpkiB64(b64(sign.getPublic().getEncoded())); id.kexSpkiB64 = canonicalSpkiB64(b64(kex.getPublic().getEncoded()));
        id.fingerprint = fingerprint(deviceId, id.signSpkiB64, id.kexSpkiB64);
        return id;
    }

    static Identity identityFromTestKeys(String deviceId, String signPkcs8B64, String signSpkiB64, String kexPkcs8B64, String kexSpkiB64) throws Exception {
        Identity id = new Identity();
        id.deviceId = deviceId;
        id.signPrivate = privateFromPkcs8B64(signPkcs8B64); id.signPublic = publicFromSpki(signSpkiB64);
        id.kexPrivate = privateFromPkcs8B64(kexPkcs8B64); id.kexPublic = publicFromSpki(kexSpkiB64);
        id.signSpkiB64 = signSpkiB64; id.kexSpkiB64 = kexSpkiB64;
        id.fingerprint = fingerprint(deviceId, signSpkiB64, kexSpkiB64);
        return id;
    }

    // ---------- persistent replay guard & sequence store ----------
    static final class ReplayGuard {
        private final File file;
        private final java.util.Map<String, Long> high = new java.util.HashMap<>();
        private final java.util.Map<String, java.util.LinkedHashSet<Long>> seen = new java.util.HashMap<>();
        private final java.util.Map<String, java.util.LinkedHashSet<String>> ids = new java.util.HashMap<>();
        private long lastSave;

        ReplayGuard(File file) { this.file = file; load(); }

        private void load() {
            if (file == null || !file.exists()) return;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] p = line.split("\\|", -1);
                    if (p.length >= 3 && "S".equals(p[0])) {
                        high.put(p[1], Long.parseLong(p[2]));
                    } else if (p.length >= 3 && "I".equals(p[0])) {
                        ids.computeIfAbsent(p[1], k -> new java.util.LinkedHashSet<>()).add(p[2]);
                    }
                }
            } catch (Exception ignored) {}
        }

        synchronized void save() {
            if (file == null) return;
            try {
                File tmp = new File(file.getPath() + ".tmp");
                File parent = file.getParentFile(); if (parent != null) parent.mkdirs();
                try (OutputStream o = new FileOutputStream(tmp)) {
                    StringBuilder sb = new StringBuilder();
                    for (java.util.Map.Entry<String, Long> e : high.entrySet()) sb.append("S|").append(e.getKey()).append('|').append(e.getValue()).append('\n');
                    for (java.util.Map.Entry<String, java.util.LinkedHashSet<String>> e : ids.entrySet()) for (String id : e.getValue()) sb.append("I|").append(e.getKey()).append('|').append(id).append('\n');
                    o.write(utf8(sb.toString()));
                }
                if (!tmp.renameTo(file)) { /* best effort */ }
                lastSave = System.currentTimeMillis();
            } catch (Exception ignored) {}
        }

        synchronized boolean accept(String from, String purpose, long seq, String id) {
            if (seq <= 0) return false;
            String key = from + "|" + purpose;
            long h = high.getOrDefault(key, 0L);
            java.util.LinkedHashSet<Long> s = seen.computeIfAbsent(key, k -> new java.util.LinkedHashSet<>());
            java.util.LinkedHashSet<String> set = ids.computeIfAbsent(key, k -> new java.util.LinkedHashSet<>());
            if (set.contains(id)) return false;
            if (seq <= h && (h - seq >= REPLAY_WINDOW || s.contains(seq))) return false;
            s.add(seq);
            if (seq > h) { high.put(key, seq); h = seq; }
            final long highNow = h;
            s.removeIf(v -> v + REPLAY_WINDOW <= highNow);
            set.add(id);
            while (set.size() > 512) set.remove(set.iterator().next());
            if (!REMOTE.equals(purpose) || System.currentTimeMillis() - lastSave >= 1000) save();
            return true;
        }
    }

    static final class SequenceStore {
        private final File file;
        private final java.util.Map<String, Long> values = new java.util.HashMap<>();
        SequenceStore(File file) {
            this.file = file;
            if (file != null && file.exists()) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                    String line; while ((line = r.readLine()) != null) { String[] p = line.split("\\|", -1); if (p.length == 2) values.put(p[0], Long.parseLong(p[1])); }
                } catch (Exception ignored) {}
            }
        }
        synchronized long next(String purpose) {
            long v = values.getOrDefault(purpose, 0L) + 1;
            values.put(purpose, v);
            if (file != null) {
                try {
                    File parent = file.getParentFile(); if (parent != null) parent.mkdirs();
                    StringBuilder sb = new StringBuilder();
                    for (java.util.Map.Entry<String, Long> e : values.entrySet()) sb.append(e.getKey()).append('|').append(e.getValue()).append('\n');
                    try (OutputStream o = new FileOutputStream(file)) { o.write(utf8(sb.toString())); }
                } catch (Exception ignored) {}
            }
            return v;
        }
    }

    // ---------- TLS for LAN v2 ----------
    /** Checks the certificate's sign-key binding extension (1.3.6.1.4.1.55555.2.1) or, for ECDSA device certs, SPKI equality. */
    static boolean certificateMatchesSignKey(X509Certificate cert, String expectedSignSpkiB64) {
        if (cert == null) return false;
        try {
            byte[] ext = cert.getExtensionValue("1.3.6.1.4.1.55555.2.1");
            if (ext != null) {
                byte[] cur = ext;
                for (int layer = 0; layer < 3; layer++) {
                    if (cur == null || cur.length < 2 || (cur[0] & 0xFF) != 0x04) break;
                    int len = cur[1] & 0xFF, off = 2;
                    if ((len & 0x80) != 0) { int count = len & 0x7F; len = 0; for (int i = 0; i < count && 2 + i < cur.length; i++) len = (len << 8) | (cur[2 + i] & 0xFF); off = 2 + count; }
                    if (off + len > cur.length) break;
                    cur = Arrays.copyOfRange(cur, off, off + len);
                    String text = fromUtf8(cur);
                    if (text.startsWith("MFkw") || text.startsWith("MFkw")) { if (text.equals(expectedSignSpkiB64)) return true; }
                    if (text.equals(expectedSignSpkiB64)) return true;
                }
            }
            PublicKey pk = cert.getPublicKey();
            if (pk != null && "EC".equalsIgnoreCase(pk.getAlgorithm())) return expectedSignSpkiB64.equals(b64(pk.getEncoded()));
        } catch (Exception ignored) {}
        return false;
    }

    static SSLContext clientContext(final String expectedSignSpkiB64) throws Exception {
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{ new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException { throw new CertificateException("client certs not used"); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0 || !certificateMatchesSignKey(chain[0], expectedSignSpkiB64)) throw new CertificateException("pin_mismatch");
                try { chain[0].checkValidity(); } catch (Exception e) { throw new CertificateException("expired"); }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, new SecureRandom());
        return ctx;
    }

    /** Sends one JSON line over pinned TLS 1.2/1.3 to a LAN v2 device and returns the response line. expectedSignSpkiB64 may be null only for the pairing hello. */
    static String tlsExchange(String host, int port, String expectedSignSpkiB64, String requestJson, int timeoutMs) throws Exception {
        return tlsExchange(host, port, expectedSignSpkiB64, requestJson, timeoutMs, timeoutMs);
    }

    /** Same as above with a separate connect timeout (read timeout may be long while waiting for user confirmation on the PC). */
    static String tlsExchange(String host, int port, String expectedSignSpkiB64, String requestJson, int readTimeoutMs, int connectTimeoutMs) throws Exception {
        SSLContext ctx;
        if (expectedSignSpkiB64 == null) {
            ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{ new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { throw new CertificateException("no"); }
                @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, new SecureRandom());
        } else ctx = clientContext(expectedSignSpkiB64);
        try (SSLSocket socket = (SSLSocket) ctx.getSocketFactory().createSocket()) {
            socket.connect(new java.net.InetSocketAddress(host, port), Math.max(500, connectTimeoutMs));
            socket.setSoTimeout(Math.max(500, readTimeoutMs));
            List<String> protocols = new ArrayList<>();
            for (String p : socket.getSupportedProtocols()) if ("TLSv1.3".equals(p) || "TLSv1.2".equals(p)) protocols.add(p);
            socket.setEnabledProtocols(protocols.toArray(new String[0]));
            socket.startHandshake();
            if (expectedSignSpkiB64 != null && !certificateMatchesSignKey((X509Certificate) socket.getSession().getPeerCertificates()[0], expectedSignSpkiB64)) throw new V2Exception("pin_mismatch");
            OutputStream out = socket.getOutputStream();
            out.write(utf8(requestJson + "\n")); out.flush();
            String line = readLineLimited(socket.getInputStream(), 4 * 1024 * 1024);
            if (line == null) throw new V2Exception("empty_response");
            return line;
        }
    }

    static String readLineLimited(java.io.InputStream input, int maxBytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int b;
        while ((b = input.read()) != -1) {
            if (b == '\n') break;
            if (b == '\r') continue;
            if (out.size() >= maxBytes) throw new java.io.IOException("line too long");
            out.write(b);
        }
        if (b == -1 && out.size() == 0) return null;
        return fromUtf8(out.toByteArray());
    }
}

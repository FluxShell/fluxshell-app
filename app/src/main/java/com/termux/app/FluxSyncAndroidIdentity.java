package com.termux.app;

import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;

/** Hardware-backed (where available) ECDSA P-256 sync identity stored in Android Keystore. */
final class FluxSyncAndroidIdentity implements FluxSyncIdentity {
    private static final String ALIAS = "fluxshell_sync_identity_v1";
    private final PrivateKey privateKey;
    private final X509Certificate certificate;
    private final String publicKeyBase64;

    private FluxSyncAndroidIdentity(PrivateKey privateKey, X509Certificate certificate) {
        this.privateKey = privateKey;
        this.certificate = certificate;
        this.publicKeyBase64 = FluxSyncCrypto.base64(certificate.getPublicKey().getEncoded());
    }

    static FluxSyncAndroidIdentity load(Context context) throws Exception {
        if (Build.VERSION.SDK_INT < 23) throw new UnsupportedOperationException("Android 6 or later required");
        File dir = new File(context.getFilesDir(), "sync");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("Sync directory unavailable");
        File certFile = new File(dir, "identity.der");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS) && certFile.isFile()) {
            try {
                PrivateKey key = (PrivateKey) store.getKey(ALIAS, null);
                if (key != null) {
                    byte[] der = readFile(certFile, 16384);
                    X509Certificate cert = FluxSyncCertificates.parse(der);
                    if (selfTest(key, cert)) return new FluxSyncAndroidIdentity(key, cert);
                }
            } catch (Exception ignored) {
                // Corrupt or invalidated key/certificate: recreate below.
            }
            try { store.deleteEntry(ALIAS); } catch (Exception ignored) {}
            //noinspection ResultOfMethodCallIgnored
            certFile.delete();
        }
        if (store.containsAlias(ALIAS)) {
            try { store.deleteEntry(ALIAS); } catch (Exception ignored) {}
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
        generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
            .build());
        KeyPair generated = generator.generateKeyPair();
        store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        PrivateKey privateKey = (PrivateKey) store.getKey(ALIAS, null);
        if (privateKey == null) privateKey = generated.getPrivate();
        PublicKey publicKey = generated.getPublic();
        X509Certificate cert = FluxSyncCertificates.create(publicKey, privateKey);
        writeFileAtomic(certFile, cert.getEncoded());
        return new FluxSyncAndroidIdentity(privateKey, cert);
    }

    private static boolean selfTest(PrivateKey key, X509Certificate cert) {
        try {
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(key);
            byte[] challenge = "FluxShell sync identity check".getBytes(StandardCharsets.UTF_8);
            signer.update(challenge);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(cert.getPublicKey());
            verifier.update(challenge);
            return verifier.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] readFile(File file, int max) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[max];
            int used = 0, n;
            while (used < data.length && (n = in.read(data, used, data.length - used)) > 0) used += n;
            if (used == 0) throw new java.io.IOException("Empty certificate");
            return java.util.Arrays.copyOf(data, used);
        }
    }

    private static void writeFileAtomic(File file, byte[] data) throws Exception {
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!temp.renameTo(file)) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            throw new java.io.IOException("Certificate write failed");
        }
    }

    @Override public String publicKeyBase64() { return publicKeyBase64; }
    @Override public String shortFingerprint() { return FluxSyncCrypto.shortFingerprint(publicKeyBase64); }
    @Override public PrivateKey privateKey() { return privateKey; }
    @Override public X509Certificate certificate() { return certificate; }

    @Override public byte[] signDer(byte[] data) throws Exception {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(data);
        return signer.sign();
    }
}

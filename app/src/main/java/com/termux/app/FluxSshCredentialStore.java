package com.termux.app;

import android.content.Context;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class FluxSshCredentialStore {
    private static final String ALIAS = "fluxshell.ssh.credentials.v1";
    private static final int MAX_SECRET = 4096;
    private FluxSshCredentialStore() {}

    static String recordName(String id, String role) {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") || !("target".equals(role) || "jump".equals(role))) throw new IllegalArgumentException("Invalid credential identity");
        return id + "-" + role + ".bin";
    }

    static byte[] aad(String id, String role, String route) {
        recordName(id, role);
        if (route == null || route.isEmpty() || route.length() > 2048) throw new IllegalArgumentException("Invalid credential route");
        return ("flux-ssh-v1|" + id + "|" + role + "|" + route).getBytes(StandardCharsets.UTF_8);
    }

    private static AtomicFile record(Context context, String id, String role) throws IOException {
        String name = recordName(id, role);
        File root = context.getNoBackupFilesDir();
        if (root == null) throw new IOException("Credential storage unavailable");
        File directory = new File(root, "flux-ssh-credentials");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Credential storage unavailable");
        return new AtomicFile(new File(directory, name));
    }

    private static SecretKey key(boolean create) throws Exception {
        if (Build.VERSION.SDK_INT < 23) throw new GeneralSecurityException("Secure storage unavailable");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) {
            java.security.Key existing = store.getKey(ALIAS, null);
            if (!(existing instanceof SecretKey)) throw new GeneralSecurityException("Invalid credential key");
            return (SecretKey) existing;
        }
        if (!create) throw new GeneralSecurityException("Credential key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    static synchronized void save(Context context, String id, String role, String route, byte[] secret) throws Exception {
        if (secret == null || secret.length == 0 || secret.length > MAX_SECRET) throw new IllegalArgumentException("Invalid credential length");
        byte[] binding = aad(id, role, route);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(binding);
        byte[] encrypted = cipher.doFinal(secret);
        byte[] nonce = cipher.getIV();
        if (nonce.length != 12) throw new GeneralSecurityException("Invalid encryption nonce");
        AtomicFile file = record(context, id, role);
        FileOutputStream stream = file.startWrite();
        try {
            DataOutputStream out = new DataOutputStream(stream);
            out.writeByte(1);
            out.writeInt(encrypted.length);
            out.write(nonce);
            out.write(encrypted);
            out.flush();
            file.finishWrite(stream);
            stream = null;
        } finally {
            if (stream != null) file.failWrite(stream);
        }
    }

    static synchronized byte[] load(Context context, String id, String role, String route) throws Exception {
        byte[] binding = aad(id, role, route);
        AtomicFile file = record(context, id, role);
        byte[] nonce = new byte[12];
        byte[] encrypted;
        try (DataInputStream in = new DataInputStream(file.openRead())) {
            if (in.readUnsignedByte() != 1) throw new IOException("Unsupported credential format");
            int length = in.readInt();
            if (length < 17 || length > MAX_SECRET + 16) throw new IOException("Invalid credential record");
            encrypted = new byte[length];
            in.readFully(nonce);
            in.readFully(encrypted);
            if (in.read() != -1) throw new IOException("Invalid credential record");
        } catch (FileNotFoundException e) {
            if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return null;
            throw e;
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(binding);
        return cipher.doFinal(encrypted);
    }

    static synchronized void delete(Context context, String id, String role) throws IOException {
        AtomicFile file = record(context, id, role);
        file.delete();
        String path = file.getBaseFile().getPath();
        if (file.getBaseFile().exists() || new File(path + ".bak").exists() || new File(path + ".new").exists()) throw new IOException("Credential deletion failed");
    }
}

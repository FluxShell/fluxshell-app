package com.termux.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

final class FluxSyncTls {
    private FluxSyncTls() {}

    static final class Capture {
        volatile String spki;
        String get() { return spki; }
    }

    static final class Connection implements AutoCloseable {
        final SSLSocket socket;
        final InputStream input;
        final OutputStream output;
        final String capturedSpki;
        Connection(SSLSocket socket, InputStream input, OutputStream output, String capturedSpki) {
            this.socket = socket; this.input = input; this.output = output; this.capturedSpki = capturedSpki;
        }
        @Override public void close() {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    static SSLContext serverContext(FluxSyncIdentity identity) throws Exception {
        SSLContext context = createContext();
        context.init(new javax.net.ssl.KeyManager[]{new IdentityKeyManager(identity)}, null, null);
        return context;
    }

    static SSLContext clientContext(String expectedPublicKey, String expectedFingerprint, Capture capture) throws Exception {
        SSLContext context = createContext();
        context.init(null, new TrustManager[]{new PinTrustManager(expectedPublicKey, expectedFingerprint, capture)}, null);
        return context;
    }

    private static SSLContext createContext() throws Exception {
        try { return SSLContext.getInstance("TLSv1.2"); }
        catch (Exception e) { return SSLContext.getInstance("TLS"); }
    }

    static Connection connect(String host, int port, String expectedPublicKey, String expectedFingerprint,
                              int connectTimeoutMs, int readTimeoutMs) throws Exception {
        Capture capture = new Capture();
        SSLContext context = clientContext(expectedPublicKey, expectedFingerprint, capture);
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);
            socket.setTcpNoDelay(true);
            enforceTls12(socket);
            socket.startHandshake();
            String spki = capture.get();
            if (spki == null || spki.isEmpty()) throw new IOException("TLS certificate key was not captured");
            return new Connection(socket, socket.getInputStream(), socket.getOutputStream(), spki);
        } catch (Exception e) {
            try { socket.close(); } catch (Exception ignored) {}
            throw e;
        }
    }

    static void enforceTls12(SSLSocket socket) {
        socket.setEnabledProtocols(new String[]{"TLSv1.2"});
    }

    static String readLine(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        byte[] buffer = new byte[4096];
        while (true) {
            int n = input.read(buffer);
            if (n < 0) {
                if (out.size() == 0) return null;
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            int newline = -1;
            for (int i = 0; i < n; i++) {
                if (buffer[i] == '\n') { newline = i; break; }
            }
            int take = newline >= 0 ? newline : n;
            if (out.size() + take > maxBytes) throw new IOException("Sync message exceeds limit");
            out.write(buffer, 0, take);
            if (newline >= 0) return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static void writeLine(OutputStream output, String text) throws IOException {
        byte[] bytes = (text + "\n").getBytes(StandardCharsets.UTF_8);
        output.write(bytes);
        output.flush();
    }

    static final class IdentityKeyManager extends X509ExtendedKeyManager {
        private static final String ALIAS = "fluxshell-sync";
        private final PrivateKey privateKey;
        private final X509Certificate[] chain;
        IdentityKeyManager(FluxSyncIdentity identity) {
            privateKey = identity.privateKey();
            chain = new X509Certificate[]{identity.certificate()};
        }
        private String choose(String keyType) {
            if (privateKey == null) return null;
            if (keyType == null) return ALIAS;
            String upper = keyType.toUpperCase(java.util.Locale.ROOT);
            return upper.contains("EC") ? ALIAS : null;
        }
        @Override public String[] getClientAliases(String keyType, Principal[] issuers) { return new String[]{ALIAS}; }
        @Override public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) { return choose(keyType != null && keyType.length > 0 ? keyType[0] : null); }
        @Override public String[] getServerAliases(String keyType, Principal[] issuers) { return new String[]{ALIAS}; }
        @Override public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) { return choose(keyType); }
        @Override public X509Certificate[] getCertificateChain(String alias) { return ALIAS.equals(alias) ? chain.clone() : null; }
        @Override public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? privateKey : null; }
        @Override public String chooseEngineClientAlias(String[] keyType, Principal[] issuers, SSLEngine engine) { return choose(keyType != null && keyType.length > 0 ? keyType[0] : null); }
        @Override public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) { return choose(keyType); }
    }

    static final class PinTrustManager implements X509TrustManager {
        private final String expectedPublicKey;
        private final String expectedFingerprint;
        private final Capture capture;
        PinTrustManager(String expectedPublicKey, String expectedFingerprint, Capture capture) {
            this.expectedPublicKey = expectedPublicKey == null ? "" : expectedPublicKey.trim();
            this.expectedFingerprint = expectedFingerprint == null ? "" : expectedFingerprint.trim().toUpperCase(java.util.Locale.ROOT);
            this.capture = capture;
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            // The sync protocol uses client certificate trust only through signed pair requests.
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("Missing server certificate");
            String spki;
            try { spki = FluxSyncCrypto.publicKeyFromCertificate(chain[0]); }
            catch (Exception e) { throw new CertificateException("Unsupported certificate"); }
            if (spki.isEmpty()) throw new CertificateException("Unsupported certificate key");
            if (!expectedPublicKey.isEmpty()) {
                if (!MessageDigest.isEqual(spki.getBytes(StandardCharsets.UTF_8), expectedPublicKey.getBytes(StandardCharsets.UTF_8)))
                    throw new CertificateException("Server key does not match trusted device");
            } else if (!expectedFingerprint.isEmpty()) {
                String actual = FluxSyncCrypto.shortFingerprint(spki);
                if (!actual.equals(expectedFingerprint)) throw new CertificateException("Server fingerprint mismatch");
            }
            if (capture != null) capture.spki = spki;
        }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}

package com.termux.app;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;

interface FluxSyncIdentity {
    String publicKeyBase64();
    String shortFingerprint();
    PrivateKey privateKey();
    X509Certificate certificate();
    byte[] signDer(byte[] data) throws Exception;
    default byte[] signP1363(byte[] data) throws Exception {
        return FluxSyncCrypto.deriveP1363(signDer(data), 32);
    }
}

final class FluxSyncSoftwareIdentity implements FluxSyncIdentity {
    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final X509Certificate certificate;
    private final String publicKeyBase64;

    FluxSyncSoftwareIdentity(PrivateKey privateKey, PublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.certificate = FluxSyncCertificates.create(publicKey, privateKey);
        this.publicKeyBase64 = FluxSyncCrypto.base64(publicKey.getEncoded());
    }

    static FluxSyncSoftwareIdentity generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        return new FluxSyncSoftwareIdentity(pair.getPrivate(), pair.getPublic());
    }

    static FluxSyncSoftwareIdentity fromPkcs8Base64(String pkcs8Base64) throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC");
        PrivateKey privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(FluxSyncCrypto.unbase64(pkcs8Base64)));
        // Derive the public key from the private key using a temporary self-signed cert is not possible
        // without the public part, so reads use the format generated in tests: private key + stored SPKI.
        throw new IllegalArgumentException("Use fromPrivateAndPublic");
    }

    static FluxSyncSoftwareIdentity fromPrivateAndPublic(String pkcs8Base64, String spkiBase64) throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC");
        PrivateKey privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(FluxSyncCrypto.unbase64(pkcs8Base64)));
        PublicKey publicKey = factory.generatePublic(new java.security.spec.X509EncodedKeySpec(FluxSyncCrypto.unbase64(spkiBase64)));
        return new FluxSyncSoftwareIdentity(privateKey, publicKey);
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

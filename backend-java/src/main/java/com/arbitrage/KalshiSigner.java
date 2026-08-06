package com.arbitrage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;

// signs Kalshi requests with RSA-PSS/SHA-256 over (timestamp + method + path)
// reads the key id and private key path from env vars, stays disabled if they are not set
public class KalshiSigner {

    private final String keyId;
    private final PrivateKey privateKey;

    private KalshiSigner(String keyId, PrivateKey privateKey) {
        this.keyId = keyId;
        this.privateKey = privateKey;
    }

    public static KalshiSigner fromEnv() {
        String keyId = System.getenv("KALSHI_API_KEY_ID");
        String keyPath = System.getenv("KALSHI_PRIVATE_KEY_PATH");
        if (keyId == null || keyId.isBlank() || keyPath == null || keyPath.isBlank()) {
            return new KalshiSigner(null, null);
        }

        try {
            PrivateKey key = loadPrivateKey(Path.of(keyPath));
            return new KalshiSigner(keyId, key);
        } catch (Exception e) {
            System.out.println("Kalshi: could not load private key (" + e.getMessage()
                    + "), falling back to unauthenticated requests");
            return new KalshiSigner(null, null);
        }
    }

    public boolean isEnabled() {
        return keyId != null && privateKey != null;
    }

    public String keyId() {
        return keyId;
    }

    public String sign(long timestamp, String method, String path) {
        try {
            Signature signer = Signature.getInstance("RSASSA-PSS");
            signer.setParameter(new PSSParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
            signer.initSign(privateKey);
            signer.update((timestamp + method + path).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign Kalshi request", e);
        }
    }

    private static PrivateKey loadPrivateKey(Path path) throws Exception {
        String pem = Files.readString(path)
                .replaceAll("-----BEGIN (RSA )?PRIVATE KEY-----", "")
                .replaceAll("-----END (RSA )?PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(pem);
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        return KeyFactory.getInstance("RSA").generatePrivate(spec);
    }
}

package com.arbitrage;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertTrue;

class KalshiSignerTest {

    private static KalshiSigner newSigner(String keyId, PrivateKey key) throws Exception {
        Constructor<KalshiSigner> ctor =
                KalshiSigner.class.getDeclaredConstructor(String.class, PrivateKey.class);
        ctor.setAccessible(true);
        return ctor.newInstance(keyId, key);
    }

    @Test
    void producesSignatureThatVerifiesWithMatchingPublicKey() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();

        long timestamp = 1_700_000_000_000L;
        String method = "GET";
        String path = "/trade-api/v2/markets";

        KalshiSigner signer = newSigner("test-key", pair.getPrivate());
        String signatureB64 = signer.sign(timestamp, method, path);

        assertTrue(verify(pair.getPublic(), timestamp + method + path, signatureB64),
                "signature should verify against the matching public key");
    }

    private static boolean verify(PublicKey publicKey, String message, String signatureB64) throws Exception {
        Signature verifier = Signature.getInstance("RSASSA-PSS");
        verifier.setParameter(new PSSParameterSpec(
                "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1));
        verifier.initVerify(publicKey);
        verifier.update(message.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(Base64.getDecoder().decode(signatureB64));
    }
}

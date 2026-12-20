package com.omnisynth.secret;

import com.omnisynth.config.OmniProperties;
import com.omnisynth.model.ApiKeyCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置密钥托管单测（T-M16-07）。
 */
class LocalSecretProviderTest {

    private LocalSecretProvider provider;

    @BeforeEach
    void setUp() {
        OmniProperties properties = new OmniProperties();
        provider = new LocalSecretProvider(new ApiKeyCipher(properties));
    }

    @Test
    void routesOnlySupportedPrefixes() {
        assertTrue(provider.supports("env:FOO"));
        assertTrue(provider.supports("prop:foo.bar"));
        assertTrue(provider.supports("file:/tmp/secret"));
        assertTrue(provider.supports("aes:abc"));
        assertFalse(provider.supports("vault:kv/app#key"));
        assertFalse(provider.supports(""));
        assertFalse(provider.supports(null));
    }

    @Test
    void encryptedRefCanBeDecryptedBack() {
        String ref = provider.encryptRef("super-secret");

        assertTrue(ref.startsWith(LocalSecretProvider.CIPHER_PREFIX));
        assertEquals("super-secret", provider.resolve(ref).value());
        assertEquals("local", provider.resolve(ref).provider());
        assertTrue(provider.resolve(ref).present());
    }

    @Test
    void missingSystemPropertyResolvesToMissing() {
        assertFalse(provider.resolve("prop:omnisynth.not.exist").present());
        assertFalse(provider.resolve("vault:kv/app#key").present());
    }

    @Test
    void maskRefHidesSecretBody() {
        // 脱敏保留协议与字段名，路径主体一律替换为 ***
        assertEquals("vault:#apiKey", LocalSecretProvider.maskRef("vault:kv/team/app#apiKey"));
        assertEquals("env:***", LocalSecretProvider.maskRef("env:TOKEN"));
        assertEquals("", LocalSecretProvider.maskRef(null));
    }

    @Test
    void vaultDetectionReadsConfig() {
        OmniProperties.Secret config = new OmniProperties.Secret();
        config.setProvider("VAULT");
        assertTrue(LocalSecretProvider.isVault(config));
        config.setProvider("local");
        assertFalse(LocalSecretProvider.isVault(config));
    }
}

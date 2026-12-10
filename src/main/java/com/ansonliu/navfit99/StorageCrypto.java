package com.ansonliu.navfit99;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.codec.digest.DigestUtils;

final class StorageCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;

    private StorageCrypto() {}

    static String fileLocator(String fileId) {
        return DigestUtils.sha256Hex(fileId);
    }

    static String editorTag(String pivId) {
        return Hex.encodeHexString(derive("editor-index", pivId));
    }

    static String wrapFileId(String pivId, String fileId) {
        return seal(derive("editor-links", pivId), fileLocator(fileId), fileId);
    }

    static String unwrapFileId(String pivId, String locator, String wrappedId) {
        String fileId = open(derive("editor-links", pivId), locator, wrappedId);
        if (!fileLocator(fileId).equals(locator)) throw new IllegalStateException("Mismatched NAVFIT locator");
        return fileId;
    }

    static String encryptFile(String fileId, String json) {
        return seal(derive("file-data", fileId), fileLocator(fileId), json);
    }

    static String decryptFile(String fileId, String ciphertext) {
        return open(derive("file-data", fileId), fileLocator(fileId), ciphertext);
    }

    static void validateConfiguration() {
        masterKey();
    }

    private static byte[] masterKey() {
        String master = System.getenv("NAVFIT_AES_KEY");
        byte[] key = master == null ? new byte[0] : master.getBytes(StandardCharsets.UTF_8);
        if (key.length < 16) {
            throw new IllegalStateException("NAVFIT_AES_KEY must contain at least 16 bytes");
        }
        return key;
    }

    // A distinct HMAC input domain keeps the Redis identifier and the two encryption keys independent.
    private static byte[] derive(String purpose, String identifier) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(masterKey(), "HmacSHA256"));
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return mac.doFinal(identifier.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot derive NAVFIT storage key", ex);
        }
    }

    private static Cipher cipher(int mode, byte[] key, byte[] nonce, String locator) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BYTES * 8, nonce));
        cipher.updateAAD(locator.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private static String seal(byte[] key, String locator, String plaintext) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, key, nonce, locator)
                    .doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce).put(encrypted).array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot encrypt NAVFIT data", ex);
        }
    }

    private static String open(byte[] key, String locator, String encoded) {
        try {
            byte[] envelope = Base64.getDecoder().decode(encoded);
            if (envelope.length < NONCE_BYTES + TAG_BYTES) throw new IllegalStateException("Invalid NAVFIT ciphertext");
            byte[] nonce = Arrays.copyOf(envelope, NONCE_BYTES);
            byte[] plaintext = cipher(Cipher.DECRYPT_MODE, key, nonce, locator)
                    .doFinal(envelope, NONCE_BYTES, envelope.length - NONCE_BYTES);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Cannot authenticate NAVFIT data", ex);
        }
    }
}

package com.ansonliu.navfit99;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.apache.commons.codec.digest.DigestUtils;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;
import redis.clients.jedis.Jedis;

final class Session {
    final String redisKey;
    final String proof;
    final String pivId;
    final String commonName;

    private Session(String redisKey, String proof, String pivId, String commonName) {
        this.redisKey = redisKey;
        this.proof = proof;
        this.pivId = pivId;
        this.commonName = commonName;
    }

    static String key(String token) {
        return "session:v2:" + Base64.getEncoder().encodeToString(DigestUtils.sha256(token));
    }

    static SecretKeySpec identityKey(String token) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return new SecretKeySpec(mac.doFinal("navfit99/session-identity/v2".getBytes(StandardCharsets.UTF_8)), "AES");
    }

    static Session resolve(String token, Jedis redis) {
        String key = key(token);
        String proof = redis.get(key);
        if (proof == null) throw new Api.Error(401);
        try {
            // Go writes the 12-byte nonce followed by the AES-GCM ciphertext and tag.
            byte[] envelope = Base64.getDecoder().decode(proof);
            if (envelope.length < 12 + 16) throw new Api.Error(401);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, identityKey(token), new GCMParameterSpec(128, Arrays.copyOf(envelope, 12)));
            cipher.updateAAD(key.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(envelope, 12, envelope.length - 12);
            Object parsed = JSONValue.parse(new String(plain, StandardCharsets.UTF_8));
            if (!(parsed instanceof JSONObject)) throw new Api.Error(401);
            JSONObject fields = (JSONObject) parsed;
            Object pivId = fields.get("pivId");
            Object commonName = fields.get("commonName");
            if (!(pivId instanceof String) || !((String) pivId).matches("[0-9]{16}")
                    || !(commonName instanceof String) || ((String) commonName).trim().isEmpty()) {
                throw new Api.Error(401);
            }
            return new Session(key, proof, (String) pivId, (String) commonName);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new Api.Error(401);
        }
    }
}

package com.ansonliu.navfit99;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import org.json.simple.JSONObject;
import redis.clients.jedis.Jedis;

/** Writes the CAC service's session format to a disposable Redis for Java integration tests. */
final class SessionFixtures {
    private static final SecureRandom RANDOM = new SecureRandom();

    private SessionFixtures() {}

    static Session login(Jedis redis, String rawToken, String pivId, String commonName)
            throws GeneralSecurityException {
        JSONObject identity = new JSONObject();
        identity.put("pivId", pivId);
        identity.put("commonName", commonName);
        storeIdentity(redis, rawToken, identity);
        return Session.resolve(rawToken, redis);
    }

    static void storeIdentity(Jedis redis, String rawToken, JSONObject identity)
            throws GeneralSecurityException {
        String redisKey = Session.key(rawToken);
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, Session.identityKey(rawToken), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(redisKey.getBytes(StandardCharsets.UTF_8));
        byte[] encrypted = cipher.doFinal(identity.toJSONString().getBytes(StandardCharsets.UTF_8));
        byte[] envelope = ByteBuffer.allocate(nonce.length + encrypted.length)
                .put(nonce).put(encrypted).array();
        redis.setex(redisKey, 120, Base64.getEncoder().encodeToString(envelope));
    }
}

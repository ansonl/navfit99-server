package com.ansonliu.navfit99;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import redis.clients.jedis.Jedis;

import static org.junit.Assert.*;

public class FileAuthorizationTest {
    @Test
    public void fileAuthorizationAndExpiryAreAtomic() {
        // Opt in only for a disposable Redis. Do not use an application database.
        Assume.assumeTrue("1".equals(System.getenv("NAVFIT_TEST_REDIS")));
        String suffix = UUID.randomUUID().toString();
        String a = "1000000001";
        String b = "1000000002";
        String indexA = "editor:" + a + ":files";
        String indexB = "editor:" + b + ":files";
        Session alice = new Session("session:test-a-" + suffix, a, "First");
        Session bob = new Session("session:test-b-" + suffix, b, "Second");
        JSONObject content = new JSONObject();
        content.put("folders", new JSONArray());
        content.put("reports", new JSONArray());
        NavFitDatabase database = new NavFitDatabase(content);
        try (Jedis redis = new Jedis(URI.create(System.getenv("REDIS_URL")))) {
            assertFalse("test editor index already in use", redis.exists(indexA) || redis.exists(indexB));
            redis.hset(alice.redisKey, "dodId", a);
            redis.hset(bob.redisKey, "dodId", b);
            redis.expire(alice.redisKey, 120);
            redis.expire(bob.redisKey, 120);
            String id = JedisManager.create(database, alice);
            String file = "file:" + id;
            try {
                assertTrue(redis.ttl(file) > 0 && redis.ttl(file) <= 7 * 86400);
                String original = JedisManager.readCiphertext(id, alice);
                assertFalse(original.contains("folders"));
                expectStatus(401, () -> JedisManager.readCiphertext(id, null));
                redis.sadd(indexB, id);
                assertTrue(JedisManager.list(bob).isEmpty());
                assertFalse(redis.sismember(indexB, id));
                expectStatus(403, () -> JedisManager.readCiphertext(id, bob));
                expectStatus(403, () -> JedisManager.save(id, bob, original, database));
                expectStatus(403, () -> JedisManager.delete(id, bob));

                redis.hset(file, "editor:" + b, "1");
                redis.sadd(indexB, id);
                assertEquals(Arrays.asList(id), JedisManager.list(bob));
                assertEquals(original, JedisManager.readCiphertext(id, bob));
                JedisManager.removeEditor(id, alice, a);
                expectStatus(403, () -> JedisManager.save(id, alice, original, database));
                assertEquals(original, JedisManager.readCiphertext(id, bob));
                JedisManager.removeEditor(id, bob, b);
                assertFalse(redis.exists(file));
                assertFalse(redis.sismember(indexB, id));

                String expiring = JedisManager.create(database, bob);
                String expiredKey = "file:" + expiring;
                try {
                    String prior = JedisManager.readCiphertext(expiring, bob);
                    redis.pexpire(expiredKey, 0);
                    expectStatus(404, () -> JedisManager.save(expiring, bob, prior, database));
                    assertFalse(redis.exists(expiredKey));
                    assertTrue(JedisManager.list(bob).isEmpty());
                } finally {
                    redis.del(expiredKey);
                }
                String publicId = JedisManager.create(database, null);
                try {
                    assertNotNull(JedisManager.readCiphertext(publicId, null));
                    redis.del(bob.redisKey);
                    expectStatus(401, () -> JedisManager.readCiphertext(publicId, bob));
                    JedisManager.delete(publicId, null);
                    assertFalse(redis.exists("file:" + publicId));
                } finally {
                    redis.del("file:" + publicId);
                }
            } finally {
                redis.del(file, alice.redisKey, bob.redisKey, indexA, indexB);
            }
        }
    }

    private static void expectStatus(int status, Runnable action) {
        try {
            action.run();
            fail("expected HTTP " + status);
        } catch (Api.Error error) {
            assertEquals(status, error.status);
        }
    }
}

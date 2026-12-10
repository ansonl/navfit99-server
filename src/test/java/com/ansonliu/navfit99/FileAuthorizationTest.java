package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.commons.codec.digest.DigestUtils;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import redis.clients.jedis.Jedis;

import static org.junit.Assert.*;

public class FileAuthorizationTest {
    private static final long RETENTION_SECONDS = TimeUnit.DAYS.toSeconds(28);
    private Jedis redis;
    private final Set<String> testKeys = new HashSet<>();
    private NavFitDatabase database;
    private Session alice, bob;
    private String aliceDodId;

    @Before
    public void setUp() throws Exception {
        // Run only against a disposable Redis explicitly selected for tests.
        Assume.assumeTrue("1".equals(System.getenv("NAVFIT_TEST_REDIS")));
        redis = new Jedis(URI.create(System.getenv("REDIS_URL")));
        String digits = String.format(java.util.Locale.ROOT, "%09d",
                Math.floorMod(UUID.randomUUID().hashCode(), 1000000000));
        aliceDodId = "0" + digits;
        alice = login(aliceDodId + "117004", "FIRST.PERSON.TEST");
        bob = login("2" + digits + "117004", "SECOND.PERSON.TEST");
        for (Session actor : Arrays.asList(alice, bob)) {
            String index = index(actor);
            assertFalse("test editor index already in use", redis.exists(index));
            testKeys.add(index);
        }
        JSONObject content = new JSONObject();
        content.put("folders", new JSONArray());
        content.put("reports", new JSONArray());
        database = new NavFitDatabase(content);
    }

    @After
    public void cleanUp() {
        if (redis != null) {
            try {
                if (!testKeys.isEmpty()) redis.del(testKeys.toArray(new String[0]));
            } finally {
                redis.close();
            }
        }
    }

    private Session login(String pivId, String name) throws Exception {
        Session session = SessionFixtures.login(redis, UUID.randomUUID().toString(), pivId, name);
        testKeys.add(session.redisKey);
        return session;
    }

    private String create(Session actor) {
        String id = JedisManager.create(database, actor);
        testKeys.add(file(id));
        return id;
    }

    private static String file(String id) {
        return "file:" + DigestUtils.sha256Hex(id);
    }

    private static String index(Session actor) {
        return "editor:" + StorageCrypto.editorTag(actor.pivId) + ":files";
    }

    @Test
    public void bearerMustMatchAnIntactUnexpiredSessionEnvelope() throws Exception {
        String token = UUID.randomUUID().toString();
        Session loggedIn = SessionFixtures.login(redis, token, alice.pivId, alice.commonName);
        testKeys.add(loggedIn.redisKey);
        String proof = redis.get(loggedIn.redisKey);
        assertEquals(alice.pivId, JedisManager.resolveSession(token).pivId);
        assertEquals(alice.commonName, JedisManager.resolveSession(token).commonName);
        expectStatus(401, () -> JedisManager.resolveSession(UUID.randomUUID().toString()));

        redis.setex(loggedIn.redisKey, 120, redis.get(bob.redisKey));
        expectStatus(401, () -> JedisManager.resolveSession(token));
        redis.setex(loggedIn.redisKey, 120, corrupt(proof));
        expectStatus(401, () -> JedisManager.resolveSession(token));
        redis.setex(loggedIn.redisKey, 120, proof);
        assertEquals(alice.pivId, JedisManager.resolveSession(token).pivId);
        redis.pexpire(loggedIn.redisKey, 0);
        expectStatus(401, () -> JedisManager.resolveSession(token));
    }

    @Test
    public void sessionRequiresAFullPivIdString() throws Exception {
        String token = UUID.randomUUID().toString();
        testKeys.add(Session.key(token));
        JSONObject identity = new JSONObject();
        identity.put("commonName", alice.commonName);
        identity.put("dodId", aliceDodId);
        SessionFixtures.storeIdentity(redis, token, identity);
        expectStatus(401, () -> JedisManager.resolveSession(token));
        identity.remove("dodId");
        identity.put("pivId", aliceDodId);
        SessionFixtures.storeIdentity(redis, token, identity);
        expectStatus(401, () -> JedisManager.resolveSession(token));
        identity.put("pivId", Long.valueOf(bob.pivId));
        SessionFixtures.storeIdentity(redis, token, identity);
        expectStatus(401, () -> JedisManager.resolveSession(token));
    }

    @Test
    public void newLoginRecoversPrivateLinksByVerifiedIdentity() throws Exception {
        String id = create(alice);
        String locator = DigestUtils.sha256Hex(id);
        String file = file(id);
        String tag = StorageCrypto.editorTag(alice.pivId);
        String wrapped = redis.hget(index(alice), locator);
        assertNotNull(wrapped);
        assertEquals(id, StorageCrypto.unwrapFileId(alice.pivId, locator, wrapped));
        assertThrows(IllegalStateException.class, () -> StorageCrypto.unwrapFileId(aliceDodId, locator, wrapped));
        assertThrows(IllegalStateException.class, () -> StorageCrypto.unwrapFileId(tag, locator, wrapped));
        assertThrows(IllegalStateException.class, () -> StorageCrypto.unwrapFileId(bob.pivId, locator, wrapped));
        String sessionValue = redis.get(alice.redisKey);
        assertFalse(sessionValue.contains(alice.pivId));
        assertFalse(sessionValue.contains(alice.commonName));
        assertTtlNear(RETENTION_SECONDS, file, index(alice));
        assertFalse(redis.exists("file:" + id));
        assertFalse(redis.exists("editor:" + alice.pivId + ":files"));
        assertFalse(tag.equals(alice.pivId) || tag.equals(DigestUtils.sha256Hex(alice.pivId)));
        assertEquals(new HashSet<>(Arrays.asList("visibility", "data", "editor:" + tag)), redis.hkeys(file));
        assertEquals(Collections.singleton(locator), redis.hkeys(index(alice)));
        assertFalse(wrapped.contains(id));
        assertFalse(redis.hget(file, "data").contains("folders"));

        redis.set(alice.redisKey, redis.get(bob.redisKey));
        expectStatus(401, () -> JedisManager.list(alice));
        expectStatus(401, () -> JedisManager.readCiphertext(id, alice));
        redis.del(alice.redisKey);
        expectStatus(401, () -> JedisManager.list(alice));
        Session renewed = login(alice.pivId, "Updated display name");
        assertEquals(Collections.singletonList(id), JedisManager.list(renewed));
        String original = JedisManager.readCiphertext(id, renewed);
        assertEquals(database.toJSONString(), JedisManager.open(id, original).toJSONString());
        String digest = JedisManager.save(id, renewed, original, database);
        String saved = JedisManager.readCiphertext(id, renewed);
        assertNotEquals(original, saved);
        assertEquals(DigestUtils.sha256Hex(saved), digest);
        expectStatus(409, () -> JedisManager.save(id, renewed, original, database));
        assertEquals(saved, JedisManager.readCiphertext(id, renewed));

        Session otherPersona = login(aliceDodId + "117005", alice.commonName);
        testKeys.add(index(otherPersona));
        String otherId = create(otherPersona);
        assertEquals(Collections.singletonList(otherId), JedisManager.list(otherPersona));
        assertEquals(Collections.singletonList(id), JedisManager.list(renewed));
        assertThrows(IllegalStateException.class, () -> StorageCrypto.unwrapFileId(otherPersona.pivId, locator, wrapped));
        expectStatus(403, () -> JedisManager.readCiphertext(id, otherPersona));
        expectStatus(403, () -> JedisManager.readCiphertext(otherId, renewed));
        expectStatus(403, () -> JedisManager.save(id, otherPersona, saved, database));
        expectStatus(403, () -> JedisManager.delete(id, otherPersona));
        expectStatus(400, () -> JedisManager.removeEditor(id, renewed, aliceDodId));

        expectStatus(401, () -> JedisManager.readCiphertext(id, null));
        expectStatus(403, () -> JedisManager.readCiphertext(id, bob));
        expectStatus(403, () -> JedisManager.save(id, bob, original, database));
        expectStatus(403, () -> JedisManager.delete(id, bob));
        // A saved link does not grant file access. Listing prunes stale entries.
        redis.hset(index(bob), locator, wrapped);
        assertTrue(JedisManager.list(bob).isEmpty());
        assertFalse(redis.hexists(index(bob), locator));
    }

    @Test
    public void linksAndFileContentsAreBoundToTheirEditorAndFile() {
        String first = create(alice);
        String second = create(alice);
        String locator = DigestUtils.sha256Hex(first);
        String otherLocator = DigestUtils.sha256Hex(second);
        String wrapped = redis.hget(index(alice), locator);
        String original = JedisManager.readCiphertext(first, alice);
        String secondCiphertext = JedisManager.readCiphertext(second, alice);

        assertThrows(IllegalStateException.class, () -> JedisManager.open(second, original));
        assertThrows(IllegalStateException.class, () -> JedisManager.open(first, corrupt(original)));
        assertEquals(database.toJSONString(), JedisManager.open(second, secondCiphertext).toJSONString());
        redis.hset(index(alice), otherLocator, wrapped);
        assertThrows(IllegalStateException.class, () -> JedisManager.list(alice));
        redis.hset(index(alice), otherLocator, StorageCrypto.wrapFileId(alice.pivId, second));
        redis.hset(index(alice), locator, corrupt(wrapped));
        assertThrows(IllegalStateException.class, () -> JedisManager.list(alice));
        redis.hset(index(alice), locator, wrapped);

        // Seed a second editor membership to exercise shared-file removal.
        String bobTag = StorageCrypto.editorTag(bob.pivId);
        redis.hset(file(first), "editor:" + bobTag, "1");
        redis.hset(index(bob), locator, wrapped);
        assertThrows(IllegalStateException.class, () -> JedisManager.list(bob));
        String bobWrap = StorageCrypto.wrapFileId(bob.pivId, first);
        assertNotEquals(wrapped, bobWrap);
        redis.hset(index(bob), locator, bobWrap);
        assertEquals(Collections.singletonList(first), JedisManager.list(bob));
        JedisManager.removeEditor(first, alice, alice.pivId);
        expectStatus(403, () -> JedisManager.readCiphertext(first, alice));
        assertFalse(redis.hexists(index(alice), locator));
        assertEquals(original, JedisManager.readCiphertext(first, bob));
        JedisManager.removeEditor(first, bob, bob.pivId);
        assertFalse(redis.exists(file(first)));
        assertFalse(redis.hexists(index(bob), locator));
    }

    @Test
    public void publicFileNeedsOnlyItsLinkAndExpiredPrivateFilesDisappear() {
        String publicId = create(null);
        String ciphertext = JedisManager.readCiphertext(publicId, null);
        assertEquals(database.toJSONString(), JedisManager.open(publicId, ciphertext).toJSONString());
        assertEquals(ciphertext, JedisManager.readCiphertext(publicId, alice));
        assertTrue(JedisManager.list(alice).isEmpty());
        assertFalse(redis.exists("file:" + publicId));
        JedisManager.delete(publicId, null);
        expectStatus(404, () -> JedisManager.readCiphertext(publicId, null));

        String privateId = create(bob);
        String original = JedisManager.readCiphertext(privateId, bob);
        redis.pexpire(file(privateId), 0);
        expectStatus(404, () -> JedisManager.save(privateId, bob, original, database));
        assertFalse(redis.exists(file(privateId)));
        assertTrue(JedisManager.list(bob).isEmpty());
        assertFalse(redis.hexists(index(bob), DigestUtils.sha256Hex(privateId)));
    }

    @Test
    public void openingDownloadingAndSavingRenewFileAndEditorRetention() throws Exception {
        String ownerToken = UUID.randomUUID().toString();
        Session owner = SessionFixtures.login(redis, ownerToken, alice.pivId, alice.commonName);
        testKeys.add(owner.redisKey);
        String otherPersonaToken = UUID.randomUUID().toString();
        Session otherPersona = SessionFixtures.login(redis, otherPersonaToken, aliceDodId + "117005", alice.commonName);
        testKeys.add(otherPersona.redisKey);
        String privateId = create(owner);
        String file = file(privateId);
        String query = "fileUUID=" + privateId;
        String guestId = create(null);
        String guestFile = file(guestId);
        assertTtlNear(RETENTION_SECONDS, file, guestFile, index(alice));

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/file", Api.route("/file", "POST", false, new HttpFileHandler()));
        server.createContext("/download", Api.route("/download", "GET", false, new HttpDownloadHandler()));
        server.createContext("/edit", Api.route("/edit", "POST", false, new HttpEditHandler()));
        server.start();
        try {
            shortenExpiry(file, index(alice));
            assertEquals(Collections.singletonList(privateId), JedisManager.list(owner));
            expectStatus(403, () -> JedisManager.readCiphertext(privateId, bob));
            request(server, "/download?" + query, null, null, 401);
            request(server, "/file", query + "&type=0", otherPersonaToken, 403);
            request(server, "/download?" + query, null, otherPersonaToken, 403);
            request(server, "/file", query + "&type=3&typeData=invalid", ownerToken, 400);
            request(server, "/edit", query + "&editScope=0&editOp=2&baseDigest=stale", ownerToken, 409);
            assertTtlNear(60, file, index(alice));

            // Activity by either editor must keep the other editor's saved link alive too.
            String bobTag = StorageCrypto.editorTag(bob.pivId);
            redis.hset(file, "editor:" + bobTag, "1");
            redis.hset(index(bob), StorageCrypto.fileLocator(privateId), StorageCrypto.wrapFileId(bob.pivId, privateId));
            shortenExpiry(index(bob));
            request(server, "/file", query + "&type=0", ownerToken, 200);
            assertTtlNear(RETENTION_SECONDS, file, index(alice), index(bob));

            shortenExpiry(file, index(alice), index(bob));
            request(server, "/download?" + query, null, ownerToken, 200);
            assertTtlNear(RETENTION_SECONDS, file, index(alice), index(bob));

            String original = redis.hget(file, "data");
            shortenExpiry(file, index(alice), index(bob));
            JedisManager.save(privateId, owner, original, database);
            assertTtlNear(RETENTION_SECONDS, file, index(alice), index(bob));

            shortenExpiry(guestFile);
            request(server, "/file", "fileUUID=" + guestId + "&type=0", null, 200);
            assertTtlNear(RETENTION_SECONDS, guestFile);
            shortenExpiry(guestFile);
            request(server, "/download?fileUUID=" + guestId, null, null, 200);
            assertTtlNear(RETENTION_SECONDS, guestFile);
        } finally {
            server.stop(0);
        }
    }

    private void shortenExpiry(String... keys) {
        for (String key : keys) assertEquals(1L, redis.expire(key, 60));
    }

    private void assertTtlNear(long expected, String... keys) {
        for (String key : keys) {
            long ttl = redis.ttl(key);
            assertTrue("Expected " + expected + " seconds for " + key + ", got " + ttl,
                    ttl >= expected - 10 && ttl <= expected);
        }
    }

    private static void request(HttpServer server, String path, String form, String token, int status) throws Exception {
        URL url = new URL("http://127.0.0.1:" + server.getAddress().getPort() + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(15000);
        try {
            if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
            if (form != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream body = conn.getOutputStream()) {
                    body.write(form.getBytes(StandardCharsets.UTF_8));
                }
            }
            assertEquals(path, status, conn.getResponseCode());
            if (status == 200 && path.startsWith("/download")) {
                assertEquals("application/msaccess", conn.getContentType());
                try (InputStream body = conn.getInputStream()) {
                    byte[] bytes = new byte[8192];
                    int size = 0, count;
                    while ((count = body.read(bytes)) != -1) size += count;
                    assertEquals(conn.getContentLength(), size);
                    assertTrue(size > 0);
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String corrupt(String encoded) {
        int pos = encoded.length() / 2;
        return encoded.substring(0, pos) + (encoded.charAt(pos) == 'A' ? 'B' : 'A') + encoded.substring(pos + 1);
    }

    private static void expectStatus(int status, Runnable action) {
        Api.Error error = assertThrows(Api.Error.class, action::run);
        assertEquals(status, error.status);
    }
}

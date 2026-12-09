package com.ansonliu.navfit99;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public final class JedisManager {
    private static final String FILE_SCRIPT = script("/navfit-file.lua");
    private static final String LIST_SCRIPT = script("/navfit-list.lua");
    private static final JedisPool pool = new JedisPool(new JedisPoolConfig(), redisURI());

    private static URI redisURI() {
        try {
            return URI.create(System.getenv("REDIS_URL"));
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Invalid Redis configuration");
        }
    }

    private static String script(String path) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                JedisManager.class.getResourceAsStream(path), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        } catch (Exception ex) {
            throw new IllegalStateException("Could not load Redis script", ex);
        }
    }

    static Session resolveSession(String token) {
        String key;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            key = "session:" + Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
        try (Jedis jedis = pool.getResource()) {
            List<String> fields = jedis.hmget(key, "dodId", "commonName");
            String dodId = fields.get(0);
            String commonName = fields.get(1);
            if (dodId == null || !dodId.matches("[0-9]{10}") || commonName == null || commonName.trim().isEmpty()) {
                throw new Api.Error(401);
            }
            return new Session(key, dodId, commonName);
        }
    }

    static List<String> list(Session actor) {
        try (Jedis jedis = pool.getResource()) {
            List<?> result = checked(jedis.eval(LIST_SCRIPT,
                    Arrays.asList(actor.redisKey, "editor:" + actor.dodId + ":files"),
                    Collections.singletonList(actor.dodId)));
            List<String> files = new ArrayList<>();
            for (int i = 1; i < result.size(); i++) {
                files.add((String) result.get(i));
            }
            return files;
        }
    }

    static String create(NavFitDatabase database, Session actor) {
        String id = UUID.randomUUID().toString();
        file("create", id, actor, encrypt(id, database), "");
        return id;
    }

    static String readCiphertext(String id, Session actor) {
        return (String) file("read", id, actor, "", "").get(1);
    }

    static NavFitDatabase open(String id, String ciphertext) {
        String json = Encryptor.decrypt(encryptionKey(), Encryptor.padTrimString(id, 16), ciphertext);
        if (json == null) throw new IllegalStateException("Cannot read stored NAVFIT");
        return NavFitManagement.getNavFitDatabaseFromString(json);
    }

    static void save(String id, Session actor, String original, NavFitDatabase database) {
        file("save", id, actor, encrypt(id, database), original);
    }

    static void delete(String id, Session actor) {
        file("delete", id, actor, "", "");
    }

    static void removeEditor(String id, Session actor, String editor) {
        if (!editor.matches("[0-9]{10}")) throw new Api.Error(400);
        file("removeEditor", id, actor, editor, "");
    }

    private static String encryptionKey() {
        String key = System.getenv("NAVFIT_AES_KEY");
        if (key == null || key.isEmpty()) throw new IllegalStateException("Missing file encryption key");
        return Encryptor.padTrimString(key, 16);
    }

    private static String encrypt(String id, NavFitDatabase database) {
        String data = Encryptor.encrypt(encryptionKey(), Encryptor.padTrimString(id, 16), database.toJSONString());
        if (data == null) throw new IllegalStateException("Cannot encrypt NAVFIT");
        return data;
    }

    private static List<?> file(String op, String id, Session actor, String payload, String original) {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new Api.Error(400);
        }
        try (Jedis jedis = pool.getResource()) {
            return checked(jedis.eval(FILE_SCRIPT,
                    Arrays.asList("file:" + id, actor == null ? "session:anonymous" : actor.redisKey),
                    Arrays.asList(op, actor == null ? "" : actor.dodId, id, payload, original)));
        }
    }

    private static List<?> checked(Object reply) {
        List<?> result = (List<?>) reply;
        int status = ((Number) result.get(0)).intValue();
        if (status != 200) throw new Api.Error(status);
        return result;
    }
}

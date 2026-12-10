package com.ansonliu.navfit99;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
        try (Jedis jedis = pool.getResource()) {
            return Session.resolve(token, jedis);
        }
    }

    static List<String> list(Session actor) {
        String editorTag = StorageCrypto.editorTag(actor.pivId);
        try (Jedis jedis = pool.getResource()) {
            List<?> result = checked(jedis.eval(LIST_SCRIPT,
                    Arrays.asList(actor.redisKey, "editor:" + editorTag + ":files"),
                    Arrays.asList(actor.proof, editorTag)));
            List<String> files = new ArrayList<>();
            for (int i = 1; i < result.size(); i += 2) {
                files.add(StorageCrypto.unwrapFileId(actor.pivId, (String) result.get(i), (String) result.get(i + 1)));
            }
            return files;
        }
    }

    static String create(NavFitDatabase database, Session actor) {
        String id = UUID.randomUUID().toString();
        file("create", id, actor, StorageCrypto.encryptFile(id, database.toJSONString()), "");
        return id;
    }

    static String readCiphertext(String id, Session actor) {
        return (String) file("read", id, actor, "", "").get(1);
    }

    static void renewRetention(String id, Session actor) {
        file("renewRetention", id, actor, "", "");
    }

    static NavFitDatabase open(String id, String ciphertext) {
        return NavFitManagement.getNavFitDatabaseFromString(StorageCrypto.decryptFile(id, ciphertext));
    }

    static String digest(String ciphertext) {
        return org.apache.commons.codec.digest.DigestUtils.sha256Hex(ciphertext);
    }

    static String save(String id, Session actor, String original, NavFitDatabase database) {
        String updated = StorageCrypto.encryptFile(id, database.toJSONString());
        file("save", id, actor, updated, original);
        return digest(updated);
    }

    static void delete(String id, Session actor) {
        file("delete", id, actor, "", "");
    }

    static void removeEditor(String id, Session actor, String editorPivId) {
        if (editorPivId == null || !editorPivId.matches("[0-9]{16}")) throw new Api.Error(400);
        file("removeEditor", id, actor, StorageCrypto.editorTag(editorPivId), "");
    }

    private static List<?> file(String op, String id, Session actor, String payload, String original) {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new Api.Error(400);
        }
        String locator = StorageCrypto.fileLocator(id);
        String editorTag = actor == null ? "" : StorageCrypto.editorTag(actor.pivId);
        String wrappedId = actor != null && op.equals("create") ? StorageCrypto.wrapFileId(actor.pivId, id) : "";
        try (Jedis jedis = pool.getResource()) {
            return checked(jedis.eval(FILE_SCRIPT,
                    Arrays.asList("file:" + locator, actor == null ? "" : actor.redisKey),
                    Arrays.asList(op, actor == null ? "" : actor.proof, editorTag, locator, payload, original, wrappedId)));
        }
    }

    private static List<?> checked(Object reply) {
        List<?> result = (List<?>) reply;
        int status = ((Number) result.get(0)).intValue();
        if (status != 200) throw new Api.Error(status);
        return result;
    }
}

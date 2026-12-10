package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;
import org.junit.Test;
import static org.junit.Assert.*;

public class HttpDownloadHandlerTest {
    @Test
    public void concurrentDownloadsAreIndependentAndPartialFilesAreRemoved() throws Exception {
        Map<String, Path> files = new ConcurrentHashMap<>();
        Set<String> renewed = ConcurrentHashMap.newKeySet();
        CountDownLatch bothWriting = new CountDownLatch(2);
        CountDownLatch finished = new CountDownLatch(3);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        ExecutorService clients = Executors.newFixedThreadPool(2);
        server.setExecutor(workers);
        server.createContext("/", exchange -> {
            String name = exchange.getRequestURI().getPath().substring(1);
            JSONObject empty = new JSONObject();
            empty.put("folders", new JSONArray());
            empty.put("reports", new JSONArray());
            NavFitDatabase database = new NavFitDatabase(empty) {
                @Override
                void writeTo(Path path) throws IOException, SQLException {
                    files.put(name, path);
                    Files.write(path, name.getBytes(StandardCharsets.UTF_8));
                    if ("partial".equals(name)) {
                        throw new SQLException("Simulated row write failure");
                    }
                    bothWriting.countDown();
                    try {
                        if (!bothWriting.await(10, TimeUnit.SECONDS)) {
                            throw new IOException("Downloads did not overlap");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException(ex);
                    }
                }
            };
            try {
                HttpDownloadHandler.sendDownload(exchange, name, database, () -> renewed.add(name));
            } finally {
                exchange.close();
                finished.countDown();
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            String firstId = UUID.randomUUID().toString();
            String secondId = UUID.randomUUID().toString();
            Future<String> one = clients.submit(() -> request(port, firstId, true));
            Future<String> two = clients.submit(() -> request(port, secondId, true));
            assertEquals(firstId, one.get(15, TimeUnit.SECONDS));
            assertEquals(secondId, two.get(15, TimeUnit.SECONDS));
            JSONObject error = (JSONObject) JSONValue.parse(request(port, "partial", false));
            assertEquals(-1L, error.get("Status"));
            assertTrue(finished.await(10, TimeUnit.SECONDS));
            assertTrue(renewed.contains(firstId));
            assertTrue(renewed.contains(secondId));
            assertFalse(renewed.contains("partial"));
            assertNotEquals(files.get(firstId), files.get(secondId));
            for (Path path : files.values()) {
                assertFalse("Expected the temporary export to be deleted", Files.exists(path));
            }
        } finally {
            server.stop(0);
            workers.shutdownNow();
            clients.shutdownNow();
        }
    }

    private static String request(int port, String name, boolean attachment) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + port + "/" + name).openConnection();
        connection.setReadTimeout(15000);
        try {
            assertEquals(200, connection.getResponseCode());
            if (attachment) {
                assertEquals("application/msaccess", connection.getContentType());
                assertEquals("attachment; filename=\"" + name + ".accdb\"", connection.getHeaderField("Content-Disposition"));
                assertEquals(name.length(), connection.getContentLength());
            } else {
                assertTrue(connection.getContentType().startsWith("application/json"));
                assertNull(connection.getHeaderField("Content-Disposition"));
            }
            try (BufferedReader body = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                return body.readLine();
            }
        } finally {
            connection.disconnect();
        }
    }
}

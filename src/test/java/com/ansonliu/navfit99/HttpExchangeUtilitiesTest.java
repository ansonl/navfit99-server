package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;

public class HttpExchangeUtilitiesTest {
    @Test
    public void decodesFormAndQueryComponentsOnce() throws Exception {
        String encoded = "editorID=R%26D%3DQA+%2B+%2526&text=a=b&authToken=demo&bare&empty=";
        Map<String, String> expected = new HashMap<>();
        expected.put("editorID", "R&D=QA + %26");
        expected.put("text", "a=b");
        expected.put("authToken", "demo");

        AtomicReference<List<Map<String, String>>> actual = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            actual.set(Arrays.asList(
                    HttpExchangeUtilities.getRequestBodyMapFromHttpExchange(exchange),
                    HttpExchangeUtilities.getRequestURLParamsFromHttpExchange(exchange)));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            URL endpoint = new URL("http://127.0.0.1:" + server.getAddress().getPort() + "/?" + encoded);
            HttpURLConnection connection = (HttpURLConnection) endpoint.openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            try {
                try (OutputStream body = connection.getOutputStream()) {
                    body.write(encoded.getBytes(StandardCharsets.UTF_8));
                }
                assertEquals(204, connection.getResponseCode());
                assertEquals(Arrays.asList(expected, expected), actual.get());
            } finally {
                connection.disconnect();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void splitQueryPreservesRepeatedValuesAndDecodesOnce() throws Exception {
        URI uri = URI.create("/?editorID=R%26D&editorID=Group%3DQA&editorID=%2526");
        assertEquals(Arrays.asList("R&D", "Group=QA", "%26"), HttpFileHandler.splitQuery(uri).get("editorID"));
        assertEquals(Collections.emptyMap(), HttpFileHandler.splitQuery(URI.create("/")));
    }
}

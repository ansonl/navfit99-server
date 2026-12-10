package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.json.simple.JSONObject;
import redis.clients.jedis.exceptions.JedisException;

final class Api {
    interface Endpoint {
        void handle(HttpExchange exchange, Session session) throws IOException;
    }

    static final class Error extends RuntimeException {
        final int status;
        Error(int status) {
            this.status = status;
        }
    }

    static HttpHandler route(String path, String method, boolean loginRequired, Endpoint handler) {
        return route(path, method, exchange -> {
            String token = bearerToken(exchange.getRequestHeaders().get("Authorization"));
            if (token == null && loginRequired) throw new Error(401);
            Session session = token == null ? null : JedisManager.resolveSession(token);
            rejectLegacyCredentials(HttpExchangeUtilities.getRequestURLParamsFromHttpExchange(exchange), session);
            handler.handle(exchange, session);
        });
    }

    static HttpHandler route(String path, String method, HttpHandler handler) {
        return exchange -> {
            try {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Authorization, Content-Type");
                exchange.getResponseHeaders().set("Access-Control-Allow-Methods", method + ", OPTIONS");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                if (!path.equals(exchange.getRequestURI().getPath())) throw new Error(404);
                if ("OPTIONS".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                if (!method.equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Allow", method + ", OPTIONS");
                    throw new Error(405);
                }
                handler.handle(exchange);
            } catch (Error error) {
                if (error.status == 401) exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                json(exchange, error.status, failure(message(error.status)));
            } catch (IllegalArgumentException ex) {
                json(exchange, 400, failure("Invalid request."));
            } catch (JedisException ex) {
                json(exchange, 503, failure("Storage temporarily unavailable."));
            } catch (RuntimeException ex) {
                json(exchange, 500, failure("Unable to process request."));
            } finally {
                exchange.close();
            }
        };
    }

    static String bearerToken(List<String> headers) {
        if (headers == null) return null;
        if (headers.size() != 1) throw new Error(401);
        String header = headers.get(0);
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)) throw new Error(401);
        String token = header.substring(7);
        if (!token.matches("[A-Za-z0-9._~+/-]+=*")) throw new Error(401);
        return token;
    }

    static Map<String,String> form(HttpExchange exchange, Session session) {
        Map<String,String> fields = HttpExchangeUtilities.getRequestBodyMapFromHttpExchange(exchange);
        rejectLegacyCredentials(fields, session);
        return fields;
    }

    static void rejectLegacyCredentials(Map<String,String> fields, Session session) {
        if (session == null && (fields.containsKey("editorID") || fields.containsKey("authToken") || fields.containsKey("token"))) {
            throw new Error(401);
        }
    }

    private static String message(int status) {
        switch (status) {
            case 401: return "Sign in required.";
            case 403: return "Access denied.";
            case 404: return "NAVFIT or route not found.";
            case 405: return "Method not allowed.";
            case 409: return "NAVFIT changed. Reopen it and retry.";
            default: return "Invalid request.";
        }
    }

    static String failure(String message) {
        return new JSONResponse(-1, message, null, null).toJSONString();
    }

    static void ok(HttpExchange exchange, String message, Object data) throws IOException {
        ok(exchange, message, data, null);
    }

    static void ok(HttpExchange exchange, String message, Object data, String digest) throws IOException {
        json(exchange, 200, new JSONResponse(0, message, data, digest).toJSONString());
    }

    static void uptime(HttpExchange exchange) throws IOException {
        long seconds = TimeUnit.MILLISECONDS.toSeconds(ManagementFactory.getRuntimeMXBean().getUptime());
        send(exchange, 200, "text/plain", Long.toString(seconds));
    }

    static void me(HttpExchange exchange, Session session) throws IOException {
        JSONObject profile = new JSONObject();
        profile.put("pivId", session.pivId);
        profile.put("commonName", session.commonName);
        json(exchange, 200, profile.toJSONString());
    }

    static void json(HttpExchange exchange, int status, String json) throws IOException {
        send(exchange, status, "application/json", json);
    }

    private static void send(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        byte[] response = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.sendResponseHeaders(status, response.length);
        try (OutputStream body = exchange.getResponseBody()) {
            body.write(response);
        }
    }
}

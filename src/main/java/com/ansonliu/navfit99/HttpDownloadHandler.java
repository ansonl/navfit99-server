package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;


public class HttpDownloadHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        String id = HttpExchangeUtilities.getRequestURLParamsFromHttpExchange(exchange).get(Constants.fileUUIDKey);
        String ciphertext = JedisManager.readCiphertext(id, session);
        sendDownload(exchange, id, JedisManager.open(id, ciphertext), () -> JedisManager.renewRetention(id, session));
    }

    static void sendDownload(HttpExchange exchange, String fileUUID, NavFitDatabase database,
                             Runnable renewRetention) throws IOException {
        Path tempFile = null;
        try {
            long size;
            try {
                tempFile = Files.createTempFile("navfit-export-", "." + Constants.dbExtension);
                database.writeTo(tempFile);
                size = Files.size(tempFile);
            } catch (IOException | SQLException ex) {
                sendError(exchange, "Could not create the NAVFIT database for download.");
                return;
            }

            renewRetention.run();
            exchange.getResponseHeaders().set("Content-Type", "application/msaccess");
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fileUUID + "." + Constants.dbExtension + "\"");
            exchange.sendResponseHeaders(200, size);
            try (OutputStream body = exchange.getResponseBody()) {
                Files.copy(tempFile, body);
            }
        } finally {
            if (tempFile != null) {
                Files.deleteIfExists(tempFile);
            }
        }
    }

    private static void sendError(HttpExchange exchange, String message) throws IOException {
        String json = new JSONResponse(-1, message, null, null).toJSONString();
        byte[] response = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, response.length);
        try (OutputStream body = exchange.getResponseBody()) {
            body.write(response);
        }
    }
}

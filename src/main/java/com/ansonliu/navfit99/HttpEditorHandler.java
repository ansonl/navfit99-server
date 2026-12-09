package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;

public class HttpEditorHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        Api.ok(exchange, null, JedisManager.list(session));
    }
}

package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;

public class HttpNewFileHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        Api.form(exchange, session);
        NavFitDatabase database;
        try {
            database = new NavFitDatabase(Constants.nf98aEmptyWithRootName);
        } catch (NavFit99FatalException ex) {
            throw new Api.Error(500);
        }
        Api.ok(exchange, JedisManager.create(database, session), null);
    }
}

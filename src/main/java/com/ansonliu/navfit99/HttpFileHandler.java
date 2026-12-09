package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.*;

public class HttpFileHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        Map<String,String> fields = Api.form(exchange, session);
        String id = fields.get(Constants.fileUUIDKey);
        int type = Integer.parseInt(fields.get(Constants.typeKey));
        NavFitDatabase database = JedisManager.open(id, JedisManager.readCiphertext(id, session));
        Object result;
        switch (type) {
            case 1: result = database.createFixedFoldersMap(); break;
            case 2: result = database.createFixedReportsMap(); break;
            case 3: result = database.createReportsForFolderIDMap(Integer.valueOf(fields.get(Constants.typeDataKey))); break;
            default: result = database;
        }
        Api.ok(exchange, null, result);
    }

  public static Map<String, List<String>> splitQuery(URI url) throws UnsupportedEncodingException {
	  final Map<String, List<String>> query_pairs = new LinkedHashMap<String, List<String>>();
	  final String rawQuery = url.getRawQuery();
	  if (rawQuery == null || rawQuery.isEmpty()) {
	    return query_pairs;
	  }
	  final String[] pairs = rawQuery.split("&");
	  for (String pair : pairs) {
	    final int idx = pair.indexOf("=");
	    final String key = idx > 0 ? URLDecoder.decode(pair.substring(0, idx), "UTF-8") : pair;
	    if (!query_pairs.containsKey(key)) {
	      query_pairs.put(key, new LinkedList<String>());
	    }
	    final String value = idx > 0 && pair.length() > idx + 1 ? URLDecoder.decode(pair.substring(idx + 1), "UTF-8") : null;
	    query_pairs.get(key).add(value);
	  }
	  return query_pairs;
	}
}

package com.ansonliu.navfit99;

import java.sql.*;
import java.io.*;
import java.util.*;
import java.lang.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.json.simple.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import org.apache.commons.fileupload.FileItem;


public class HttpExchangeUtilities {
	private static final String cookieHeader = "Cookie";
	

	public static Map<String, String> getCookieMapFromHTTPExchange(HttpExchange t) {
		Map<String, String> cookieMap = new HashMap<String, String>();

		// Testing getting cookies...
		if ( t.getRequestHeaders().get("Cookie") != null ) {
		  for (String cookieHeader : t.getRequestHeaders().get("Cookie") ) {
		      for (String cookieKVPair : cookieHeader.split(";")) {
		      	int i = 0;
		      	String keyBuf = null;
		      	for (String cookieKVAlternating: cookieKVPair.split("=")) {
		      		if (i % 2 == 0)
		      			keyBuf = cookieKVAlternating.trim();
		      		else
		      			cookieMap.put(keyBuf, cookieKVAlternating.trim());

		      		i += 1;
		      	}
		      }
		  }
		}

		/*
		//Print out Map for debugging
		for (Map.Entry<String, String> entry : cookieMap.entrySet()) {
		  String key = entry.getKey();
		  String value = entry.getValue();
		  System.out.println(String.format("%s %s", key, value));
		}
		 */

		return cookieMap;
	}

	public static Map<String, String> getRequestBodyMapFromFileItemList(List<FileItem> results) {
		Map<String, String> bodyMap = new HashMap<String, String>();

		for (FileItem item : results) {
	    // Process a regular form field
	    if (item.isFormField()) {
	      String name = item.getFieldName();
	      String value = item.getString();
	      //System.out.println(String.format("Found form field %s %s", name, value));
	    	bodyMap.put(name, value);
	    }
	  }
	  return bodyMap;

	    /*
	    if (!item.isFormField()) {
        String fieldName = item.getFieldName();
        String fileName = item.getName();
        String contentType = item.getContentType();
        boolean isInMemory = item.isInMemory();
        long sizeInBytes = item.getSize();

        FileItem fi = item;
      }
       */
	}

	public static Map<String, String> getRequestBodyMapFromHttpExchange(HttpExchange exchange) {
		BufferedReader body = new BufferedReader(
				new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8));
		return parseFormParameters(body.lines().collect(Collectors.joining("\n")));
	}

	public static Map<String, String> getRequestURLParamsFromHttpExchange(HttpExchange exchange) {
		return parseFormParameters(exchange.getRequestURI().getRawQuery());
	}

	private static Map<String, String> parseFormParameters(String encoded) {
		Map<String, String> parameters = new HashMap<>();
		if (encoded == null || encoded.isEmpty()) {
			return parameters;
		}
		try {
			for (String pair : encoded.split("&")) {
				int separator = pair.indexOf('=');
				// Empty optional fields represent omitted credentials on public files.
				if (separator < 1 || separator == pair.length() - 1) {
					continue;
				}
				String name = URLDecoder.decode(pair.substring(0, separator), "UTF-8");
				String value = URLDecoder.decode(pair.substring(separator + 1), "UTF-8");
				parameters.put(name, value);
			}
		} catch (UnsupportedEncodingException ex) {
			throw new AssertionError(ex); // UTF-8 is required on every Java runtime.
		}
		return parameters;
	}
}

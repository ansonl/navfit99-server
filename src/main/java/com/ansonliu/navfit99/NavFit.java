package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;

public class NavFit {
    public static void main(String[] args) throws IOException {
        StorageCrypto.validateConfiguration();
        HttpServer server = HttpServer.create(new InetSocketAddress(Integer.parseInt(System.getenv("PORT"))), 0);
        server.createContext("/uptime", Api.route("/uptime", "GET", Api::uptime));
        server.createContext("/me", Api.route("/me", "GET", true, Api::me));
        server.createContext("/editor", Api.route("/editor", "POST", true, new HttpEditorHandler()));
        server.createContext("/newFile", Api.route("/newFile", "POST", false, new HttpNewFileHandler()));
        server.createContext("/file", Api.route("/file", "POST", false, new HttpFileHandler()));
        server.createContext("/edit", Api.route("/edit", "POST", false, new HttpEditHandler()));
        server.createContext("/upload", Api.route("/upload", "POST", false, new HttpUploadHandler()));
        server.createContext("/download", Api.route("/download", "GET", false, new HttpDownloadHandler()));
        server.start();
    }
}

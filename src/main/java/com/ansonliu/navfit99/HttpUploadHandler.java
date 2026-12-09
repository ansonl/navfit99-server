package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.FileUploadException;
import org.apache.commons.fileupload.RequestContext;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.commons.fileupload.servlet.ServletFileUpload;

public class HttpUploadHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        ServletFileUpload upload = new ServletFileUpload(new DiskFileItemFactory());
        List<FileItem> items;
        try {
            items = upload.parseRequest(new RequestContext() {
                public String getCharacterEncoding() { return "UTF-8"; }
                public int getContentLength() { return -1; }
                public String getContentType() { return exchange.getRequestHeaders().getFirst("Content-Type"); }
                public InputStream getInputStream() { return exchange.getRequestBody(); }
            });
        } catch (FileUploadException ex) {
            throw new Api.Error(400);
        }
        try {
            Api.rejectLegacyCredentials(HttpExchangeUtilities.getRequestBodyMapFromFileItemList(items), session);
            for (FileItem item : items) {
                if (item.isFormField()) continue;
                Path temp = Files.createTempFile("navfit-import-", ".accdb");
                try {
                    try (InputStream contents = item.getInputStream()) {
                        Files.copy(contents, temp, StandardCopyOption.REPLACE_EXISTING);
                    }
                    NavFitDatabase database = new NavFitDatabase(temp);
                    Api.ok(exchange, JedisManager.create(database, session), null);
                    return;
                } catch (NavFit99FatalException ex) {
                    throw new Api.Error(400);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            throw new Api.Error(400);
        } finally {
            for (FileItem item : items) item.delete();
        }
    }
}

package com.ansonliu.navfit99;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.util.Map;

public class HttpEditHandler implements Api.Endpoint {
    @Override
    public void handle(HttpExchange exchange, Session session) throws IOException {
        Map<String,String> fields = Api.form(exchange, session);
        String id = fields.get(Constants.fileUUIDKey);
        int scope = Integer.parseInt(fields.get(Constants.editScopeKey));
        int operation = Integer.parseInt(fields.get(Constants.editOpKey));
        if (scope == 0 && operation == 3) {
            JedisManager.delete(id, session);
            Api.ok(exchange, "NavFit deleted.", null);
            return;
        }
        String original = JedisManager.readCiphertext(id, session);
        String baseDigest = fields.get("baseDigest");
        if (baseDigest != null && !baseDigest.equals(JedisManager.digest(original))) throw new Api.Error(409);
        NavFitDatabase database = JedisManager.open(id, original);
        String data = fields.get(Constants.newDatakey);
        boolean changed;
        switch (scope) {
            case 0:
                if (operation != 2) throw new Api.Error(400);
                database.replaceContents(NavFitManagement.parseObject(data));
                changed = true;
                break;
            case 1:
                Folder folder = NavFitManagement.getFolderFromString(data);
                if (folder.valueMap.get("FolderID") == null) throw new Api.Error(400);
                if (operation == 1 || operation == 2) {
                    changed = database.updateFolderForFolderID(folder);
                } else if (operation == 3) {
                    changed = database.deleteFolderForFolderID(Integer.valueOf(folder.valueMap.get("FolderID").toString()));
                } else throw new Api.Error(400);
                break;
            case 2:
                EvalFitRep report = NavFitManagement.getReportFromString(data);
                if (report.valueMap.get("ReportID") == null) throw new Api.Error(400);
                if (operation == 1 || operation == 2) {
                    changed = database.updateReportForReportID(report);
                } else if (operation == 3) {
                    changed = database.deleteReportForReportID(Integer.valueOf(report.valueMap.get("ReportID").toString()));
                } else throw new Api.Error(400);
                break;
            default:
                throw new Api.Error(400);
        }
        if (!changed) throw new Api.Error(400);
        String digest = JedisManager.save(id, session, original, database);
        Api.ok(exchange, "NAVFIT updated.", scope == 0 && baseDigest != null ? database : null, digest);
    }
}

package com.ansonliu.navfit99;

import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

public class NavFitManagement {
    private static JSONObject parseObject(String data) {
        Object parsed = data == null ? null : JSONValue.parse(data);
        if (!(parsed instanceof JSONObject)) throw new Api.Error(400);
        return (JSONObject) parsed;
    }

    public static NavFitDatabase getNavFitDatabaseFromString(String data) {
        return new NavFitDatabase(parseObject(data));
    }

    public static Folder getFolderFromString(String data) {
        return new Folder(parseObject(data));
    }

    public static EvalFitRep getReportFromString(String data) {
        return new EvalFitRep(parseObject(data));
    }
}

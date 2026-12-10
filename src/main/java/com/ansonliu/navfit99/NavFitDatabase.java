package com.ansonliu.navfit99;

import com.healthmarketscience.jackcess.Database;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import com.healthmarketscience.jackcess.Row;
import com.healthmarketscience.jackcess.Table;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Function;
import org.json.simple.JSONAware;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;

public class NavFitDatabase implements JSONAware {
    private final NavFitEdition edition;
    private final List<Folder> folders = new ArrayList<>();
    private final List<EvalFitRep> reports = new ArrayList<>();
    private final List<NavFitItem> summary = new ArrayList<>();

    NavFitDatabase(Path path) throws NavFit99FatalException {
        try (Database db = new DatabaseBuilder(path.toFile()).setReadOnly(true).open()) {
            db.setTimeZone(TimeZone.getTimeZone("UTC"));
            edition = NavFitEdition.fromAccess(db);
            for (Row row : db.getTable("Folders")) folders.add(new Folder(row));
            for (Row row : db.getTable("Reports")) reports.add(new EvalFitRep(row));
            for (Row row : db.getTable("Summary")) summary.add(new NavFitItem(row));
        } catch (IOException | IllegalArgumentException ex) {
            throw new NavFit99FatalException("Invalid or unsupported NAVFIT database");
        }
    }

    static NavFitDatabase newFile() throws NavFit99FatalException {
        NavFitDatabase database = new NavFitDatabase(NavFitEdition.V332.template.toPath());
        // The distributed design template includes an untyped dummy report.
        database.reports.clear();
        database.folders.get(0).valueMap.put("AutoSummary", true);
        return database;
    }

    public NavFitDatabase(JSONObject obj) {
        edition = NavFitEdition.fromJSON(obj.get("edition"));
        folders.addAll(readRows(obj.get("folders"), "Folders", Folder::new));
        reports.addAll(readRows(obj.get("reports"), "Reports", EvalFitRep::new));
        if (obj.containsKey("summary")) summary.addAll(readRows(obj.get("summary"), "Summary", NavFitItem::new));
    }

    private <T extends NavFitItem> List<T> readRows(Object raw, String table, Function<Map<?,?>,T> create) {
        if (!(raw instanceof List)) throw new IllegalArgumentException("Expected NAVFIT rows for " + table);
        List<T> result = new ArrayList<>();
        for (Object fields : (List<?>) raw) {
            if (!(fields instanceof Map)) throw new IllegalArgumentException("Expected NAVFIT fields");
            T item = create.apply((Map<?,?>) fields);
            checkFields(item, table);
            result.add(item);
        }
        return result;
    }

    private void checkFields(NavFitItem item, String table) {
        if (!edition.columns().get(table).containsAll(item.valueMap.keySet())) {
            throw new IllegalArgumentException("Unexpected " + table + " fields for " + edition.label);
        }
    }

    private static List<Map<String,Object>> rows(List<? extends NavFitItem> items) {
        List<Map<String,Object>> result = new ArrayList<>();
        for (NavFitItem item : items) result.add(item.valueMap);
        return result;
    }

    public List<Map<String,Object>> createFixedFoldersMap() { return rows(folders); }
    public List<Map<String,Object>> createFixedReportsMap() { return rows(reports); }

    public List<Map<String,Object>> createReportsForFolderIDMap(Integer folderID) {
        List<Map<String,Object>> result = new ArrayList<>();
        for (EvalFitRep report : reports) {
            Object parent = report.valueMap.get("Parent");
            if (parent == null) continue;
            String text = parent.toString().trim();
            if (folderID.toString().equals(text.substring(text.lastIndexOf(' ') + 1))) result.add(report.valueMap);
        }
        return result;
    }

    @Override
    public String toJSONString() {
        Map<String,Object> json = new LinkedHashMap<>();
        json.put("edition", edition.label);
        json.put("folders", rows(folders));
        json.put("reports", rows(reports));
        json.put("summary", rows(summary));
        return JSONValue.toJSONString(json);
    }

    private static int id(NavFitItem item, String field) {
        return Integer.parseInt(String.valueOf(item.valueMap.get(field)));
    }

    private static <T extends NavFitItem> T findByID(List<T> items, String field, int id) {
        for (T item : items) if (id(item, field) == id) return item;
        return null;
    }

    private AutoSummary automaticGroups() {
        return edition == NavFitEdition.V332 ? new AutoSummary(folders, reports) : null;
    }

    private void refreshGroups(AutoSummary before, String touchedReport) {
        if (before != null) automaticGroups().reconcile(before, touchedReport);
    }

    public boolean updateFolderForFolderID(Folder changes) {
        AutoSummary before = automaticGroups();
        updateFolder(changes);
        refreshGroups(before, null);
        return true;
    }

    private void updateFolder(Folder changes) {
        checkFields(changes, "Folders");
        Folder existing = findByID(folders, "FolderID", id(changes, "FolderID"));
        if (existing == null) folders.add(changes);
        else existing.valueMap.putAll(changes.valueMap);
    }

    public boolean updateReportForReportID(EvalFitRep changes) {
        AutoSummary before = automaticGroups();
        updateReport(changes);
        refreshGroups(before, String.valueOf(id(changes, "ReportID")));
        return true;
    }

    private void updateReport(EvalFitRep changes) {
        checkFields(changes, "Reports");
        EvalFitRep existing = findByID(reports, "ReportID", id(changes, "ReportID"));
        if (existing == null) {
            if (edition == NavFitEdition.V332) changes.valueMap.put("IsValidated", false);
            reports.add(changes);
        } else {
            // Only the official program can attest its validation. Preserve the flag on a no-op.
            changes.valueMap.remove("IsValidated");
            boolean changed = false;
            for (Map.Entry<String,Object> field : changes.valueMap.entrySet()) {
                Object before = existing.valueMap.get(field.getKey());
                Object after = field.getValue();
                if (!Objects.equals(before, after) && !(before instanceof Number && after instanceof Number &&
                        before.toString().equals(after.toString()))) changed = true;
            }
            existing.valueMap.putAll(changes.valueMap);
            if (edition == NavFitEdition.V332 && changed) existing.valueMap.put("IsValidated", false);
        }
    }

    public boolean deleteFolderForFolderID(Integer id) {
        if (findByID(folders, "FolderID", id) == null) return false;
        Set<String> removed = new HashSet<>();
        removed.add(id.toString());
        boolean added;
        do {
            added = false;
            for (Folder folder : folders) {
                if (removed.contains(String.valueOf(folder.valueMap.get("Parent")))) {
                    added |= removed.add(String.valueOf(folder.valueMap.get("FolderID")));
                }
            }
        } while (added);
        // All automatic groups are local to a folder. Removing an entire subtree cannot change a surviving group.
        folders.removeIf(f -> removed.contains(String.valueOf(f.valueMap.get("FolderID"))));
        reports.removeIf(r -> removed.contains(AutoSummary.parent(r.valueMap.get("Parent"))));
        return true;
    }

    public boolean deleteReportForReportID(Integer id) {
        AutoSummary before = automaticGroups();
        boolean changed = reports.removeIf(item -> id(item, "ReportID") == id);
        if (changed) refreshGroups(before, null);
        return changed;
    }

    void replaceContents(JSONObject obj) {
        AutoSummary before = automaticGroups();
        if (obj.containsKey("edition") && edition != NavFitEdition.fromJSON(obj.get("edition"))) {
            throw new IllegalArgumentException("This file uses a different NAVFIT edition");
        }
        List<Folder> submittedFolders = readRows(obj.get("folders"), "Folders", Folder::new);
        List<EvalFitRep> submittedReports = readRows(obj.get("reports"), "Reports", EvalFitRep::new);
        Set<Integer> folderIDs = new HashSet<>();
        for (Folder folder : submittedFolders) {
            if (!folderIDs.add(id(folder, "FolderID"))) throw new IllegalArgumentException("Duplicate folder ID");
            updateFolder(folder);
        }
        Set<Integer> reportIDs = new HashSet<>();
        for (EvalFitRep report : submittedReports) {
            if (!reportIDs.add(id(report, "ReportID"))) throw new IllegalArgumentException("Duplicate report ID");
            updateReport(report);
        }
        folders.removeIf(item -> !folderIDs.contains(id(item, "FolderID")));
        reports.removeIf(item -> !reportIDs.contains(id(item, "ReportID")));
        if (obj.containsKey("summary")) {
            List<NavFitItem> updated = readRows(obj.get("summary"), "Summary", NavFitItem::new);
            summary.clear();
            summary.addAll(updated);
        }
        refreshGroups(before, null);
    }

    void writeTo(Path destination) throws IOException, SQLException {
        // Write into the caller's private temporary file, preserving its permissions.
        try (OutputStream stream = Files.newOutputStream(destination)) {
            Files.copy(edition.template.toPath(), stream);
        }
        try (Database db = new DatabaseBuilder(destination.toFile()).open()) {
            db.setTimeZone(TimeZone.getTimeZone("UTC"));
            db.setAllowAutoNumberInsert(true);
            writeRows(db.getTable("Reports"), reports);
            writeRows(db.getTable("Folders"), folders);
            writeRows(db.getTable("Summary"), summary);
        } catch (IllegalArgumentException | java.time.DateTimeException | ArithmeticException ex) {
            throw new IOException("Invalid NAVFIT field", ex);
        }
    }

    private static void writeRows(Table table, List<? extends NavFitItem> items) throws IOException {
        Iterator<Row> existing = table.iterator();
        while (existing.hasNext()) {
            existing.next();
            existing.remove();
        }
        for (NavFitItem item : items) item.write(table);
    }
}

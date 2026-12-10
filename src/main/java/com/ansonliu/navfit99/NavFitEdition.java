package com.ansonliu.navfit99;

import com.healthmarketscience.jackcess.Column;
import com.healthmarketscience.jackcess.Database;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import com.healthmarketscience.jackcess.Table;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

enum NavFitEdition {
    LEGACY("legacy", "reference/NF98A_empty.accdb"),
    V332("v33.2", "reference/NF98A_v332.accdb");

    final String label;
    final File template;
    private Map<String,Set<String>> columns;

    NavFitEdition(String label, String path) {
        this.label = label;
        this.template = new File(path);
    }

    static NavFitEdition fromJSON(Object label) {
        // Documents saved before the edition field used the legacy trait meanings.
        if (label == null || LEGACY.label.equals(label)) return LEGACY;
        if (V332.label.equals(label)) return V332;
        throw new IllegalArgumentException("Unknown NAVFIT edition");
    }

    static NavFitEdition fromAccess(Database db) throws IOException {
        Table reports = db.getTable("Reports");
        if (reports == null) throw new IOException("Missing Reports table");
        Set<String> reportColumns = columnNames(reports);
        NavFitEdition edition;
        if (reportColumns.contains("FullName") && reportColumns.contains("LEADDN1") &&
                reportColumns.contains("SummaryRank")) {
            edition = V332;
        } else if (reportColumns.contains("Name")) {
            edition = LEGACY;
        } else {
            throw new IOException("Unrecognized NAVFIT report layout");
        }
        // Decline an unknown layout rather than dropping its columns on export.
        Map<String,Set<String>> known = edition.columns();
        if (!known.keySet().equals(db.getTableNames())) throw new IOException("Unexpected NAVFIT tables");
        for (String name : known.keySet()) {
            if (!known.get(name).containsAll(columnNames(db.getTable(name)))) {
                throw new IOException("Unknown columns in " + name);
            }
        }
        return edition;
    }

    synchronized Map<String,Set<String>> columns() {
        if (columns == null) {
            Map<String,Set<String>> loaded = new HashMap<>();
            try (Database db = new DatabaseBuilder(template).setReadOnly(true).open()) {
                for (String name : db.getTableNames()) loaded.put(name, columnNames(db.getTable(name)));
            } catch (IOException ex) {
                throw new IllegalStateException("Cannot read NAVFIT template " + template, ex);
            }
            columns = loaded;
        }
        return columns;
    }

    private static Set<String> columnNames(Table table) {
        Set<String> names = new HashSet<>();
        for (Column column : table.getColumns()) names.add(column.getName());
        return names;
    }
}

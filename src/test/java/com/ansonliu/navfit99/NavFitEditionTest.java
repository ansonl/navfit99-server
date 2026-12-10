package com.ansonliu.navfit99;

import com.healthmarketscience.jackcess.Database;
import com.healthmarketscience.jackcess.DatabaseBuilder;
import com.healthmarketscience.jackcess.Row;
import com.healthmarketscience.jackcess.Table;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class NavFitEditionTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private JSONObject json(NavFitDatabase db) {
        return (JSONObject) JSONValue.parse(db.toJSONString());
    }

    private JSONObject row(Object... fields) {
        JSONObject result = new JSONObject();
        for (int i = 0; i < fields.length; i += 2) result.put(fields[i], fields[i + 1]);
        return result;
    }

    private Path export(NavFitDatabase database) throws Exception {
        Path file = temp.newFile().toPath();
        database.writeTo(file);
        return file;
    }

    @Test public void newFileUsesOfficialFieldsAndHasNoPlaceholderReport() throws Exception {
        NavFitDatabase db = NavFitDatabase.newFile();
        assertEquals("v33.2", json(db).get("edition"));
        assertTrue(db.createFixedReportsMap().isEmpty());
        assertEquals("Root", db.createFixedFoldersMap().get(0).get("FolderName"));
        db.updateReportForReportID(new EvalFitRep(row("Parent","a 1","ReportID",90,"ReportType","Chief",
                "FullName","TEST, A","PhysicalReadinessDt","2026-09-01","IsValidated",true)));
        NavFitDatabase reopened = new NavFitDatabase(export(db));
        assertEquals(1, reopened.createReportsForFolderIDMap(1).size());
        Map<String,Object> report = reopened.createFixedReportsMap().get(0);
        assertEquals(90,report.get("ReportID"));
        assertEquals("2026-09-01 00:00:00.000",report.get("PhysicalReadinessDt"));
        assertEquals(false, report.get("IsValidated"));
    }

    @Test public void importedReportSurvivesStorageEditsAndExport() throws Exception {
        Path source = temp.newFile().toPath();
        Files.copy(NavFitEdition.V332.template.toPath(), source, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        try (Database db = new DatabaseBuilder(source.toFile()).open()) {
            db.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            Table reports = db.getTable("Reports");
            Row r = reports.iterator().next();
            r.putAll(row("FullName","SYNTHETIC, A","FirstName","Alex","LastName","SYNTHETIC",
                    "ReportType","Chief","DoDID","0000000001","RSDoDID","0000000002","RSCA",new BigDecimal("3.71"),
                    "SummaryRank",2,"LEADDN1","Synthetic bullet","SummaryMP","2","Standards","Synthetic",
                    "RSAddress1","Address","RSDSN","1234567","PhysicalReadiness2","Excellent","IsValidated",true,
                    "PhysicalReadinessDt",Date.from(Instant.parse("2026-10-01T09:12:10.123Z"))));
            reports.updateRow(r);
            Table summary = db.getTable("Summary");
            summary.addRow("Synthetic profile",true,false,"Test","example@example.invalid","1234567890");
            Row f = db.getTable("Folders").iterator().next();
            f.put("RSAddress1","Folder address");
            db.getTable("Folders").updateRow(f);
        }
        NavFitDatabase imported = new NavFitDatabase(source);
        NavFitDatabase stored = new NavFitDatabase(json(imported)); // Redis uses this representation.
        assertEquals(1, stored.createReportsForFolderIDMap(1).size());
        assertEquals(true, stored.createFixedReportsMap().get(0).get("IsValidated"));
        assertEquals(json(imported), json(new NavFitDatabase(export(stored))));
        stored.updateReportForReportID(new EvalFitRep(row("ReportID",1,"Comments","Edited","FirstName",null)));
        assertEquals(false,stored.createFixedReportsMap().get(0).get("IsValidated"));
        JSONObject partial = row("folders",Arrays.asList(row("FolderID",1,"FolderName","Edited folder")),
                "reports",Arrays.asList(row("ReportID",1,"Comments","Second edit")));
        stored.replaceContents(partial);
        NavFitDatabase reopened = new NavFitDatabase(export(stored));
        Map<String,Object> report = reopened.createFixedReportsMap().get(0);
        assertEquals("SYNTHETIC, A",report.get("FullName"));
        assertEquals("0000000001",report.get("DoDID"));
        assertEquals("0000000002",report.get("RSDoDID"));
        assertEquals(new BigDecimal("3.71"),report.get("RSCA"));
        assertEquals(2,report.get("SummaryRank"));
        assertEquals("2",report.get("SummaryMP"));
        assertEquals("Synthetic bullet",report.get("LEADDN1"));
        assertEquals("Synthetic",report.get("Standards"));
        assertEquals("2026-10-01 09:12:10.123",report.get("PhysicalReadinessDt"));
        assertEquals("1234567",report.get("RSDSN"));
        assertNull(report.get("FirstName"));
        assertEquals("Second edit",report.get("Comments"));
        assertEquals("Folder address",reopened.createFixedFoldersMap().get(0).get("RSAddress1"));
        List<?> summary = (List<?>) json(reopened).get("summary");
        assertEquals("Synthetic profile",((Map<?,?>)summary.get(0)).get("ProfileName"));
    }

    @Test public void legacyImportAndUnversionedStorageKeepOriginalChiefMeanings() throws Exception {
        NavFitDatabase original = new NavFitDatabase(NavFitEdition.LEGACY.template.toPath());
        assertEquals("legacy", json(original).get("edition"));
        JSONObject unversioned = row("folders",new JSONArray(),"reports",Arrays.asList(
                row("Name","OLD, A","ReportID",8,"ReportType","Chief","LEAD",4,"Parent","a 1")));
        NavFitDatabase legacy = new NavFitDatabase(unversioned);
        legacy.updateReportForReportID(new EvalFitRep(row("ReportID",8,"Comments","legacy comment")));
        NavFitDatabase reopened = new NavFitDatabase(export(legacy));
        assertEquals("legacy", json(reopened).get("edition"));
        Map<String,Object> report = reopened.createFixedReportsMap().get(0);
        assertEquals("OLD, A",report.get("Name"));
        assertEquals(4,((Number)report.get("LEAD")).intValue());
        assertFalse(report.containsKey("LEADDN1"));
        JSONObject wrongEdition = json(legacy);
        wrongEdition.put("edition","v33.2");
        assertThrows(IllegalArgumentException.class,()->legacy.replaceContents(wrongEdition));
    }

    private JSONObject member(int id, Object... changes) {
        JSONObject fields = row("ReportID",id,"Parent","a 1","ReportType","Eval","Rate","IT1",
                "Active",true,"Regular",true,"UIC","12345","PromotionStatus","Regular",
                "ToDate","2026-11-15","ReportingSenior","SMITH, A","PromotionRecom",3);
        fields.putAll(row(changes));
        return fields;
    }

    private Map<String,Object> report(NavFitDatabase db, int id) {
        return db.createFixedReportsMap().stream().filter(r -> ((Number)r.get("ReportID")).intValue() == id)
                .findFirst().get();
    }

    @Test public void automaticCountsFollowMembershipAndManualFolders() throws Exception {
        NavFitDatabase db = NavFitDatabase.newFile();
        db.updateFolderForFolderID(new Folder(row("FolderID",2,"Parent",1,"AutoSummary",true)));
        db.updateFolderForFolderID(new Folder(row("FolderID",3,"Parent",2,"AutoSummary",false)));
        db.updateReportForReportID(new EvalFitRep(member(1)));
        db.updateReportForReportID(new EvalFitRep(member(2,"Rate","YN1","TAR",true,"Active",false,
                "PromotionRecom",5,"BilletSubcat","NA","ToDate","26NOV15")));
        db.updateReportForReportID(new EvalFitRep(member(3,"UIC","88888","PromotionRecom",4)));
        db.updateReportForReportID(new EvalFitRep(member(4,"Parent","3","SummaryMP","42")));
        db.updateReportForReportID(new EvalFitRep(member(5,"Parent","a 2","PromotionRecom",4)));
        assertEquals("1",report(db,1).get("SummaryEP"));
        assertEquals("1",report(db,2).get("SummaryProm"));
        assertEquals("0",report(db,3).get("SummaryEP"));
        assertEquals("42",report(db,4).get("SummaryMP"));
        assertEquals("2026-11-15 00:00:00.000", report(new NavFitDatabase(export(db)),2).get("ToDate"));

        // Simulate the stored official validation flag before a sibling's membership changes.
        report(db,1).put("IsValidated",true);
        db.updateReportForReportID(new EvalFitRep(row("ReportID",2,"Parent","a 2")));
        assertEquals("0",report(db,1).get("SummaryEP"));
        assertEquals(false,report(db,1).get("IsValidated"));
        assertEquals("1",report(db,5).get("SummaryEP"));
        db.updateReportForReportID(new EvalFitRep(row("ReportID",2,"NOB",true)));
        assertNull(report(db,2).get("SummaryEP"));
        assertEquals("0",report(db,5).get("SummaryEP"));
        db.updateReportForReportID(new EvalFitRep(row("ReportID",2,"NOB",false)));
        assertTrue(db.deleteReportForReportID(2));
        assertEquals("0",report(db,5).get("SummaryEP"));
        assertTrue(db.deleteFolderForFolderID(2));
        assertEquals(1,db.createFixedFoldersMap().size());
        assertEquals(2,db.createFixedReportsMap().size());
        assertEquals("0",report(db,1).get("SummaryEP"));
    }

    @Test public void wholeFileSavesRecomputeBothGroupsAndPreserveUnrelatedImportedCounts() throws Exception {
        NavFitDatabase db = NavFitDatabase.newFile();
        db.replaceContents(row("folders",Arrays.asList(row("FolderID",1)),
                "reports",Arrays.asList(member(1),member(2,"PromotionRecom",4),member(3,"UIC","12346"))));
        assertEquals("1",report(db,1).get("SummaryMP"));
        // A directly loaded file may have a manual desktop override even in an automatic folder.
        report(db,3).put("SummaryMP","7");
        db.replaceContents(row("folders",Arrays.asList(row("FolderID",1)),
                "reports",Arrays.asList(row("ReportID",1),row("ReportID",2,"PromotionRecom",5),row("ReportID",3))));
        assertEquals("1",report(db,1).get("SummaryEP"));
        assertEquals("0",report(db,1).get("SummaryMP"));
        assertEquals("7",report(db,3).get("SummaryMP"));
        db.replaceContents(row("folders",Arrays.asList(row("FolderID",1)),
                "reports",Arrays.asList(row("ReportID",1,"SummaryProm","8"),row("ReportID",3))));
        assertEquals("1",report(db,1).get("SummaryProm"));
        assertEquals("0",report(db,1).get("SummaryEP"));
        assertEquals("7",report(db,3).get("SummaryMP"));
    }

    @Test public void officerCategoriesNobAndManualEditionMatchPreview() throws Exception {
        NavFitDatabase db=NavFitDatabase.newFile();
        for (JSONObject r: Arrays.asList(
                member(1,"ReportType","FitRep","Rate","LT","Desig","1110"),
                member(2,"ReportType","FITREP","Rate","O3","Desig","1325","PromotionRecom",5),
                member(3,"ReportType","Fitrep","Rate","LT","Desig","4100","PromotionRecom",4),
                member(4,"ReportType","Fitrep","Rate","LT","Desig","1110","OpsCdr",true,"PromotionRecom",4),
                member(5,"Rate","IT1","ToDate",null,"PromotionRecom",4),
                member(6,"PromotionRecom",0))) db.updateReportForReportID(new EvalFitRep(r));
        assertEquals("1",report(db,1).get("SummaryEP"));
        assertEquals("0",report(db,1).get("SummaryMP"));
        assertNull(report(db,5).get("SummaryMP"));
        assertNull(report(db,6).get("SummaryProm"));
        db.updateFolderForFolderID(new Folder(row("FolderID",1,"AutoSummary",false)));
        db.updateReportForReportID(new EvalFitRep(row("ReportID",1,"SummaryEP","9")));
        assertEquals("9",report(db,1).get("SummaryEP"));
        db.updateFolderForFolderID(new Folder(row("FolderID",1,"AutoSummary",true)));
        assertEquals("1",report(db,1).get("SummaryEP"));

        NavFitDatabase legacy = new NavFitDatabase(row("folders",Arrays.asList(row("FolderID",1,"AutoSummary",true)),
                "reports",Arrays.asList(member(1,"SummaryProm","9"))));
        legacy.updateReportForReportID(new EvalFitRep(row("ReportID",1,"PromotionRecom",5)));
        assertEquals("9",report(legacy,1).get("SummaryProm"));
    }
}

package com.ansonliu.navfit99;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Persist the distribution for automatic summary groups. The browser previews these same groups. */
final class AutoSummary {
    private static final String[] COUNTS = {"SummarySP", "SummaryProg", "SummaryProm", "SummaryMP", "SummaryEP"};
    private static final List<String> OFFICERS = Arrays.asList("ENS","LTJG","LT","LCDR","CDR","CAPT");
    private static final Pattern RATE = Pattern.compile("^[A-Z]{0,4}(CM|CS|C|[123]|[ACDFHS][RAN])$");

    private static String text(Object value) {
        return value == null ? "" : value.toString().trim().toUpperCase(Locale.ROOT);
    }

    private static boolean checked(Object value) {
        String s = text(value);
        return s.equals("TRUE") || s.equals("1") || s.equals("-1");
    }

    static String parent(Object value) {
        return text(value).replaceFirst("^A\\s+", "");
    }

    private static String paygrade(Object rate) {
        String s = text(rate).replaceAll("[\\s-]", "");
        if (s.matches("E[1-9]|O[1-6]|W[1-5]")) return s;
        if (OFFICERS.contains(s)) return "O" + (OFFICERS.indexOf(s) + 1);
        if (s.matches("WO1|CWO[2-5]")) return "W" + s.charAt(s.length()-1);
        if (s.equals("MCPO") || s.equals("MCPON")) return "E9";
        if (s.equals("SCPO")) return "E8";
        if (s.equals("CPO")) return "E7";
        Matcher suffix = RATE.matcher(s);
        if (!suffix.matches()) return "";
        switch (suffix.group(1)) {
            case "CM": return "E9";
            case "CS": return "E8";
            case "C": return "E7";
            case "1": return "E6";
            case "2": return "E5";
            case "3": return "E4";
            default: return "E" + ("RAN".indexOf(suffix.group(1).charAt(1)) + 1);
        }
    }

    private static String category(Object designator, String duty) {
        String d = text(designator);
        if (!d.matches("[0-9]{4}")) return "";
        String first = d.substring(0,2);
        if (first.equals("11") || first.equals("13") || first.equals("19")) return "URL";
        if (first.equals("12") && !d.startsWith("123") && !d.startsWith("128")) return "12";
        if (first.equals("14") || first.equals("17")) return first;
        if (d.startsWith("6") || d.startsWith("7")) {
            if (!duty.equals("Active")) {
                if (first.matches("6[1-4]")) return "Reserve LDO line";
                if (first.equals("65")) return "Reserve LDO staff";
                if (d.startsWith("7")) return "Reserve CWO";
            }
            if (d.equals("7371")) return d;
            if (d.startsWith("740")) return "72";
            if (first.matches("6[1-48]|7[1-589]")) return first;
        }
        return d.substring(0,3);
    }

    private static List<String> group(Map<String,Object> r, String parent, String type) {
        boolean officer = type.equals("FITREP");
        String grade = paygrade(r.get("Rate"));
        if (!grade.matches(officer ? "[OW]." : type.equals("CHIEF") ? "E[789]" : "E[1-6]")) return null;
        String duty = "";
        for (String flag : Arrays.asList("Active","TAR","Inactive","ATADSW")) {
            if (checked(r.get(flag))) {
                if (!duty.isEmpty()) return null;
                duty = flag;
            }
        }
        String cat = officer ? category(r.get("Desig"), duty) : text(r.get("UIC"));
        String senior = text(r.get("RSDoDID"));
        if (senior.isEmpty()) senior = text(r.get("RSSSN")).replace("-","");
        if (senior.isEmpty()) senior = text(r.get("ReportingSenior"));
        String status = text(r.get("PromotionStatus"));
        String end = NavFitItem.calendarDay(r.get("ToDate"));
        String flags = (checked(r.get("Regular")) ? "R" : "") + (checked(r.get("Concurrent")) ? "C" : "") +
                (officer && checked(r.get("OpsCdr")) ? "O" : "");
        if (duty.isEmpty() || cat.isEmpty() || senior.isEmpty() || status.isEmpty() || end.isEmpty() || flags.isEmpty()) return null;
        if (!officer && duty.equals("TAR")) duty = "Active";
        String billet = text(r.get("BilletSubcat"));
        if (billet.equals("N/A") || billet.equals("NA") || billet.equals("NONE")) billet = "";
        return Arrays.asList(parent,type,grade,duty,cat,status,end,flags,billet,senior,officer ? text(r.get("RSUIC")) : "");
    }

    private static final class Member {
        final Map<String,Object> report;
        final List<String> group;
        final int recommendation;
        final List<Object> stored = new ArrayList<>();

        Member(Map<String,Object> row, String folder, String type) {
            report = row;
            String rec = text(row.get("PromotionRecom"));
            recommendation = rec.matches("0*[1-5]") ? rec.charAt(rec.length()-1)-'0' : 0;
            group = checked(row.get("NOB")) || recommendation == 0 ? null : group(row,folder,type);
            for (String key : COUNTS) stored.add(row.get(key));
        }
    }

    private final Map<String,Member> members = new HashMap<>();
    private final Map<List<String>,int[]> counts = new HashMap<>();

    AutoSummary(List<Folder> folders, List<EvalFitRep> reports) {
        Set<String> automatic = new HashSet<>();
        for (Folder folder : folders) {
            if (checked(folder.valueMap.get("AutoSummary"))) automatic.add(text(folder.valueMap.get("FolderID")));
        }
        for (EvalFitRep report : reports) {
            Map<String,Object> r = report.valueMap;
            String p = parent(r.get("Parent"));
            String type = text(r.get("ReportType"));
            if (!automatic.contains(p) || !Arrays.asList("CHIEF","FITREP","EVAL").contains(type)) continue;
            Member m = new Member(r,p,type);
            members.put(text(r.get("ReportID")),m);
            if (m.group != null) counts.computeIfAbsent(m.group,k -> new int[5])[m.recommendation - 1]++;
        }
    }

    void reconcile(AutoSummary before, String touchedReport) {
        Set<List<String>> dirty = new HashSet<>();
        Set<String> dirtyRows = new HashSet<>();
        Set<String> ids = new HashSet<>(members.keySet());
        ids.addAll(before.members.keySet());
        for (String id : ids) {
            Member a = before.members.get(id), b = members.get(id);
            if (a == null || b == null || !Objects.equals(a.group,b.group) || a.recommendation != b.recommendation ||
                    !a.stored.equals(b.stored) || id.equals(touchedReport)) {
                if (a != null && a.group != null) dirty.add(a.group);
                if (b != null && b.group != null) dirty.add(b.group);
                dirtyRows.add(id);
            }
        }
        for (Map.Entry<String,Member> entry : members.entrySet()) {
            Member m = entry.getValue();
            if (!dirtyRows.contains(entry.getKey()) && !dirty.contains(m.group)) continue;
            int[] totals = counts.get(m.group);
            for (int i=0; i<COUNTS.length; i++) {
                String value = totals == null ? null : Integer.toString(totals[i]);
                if (!Objects.equals(value,m.report.get(COUNTS[i]))) {
                    m.report.put(COUNTS[i],value);
                    m.report.put("IsValidated",false);
                }
            }
        }
    }
}

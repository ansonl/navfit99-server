package com.ansonliu.navfit99;

import com.healthmarketscience.jackcess.Column;
import com.healthmarketscience.jackcess.DataType;
import com.healthmarketscience.jackcess.Table;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Map;

class NavFitItem {
    private static final DateTimeFormatter ACCESS_DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS");
    private static final List<String> MONTHS = Arrays.asList("JAN","FEB","MAR","APR","MAY","JUN","JUL","AUG","SEP","OCT","NOV","DEC");
    final Map<String,Object> valueMap = new LinkedHashMap<>();

    NavFitItem(Map<?,?> fields) {
        for (Map.Entry<?,?> field : fields.entrySet()) {
            Object value = field.getValue();
            if (value instanceof Date) {
                value = ACCESS_DATE.format(LocalDateTime.ofInstant(((Date) value).toInstant(), ZoneOffset.UTC));
            }
            valueMap.put((String) field.getKey(), value);
        }
    }

    void write(Table table) throws IOException {
        Map<String,Object> row = new LinkedHashMap<>();
        for (Column column : table.getColumns()) {
            String name = column.getName();
            if (valueMap.containsKey(name)) {
                row.put(name, accessValue(column, valueMap.get(name)));
            }
        }
        table.addRowFromMap(row);
    }

    static String calendarDay(Object value) {
        String s = Objects.toString(value, "").trim().toUpperCase(Locale.ROOT);
        try {
            if (s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}([ T].*)?")) return LocalDate.parse(s.substring(0,10)).toString();
            if (s.matches("[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}")) {
                String[] p = s.split("/");
                return LocalDate.of(Integer.parseInt(p[2]),Integer.parseInt(p[0]),Integer.parseInt(p[1])).toString();
            }
            if (s.matches("[0-9]{2}[A-Z]{3}[0-9]{2}")) {
                int y = Integer.parseInt(s.substring(0,2));
                return LocalDate.of(y + (y >= 70 ? 1900 : 2000), MONTHS.indexOf(s.substring(2,5))+1,
                        Integer.parseInt(s.substring(5))).toString();
            }
        } catch (DateTimeException ignored) {
            // A draft with an invalid date has no competitive group.
        }
        return "";
    }

    private static Object accessValue(Column column, Object value) {
        if (value == null) return null;
        DataType type = column.getType();
        String text = value.toString();
        if (type == DataType.SHORT_DATE_TIME) {
            if (text.trim().isEmpty()) return null;
            String date = text.trim().replace(' ', 'T');
            if (date.length() < 11 || date.charAt(10) != 'T') {
                String day = calendarDay(date);
                if (day.isEmpty()) throw new IllegalArgumentException("Invalid date for " + column.getName());
                date = day + "T00:00:00";
            }
            return Date.from(LocalDateTime.parse(date).toInstant(ZoneOffset.UTC));
        }
        if (type == DataType.INT || type == DataType.LONG || type == DataType.NUMERIC) {
            if (text.trim().isEmpty()) return null;
            BigDecimal number = new BigDecimal(text);
            if (type == DataType.INT) return number.shortValueExact();
            if (type == DataType.LONG) return number.intValueExact();
            return number;
        }
        return value;
    }
}

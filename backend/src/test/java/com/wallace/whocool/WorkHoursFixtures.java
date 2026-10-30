package com.wallace.whocool;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class WorkHoursFixtures {
    private WorkHoursFixtures() { }
    static final String HEADER = "<row r='3'>" + inline("A3", "姓名") + inline("B3", "UserId")
            + inline("C3", "部门") + inline("D3", "考勤日期") + inline("E3", "考勤时间") + "</row>";
    static String inline(String address, String value) {
        return "<c r='" + address + "' t='inlineStr'><is><t>" + escape(value) + "</t></is></c>";
    }
    static String escape(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    static String row(int number, String name, String userId, String day, String time) {
        return "<row r='" + number + "'>" + inline("A" + number, name) + inline("B" + number, userId)
                + inline("C" + number, "测试部门") + inline("D" + number, day) + inline("E" + number, time) + "</row>";
    }
    static byte[] simple() throws Exception {
        return workbook(HEADER + row(4, "员工甲", "001234567890123456789", "26-08-23 星期日", "2026-08-23 22:00")
                + row(5, "员工甲", "001234567890123456789", "26-08-23 星期日", "2026-08-24 02:45"), false, "原始记录", null);
    }
    static byte[] workbook(String rows, boolean date1904, String sheetName, String sharedStrings) throws Exception {
        var entries = new LinkedHashMap<String, String>();
        entries.put("xl/workbook.xml", "<workbook xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><workbookPr date1904='" + date1904 + "'/><sheets><sheet name='" + sheetName + "' sheetId='1' r:id='rId1'/></sheets></workbook>");
        entries.put("xl/_rels/workbook.xml.rels", "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet' Target='/xl/worksheets/source.xml'/></Relationships>");
        entries.put("xl/worksheets/source.xml", "<worksheet xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'><sheetData>" + rows + "</sheetData></worksheet>");
        if (sharedStrings != null) entries.put("xl/sharedStrings.xml", "<sst xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'>" + sharedStrings + "</sst>");
        return zip(entries);
    }
    static byte[] zip(Map<String, String> entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}

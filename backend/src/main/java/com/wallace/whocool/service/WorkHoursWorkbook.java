package com.wallace.whocool.service;

import static com.wallace.whocool.vo.WorkHoursModels.*;

import com.wallace.whocool.common.ApiException;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.w3c.dom.*;
import org.xml.sax.helpers.DefaultHandler;

/** 只读取普通 XLSX 的原始记录，不执行公式，也不调用桌面程序或 Python。 */
@Component
public class WorkHoursWorkbook {
    public static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_ROWS = 50000;
    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final List<String> REQUIRED = List.of("姓名", "UserId", "考勤日期", "考勤时间");
    private record Cell(String value, boolean formula) { }

    public List<Punch> read(byte[] data) {
        if (data.length == 0 || data.length > MAX_FILE_BYTES) throw invalid("请选择不超过 10 MB 的普通 .xlsx 文件");
        try {
            var entries = unzip(data);
            var workbook = xml(entries.get("xl/workbook.xml"));
            var links = xml(entries.get("xl/_rels/workbook.xml.rels"));
            String sheetId = null;
            var sheets = workbook.getElementsByTagNameNS(MAIN, "sheet");
            for (int i = 0; i < sheets.getLength(); i++) {
                var sheet = (Element) sheets.item(i);
                if (sheet.getAttribute("name").equals("原始记录")) sheetId = sheet.getAttributeNS(REL, "id");
            }
            if (sheetId == null) throw invalid("找不到“原始记录”工作表，请上传原始考勤 Excel");
            String part = null;
            var relationships = links.getElementsByTagNameNS("*", "Relationship");
            for (int i = 0; i < relationships.getLength(); i++) {
                var link = (Element) relationships.item(i);
                if (link.getAttribute("Id").equals(sheetId) && link.getAttribute("Type").equals(REL + "/worksheet")
                        && !link.getAttribute("TargetMode").equals("External")) {
                    String target = link.getAttribute("Target");
                    part = Path.of(target.startsWith("/") ? target.substring(1) : "xl/" + target).normalize().toString().replace('\\', '/');
                }
            }
            if (part == null || !part.startsWith("xl/") || !entries.containsKey(part)) throw invalid("无法读取“原始记录”工作表");
            var strings = new ArrayList<String>();
            if (entries.containsKey("xl/sharedStrings.xml")) {
                var items = xml(entries.get("xl/sharedStrings.xml")).getElementsByTagNameNS(MAIN, "si");
                for (int i = 0; i < items.getLength(); i++) strings.add(texts((Element) items.item(i)));
            }
            var properties = workbook.getElementsByTagNameNS(MAIN, "workbookPr");
            String date1904 = properties.getLength() == 0 ? "" : ((Element) properties.item(0)).getAttribute("date1904");
            var epoch = (date1904.equals("1") || date1904.equals("true") ? LocalDate.of(1904, 1, 1) : LocalDate.of(1899, 12, 30)).atStartOfDay();
            var rows = xml(entries.get(part)).getElementsByTagNameNS(MAIN, "row");
            if (rows.getLength() > MAX_ROWS + 100) throw invalid("单次最多上传 50000 条打卡记录，请拆分文件");
            var punches = new ArrayList<Punch>();
            var errors = new ArrayList<String>();
            Map<String, String> headers = null;
            int cellCount = 0;
            for (int i = 0; i < rows.getLength(); i++) {
                var row = (Element) rows.item(i);
                int number = row.hasAttribute("r") ? Integer.parseInt(row.getAttribute("r")) : i + 1;
                var cells = new LinkedHashMap<String, Cell>();
                var elements = row.getElementsByTagNameNS(MAIN, "c");
                cellCount += elements.getLength();
                if (cellCount > 500000) throw invalid("Excel 单元格过多，请仅保留需要计算的考勤数据");
                for (int c = 0; c < elements.getLength(); c++) {
                    var element = (Element) elements.item(c);
                    String column = element.getAttribute("r").replaceAll("[0-9]", "");
                    if (!column.matches("[A-Z]{1,3}")) throw invalid("第 " + number + " 行的单元格位置无效");
                    String value = firstText(element, "v");
                    if (element.getAttribute("t").equals("inlineStr")) value = texts(element);
                    else if (element.getAttribute("t").equals("s")) value = strings.get(Integer.parseInt(value));
                    boolean formula = element.getElementsByTagNameNS(MAIN, "f").getLength() > 0;
                    cells.put(column, new Cell(value.strip(), formula));
                }
                if (headers == null) {
                    if (cells.values().stream().noneMatch(cell -> cell.value().equals("姓名"))) continue;
                    headers = new LinkedHashMap<>();
                    for (var entry : cells.entrySet()) {
                        String label = entry.getValue().value();
                        if (REQUIRED.contains(label) && entry.getValue().formula()) throw invalid("第 " + number + " 行：表头不能使用公式，请先粘贴为值");
                        if (REQUIRED.contains(label) && headers.containsKey(label)) throw invalid("第 " + number + " 行：必填列名称重复（" + label + "）");
                        if (!label.isBlank()) headers.put(label, entry.getKey());
                    }
                    var missing = REQUIRED.stream().filter(label -> !headersContain(cells, label)).toList();
                    if (!missing.isEmpty()) throw invalid("第 " + number + " 行：缺少列：" + String.join("、", missing));
                    continue;
                }
                if (cells.values().stream().allMatch(cell -> cell.value().isBlank() && !cell.formula())) continue;
                try {
                    for (var label : REQUIRED) {
                        var value = cell(cells, headers, label);
                        if (value.formula()) throw new IllegalArgumentException("必填字段不能使用公式，请先粘贴为值（" + label + "）");
                        if (value.value().isBlank()) throw new IllegalArgumentException("缺少内容：" + label);
                    }
                    String name = cell(cells, headers, "姓名").value(), userId = cell(cells, headers, "UserId").value();
                    String department = cell(cells, headers, "部门").value();
                    if (name.length() > 200 || userId.length() > 200 || department.length() > 500) throw new IllegalArgumentException("姓名、UserId 或部门内容过长");
                    var day = date(cell(cells, headers, "考勤日期").value(), epoch, false).toLocalDate();
                    var time = date(cell(cells, headers, "考勤时间").value(), epoch, true);
                    if (day.getYear() < 1 || day.getYear() > 9999 || time.getYear() < 1 || time.getYear() > 9999)
                        throw new IllegalArgumentException("日期年份必须在 0001–9999 之间");
                    punches.add(new Punch(number, new Person(name, userId, department), day, time));
                } catch (IllegalArgumentException | DateTimeException error) {
                    if (errors.size() < 20) errors.add("第 " + number + " 行：" + error.getMessage());
                }
            }
            if (headers == null) throw invalid("未找到包含“姓名”的表头，请检查“原始记录”工作表");
            if (!errors.isEmpty()) throw invalid("数据校验未通过：\n" + String.join("\n", errors));
            if (punches.isEmpty()) throw invalid("没有可计算的有效考勤记录");
            if (punches.size() > MAX_ROWS) throw invalid("单次最多上传 50000 条打卡记录，请拆分文件");
            long employees = punches.stream().map(Punch::employee).distinct().count();
            long dates = punches.stream().map(Punch::attendanceDate).distinct().count();
            var min = punches.stream().map(Punch::punchTime).min(Comparator.naturalOrder()).orElseThrow();
            var max = punches.stream().map(Punch::punchTime).max(Comparator.naturalOrder()).orElseThrow();
            if (employees * dates > 100000 || Duration.between(min, max).toDays() > 366) throw invalid("考勤范围过大，请按月份拆分后上传");
            return List.copyOf(punches);
        } catch (ApiException error) { throw error; }
        catch (Exception error) { throw invalid("无法读取 Excel，请确认文件未损坏、未加密，并另存为普通 .xlsx 文件"); }
    }

    private boolean headersContain(Map<String, Cell> cells, String label) { return cells.values().stream().anyMatch(cell -> cell.value().equals(label)); }
    private Cell cell(Map<String, Cell> cells, Map<String, String> headers, String label) { return cells.getOrDefault(headers.get(label), new Cell("", false)); }
    private LocalDateTime date(String value, LocalDateTime epoch, boolean time) {
        try {
            if (value.matches("[0-9]+(\\.[0-9]+)?")) {
                var serial = new BigDecimal(value);
                if (time && serial.compareTo(BigDecimal.ONE) < 0) throw new IllegalArgumentException("考勤时间必须包含完整日期");
                // 与原程序一致：1900 系统基于 1899-12-30，数值日期先舍入到秒。
                return epoch.plusSeconds(new BigDecimal(Math.rint(serial.doubleValue() * 86400)).longValueExact());
            }
            String normalized = value.replace('/', '-');
            if (time) {
                var formatter = new DateTimeFormatterBuilder().appendPattern("uuuu-M-d")
                        .appendLiteral(normalized.contains("T") ? 'T' : ' ').appendPattern("H:m[:s]")
                        .toFormatter().withResolverStyle(ResolverStyle.STRICT);
                return LocalDateTime.parse(normalized, formatter);
            }
            normalized = normalized.split("\\s+")[0];
            if (normalized.matches("[0-9]{2}-.*")) {
                int year = Integer.parseInt(normalized.substring(0, 2));
                normalized = (year >= 69 ? "19" : "20") + normalized;
            }
            return LocalDate.parse(normalized, DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(ResolverStyle.STRICT)).atStartOfDay();
        } catch (DateTimeException | ArithmeticException error) { throw new IllegalArgumentException((time ? "时间" : "日期") + "格式无效：" + value); }
    }
    private Map<String, byte[]> unzip(byte[] bytes) throws IOException {
        var entries = new HashMap<String, byte[]>();
        int total = 0, count = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++count > 2000) throw invalid("Excel 内部文件过多，请另存为普通工作簿");
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (name.toLowerCase(Locale.ROOT).endsWith("vbaproject.bin")) throw invalid("不支持宏工作簿，请另存为普通 .xlsx 文件");
                var output = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_EXPANDED_BYTES) throw invalid("Excel 解压后过大，请拆分文件再上传");
                    output.write(buffer, 0, read);
                }
                if (entries.putIfAbsent(name, output.toByteArray()) != null) throw invalid("Excel 内部文件重复，请重新另存后上传");
            }
        }
        return entries;
    }
    private Document xml(byte[] bytes) throws Exception {
        if (bytes == null) throw invalid("Excel 缺少工作簿信息，请重新另存为 .xlsx 文件");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        return builder.parse(new ByteArrayInputStream(bytes));
    }
    private String firstText(Element element, String tag) {
        var nodes = element.getElementsByTagNameNS(MAIN, tag);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }
    private String texts(Element element) {
        var nodes = element.getElementsByTagNameNS(MAIN, "t");
        var value = new StringBuilder();
        for (int i = 0; i < nodes.getLength(); i++) value.append(nodes.item(i).getTextContent());
        return value.toString();
    }
    private ApiException invalid(String message) { return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WORK_HOURS_FILE", message); }
}

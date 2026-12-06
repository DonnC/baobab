package com.baobab.server.imports;

import com.baobab.core.exception.BaobabValidationException;
import org.springframework.stereotype.Component;
import org.w3c.dom.*;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Bounded, non-evaluating readers. No workbook code, formulas or external relationships execute. */
@Component
public class ImportFileReader {
    public static final int MAX_BYTES = 5 * 1024 * 1024, MAX_ROWS = 5000, MAX_COLUMNS = 128, MAX_CELL = 32768;
    private static final int MAX_EXPANDED = 32 * 1024 * 1024;
    public record SourceRow(int number, List<String> cells) {}
    public record Sheet(List<String> headers, List<SourceRow> rows) {}

    public Sheet read(InputStream input, String name, String sheet, String delimiter) throws Exception {
        byte[] bytes = input.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw bad("File exceeds 5 MiB");
        List<SourceRow> rows;
        if (name.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            String text;
            try { text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString(); }
            catch (CharacterCodingException e) { throw bad("CSV must use UTF-8"); }
            if (text.startsWith("\ufeff")) text = text.substring(1);
            rows = csv(text, delimiter == null ? ',' : delimiter.charAt(0));
        } else if (name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) rows = xlsx(bytes, sheet);
        else throw bad("Choose a CSV or XLSX file");
        if (rows.size() < 2) throw bad("The file needs a header and at least one data row");
        var headers = rows.get(0).cells().stream().map(String::trim).toList();
        if (headers.stream().anyMatch(String::isBlank) || new HashSet<>(headers).size() != headers.size())
            throw bad("Column headers must be non-empty and unique");
        var data = new ArrayList<SourceRow>();
        for (var row : rows.subList(1, rows.size())) {
            if (row.cells().stream().allMatch(String::isBlank)) continue;
            if (row.cells().size() > headers.size()) throw bad("Row " + row.number() + " has more cells than the header");
            var cells = new ArrayList<>(row.cells());
            while (cells.size() < headers.size()) cells.add("");
            data.add(new SourceRow(row.number(), cells));
        }
        if (data.isEmpty()) throw bad("The file has no data rows");
        return new Sheet(headers, data);
    }
    static List<SourceRow> csv(String text, char delimiter) {
        if (",;\t".indexOf(delimiter) < 0) throw bad("Delimiter must be comma, semicolon or tab");
        var rows = new ArrayList<SourceRow>(); var cells = new ArrayList<String>(); var cell = new StringBuilder();
        boolean quoted = false, closed = false; int number = 1, start = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else { quoted = false; closed = true; }
                } else { cell.append(c); if (c == '\n') number++; }
            } else if (c == '"') {
                if (cell.length() != 0 || closed) throw bad("Invalid CSV quote at line " + number);
                quoted = true;
            } else if (c == delimiter || c == '\r' || c == '\n') {
                cells.add(cell.toString()); cell.setLength(0); closed = false;
                if (cells.size() > MAX_COLUMNS) throw bad("Too many columns");
                if (c != delimiter) {
                    add(rows, new SourceRow(start, List.copyOf(cells))); cells.clear();
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                    number++; start = number;
                }
            } else { if (closed) throw bad("Unexpected text after CSV quote at line " + number); cell.append(c); }
            if (cell.length() > MAX_CELL) throw bad("Cell exceeds 32768 characters");
        }
        if (quoted) throw bad("Unclosed CSV quote");
        if (!cells.isEmpty() || cell.length() > 0 || closed) { cells.add(cell.toString()); add(rows, new SourceRow(start, cells)); }
        return rows;
    }
    private static void add(List<SourceRow> rows, SourceRow row) {
        if (row.cells().size() > MAX_COLUMNS || rows.size() >= MAX_ROWS + 1) throw bad("File exceeds 5000 rows or 128 columns");
        rows.add(row);
    }
    private List<SourceRow> xlsx(byte[] bytes, String selected) throws Exception {
        var entries = new HashMap<String,byte[]>(); int expanded = 0, count = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 512) throw bad("Workbook has too many entries");
                byte[] data = zip.readNBytes(MAX_EXPANDED - expanded + 1); expanded += data.length;
                if (expanded > MAX_EXPANDED) throw bad("Expanded workbook exceeds 32 MiB");
                if (entries.put(entry.getName(), data) != null) throw bad("Duplicate workbook entry");
                if (entry.getName().endsWith("vbaProject.bin")) throw bad("Macro workbooks are unsupported");
            }
        }
        Document book = xml(entries.get("xl/workbook.xml"));
        var sheets = book.getElementsByTagNameNS("*", "sheet");
        if (sheets.getLength() == 0 || sheets.getLength() > 32) throw bad("Workbook must have 1–32 sheets");
        Element chosen = null;
        for (int i = 0; i < sheets.getLength(); i++) {
            var candidate = (Element)sheets.item(i);
            if ((selected == null || selected.isBlank()) ? i == 0 : selected.equals(candidate.getAttribute("name"))) chosen = candidate;
        }
        if (chosen == null) throw bad("Worksheet was not found");
        String relationship = chosen.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
        var rels = xml(entries.get("xl/_rels/workbook.xml.rels")).getElementsByTagNameNS("*", "Relationship");
        String target = null;
        for (int i = 0; i < rels.getLength(); i++) {
            var rel = (Element)rels.item(i);
            if (relationship.equals(rel.getAttribute("Id")) && !"External".equals(rel.getAttribute("TargetMode"))) {
                String path = rel.getAttribute("Target");
                target = path.startsWith("/") ? path.substring(1) : "xl/" + path;
            }
        }
        if (target == null || target.contains("..") || !target.startsWith("xl/worksheets/")) throw bad("Unsupported worksheet relationship");
        var shared = new ArrayList<String>();
        if (entries.containsKey("xl/sharedStrings.xml")) {
            var strings = xml(entries.get("xl/sharedStrings.xml")).getElementsByTagNameNS("*", "si");
            for (int i = 0; i < strings.getLength(); i++) shared.add(text((Element)strings.item(i), "t"));
        }
        var dateStyles = new HashSet<Integer>();
        if (entries.containsKey("xl/styles.xml")) {
            Document styles = xml(entries.get("xl/styles.xml")); var formats = new HashMap<Integer,String>();
            var custom = styles.getElementsByTagNameNS("*", "numFmt");
            for (int i=0;i<custom.getLength();i++) { var f=(Element)custom.item(i); formats.put(Integer.parseInt(f.getAttribute("numFmtId")), f.getAttribute("formatCode")); }
            var groups = styles.getElementsByTagNameNS("*", "cellXfs");
            if (groups.getLength()>0) {
                var xfs = ((Element)groups.item(0)).getElementsByTagNameNS("*", "xf");
                for (int i=0;i<xfs.getLength();i++) {
                    int id=Integer.parseInt(((Element)xfs.item(i)).getAttribute("numFmtId"));
                    if ((id>=14 && id<=22) || formats.getOrDefault(id, "").toLowerCase(Locale.ROOT).matches(".*[yd].*")) dateStyles.add(i);
                }
            }
        }
        boolean dates1904 = false;
        var props = book.getElementsByTagNameNS("*", "workbookPr");
        if (props.getLength()>0) dates1904 = Set.of("1","true").contains(((Element)props.item(0)).getAttribute("date1904"));
        var result = new ArrayList<SourceRow>();
        var raw = xml(entries.get(target)).getElementsByTagNameNS("*", "row");
        for (int i = 0; i < raw.getLength(); i++) {
            Element row = (Element)raw.item(i); var cells = new ArrayList<String>();
            var values = row.getElementsByTagNameNS("*", "c");
            int rowNumber = row.hasAttribute("r") ? Integer.parseInt(row.getAttribute("r")) : i+1;
            for (int j = 0; j < values.getLength(); j++) {
                Element c = (Element)values.item(j); int col=0;
                String ref = c.getAttribute("r");
                for (int k=0;k<ref.length() && Character.isLetter(ref.charAt(k));k++) col=col*26+(ref.charAt(k)-'A'+1);
                if (col<1 || col>MAX_COLUMNS) throw bad("Unsupported worksheet column");
                while (cells.size() < col) cells.add("");
                if (c.getElementsByTagNameNS("*", "f").getLength()>0) throw bad("Formula cell at " + ref + "; paste values before importing");
                String value = text(c,"v"), type = c.getAttribute("t");
                if ("s".equals(type)) value = shared.get(Integer.parseInt(value));
                if ("inlineStr".equals(type)) value = text(c,"t");
                if ("e".equals(type)) throw bad("Spreadsheet error at " + ref);
                if (c.hasAttribute("s") && dateStyles.contains(Integer.parseInt(c.getAttribute("s"))) && !value.isBlank()) {
                    double serial=Double.parseDouble(value);
                    if (serial != Math.floor(serial)) throw bad("Use an ISO date/time text value at " + ref);
                    value=(dates1904 ? LocalDate.of(1904,1,1).plusDays((long)serial) : LocalDate.of(1899,12,31).plusDays((long)serial - (serial>=60 ? 1 : 0))).toString();
                }
                if (value.length()>MAX_CELL) throw bad("Cell exceeds 32768 characters");
                cells.set(col-1,value);
            }
            add(result,new SourceRow(rowNumber,cells));
        }
        return result;
    }
    private static Document xml(byte[] bytes) throws Exception {
        if (bytes == null) throw bad("Incomplete XLSX workbook");
        var factory = DocumentBuilderFactory.newInstance(); factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,""); factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        factory.setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth",64);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }
    private static String text(Element element, String tag) {
        var nodes=element.getElementsByTagNameNS("*",tag); var value=new StringBuilder();
        for(int i=0;i<nodes.getLength();i++) value.append(nodes.item(i).getTextContent());
        return value.toString();
    }
    private static BaobabValidationException bad(String message) { return new BaobabValidationException(message); }
}

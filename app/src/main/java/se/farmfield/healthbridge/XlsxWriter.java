package se.farmfield.healthbridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Minimal pure-Java OOXML (.xlsx) writer: no third-party dependencies.
 * Strings are stored inline, numbers are real numeric cells, blanks are
 * omitted (empty cells), header rows are bold and frozen, and every sheet
 * carries an explicit dimension and column widths.
 *
 * Rows can be streamed straight into the ZIP entry, so workbook generation
 * stays bounded even with years of dense measurements.
 */
final class XlsxWriter {
    static final String MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    /** 1980-01-01T00:00:00Z: a fixed entry time keeps the generated archive reproducible. */
    private static final long ZIP_TIME = 315532800000L;

    record Sheet(String name, List<String> headers, List<List<Object>> rows) {}

    interface RowWriter { void write(List<?> cells) throws Exception; }
    interface RowProducer { void produce(RowWriter writer) throws Exception; }

    /** A worksheet whose rows are produced on demand while its ZIP entry is written. */
    record StreamSheet(String name, List<String> headers, int rowCount, RowProducer producer) {}

    private XlsxWriter() {}

    /** In-memory convenience writer used by tests and small workbooks. */
    static byte[] workbook(List<Sheet> sheets, Instant created) throws IOException {
        if (sheets == null || sheets.isEmpty()) throw new IllegalArgumentException("At least one sheet is required");
        var buffer = new ByteArrayOutputStream();
        var streaming = new java.util.ArrayList<StreamSheet>();
        for (var sheet : sheets) {
            streaming.add(new StreamSheet(sheet.name(), sheet.headers(), sheet.rows().size(), writer -> {
                for (var row : sheet.rows()) writer.write(row);
            }));
        }
        try {
            write(buffer, streaming, created);
        } catch (IOException error) {
            throw error;
        } catch (Exception error) {
            throw new IOException(error);
        }
        return buffer.toByteArray();
    }

    /** Streams a complete workbook into the target stream; closes the stream when finished. */
    static void write(OutputStream target, List<StreamSheet> sheets, Instant created) throws Exception {
        if (sheets == null || sheets.isEmpty()) throw new IllegalArgumentException("At least one sheet is required");
        String timestamp = created == null ? Instant.EPOCH.toString() : created.toString();
        try (var zip = new ZipOutputStream(target, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes(sheets.size()));
            put(zip, "_rels/.rels", rootRelationships());
            put(zip, "docProps/core.xml", coreProperties(timestamp));
            put(zip, "docProps/app.xml", appProperties());
            put(zip, "xl/workbook.xml", workbook(sheets));
            put(zip, "xl/_rels/workbook.xml.rels", workbookRelationships(sheets.size()));
            put(zip, "xl/styles.xml", styles());
            for (int i = 0; i < sheets.size(); i++) {
                var entry = new ZipEntry("xl/worksheets/sheet" + (i + 1) + ".xml");
                entry.setTime(ZIP_TIME);
                zip.putNextEntry(entry);
                writeWorksheet(zip, sheets.get(i));
                zip.closeEntry();
            }
        }
    }

    private static void put(ZipOutputStream zip, String name, String xml) throws IOException {
        var entry = new ZipEntry(name);
        entry.setTime(ZIP_TIME);
        zip.putNextEntry(entry);
        zip.write(xml.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void emit(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String contentTypes(int sheetCount) {
        var xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        xml.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">");
        xml.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>");
        xml.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>");
        xml.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
        for (int i = 1; i <= sheetCount; i++)
            xml.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        xml.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        xml.append("<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>");
        xml.append("<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>");
        xml.append("</Types>");
        return xml.toString();
    }

    private static String rootRelationships() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>"
                + "</Relationships>";
    }

    private static String coreProperties(String timestamp) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
                + " xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>Health Bridge export</dc:title><dc:creator>Health Bridge Public</dc:creator>"
                + "<cp:lastModifiedBy>Health Bridge Public</cp:lastModifiedBy>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + escape(timestamp) + "</dcterms:created>"
                + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">" + escape(timestamp) + "</dcterms:modified>"
                + "</cp:coreProperties>";
    }

    private static String appProperties() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\""
                + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"
                + "<Application>Health Bridge Public</Application></Properties>";
    }

    private static String workbook(List<StreamSheet> sheets) {
        var xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        xml.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
        for (int i = 0; i < sheets.size(); i++) {
            xml.append("<sheet name=\"").append(escape(sheets.get(i).name())).append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        xml.append("</sheets></workbook>");
        return xml.toString();
    }

    private static String workbookRelationships(int sheetCount) {
        var xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        xml.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= sheetCount; i++)
            xml.append("<Relationship Id=\"rId").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        xml.append("<Relationship Id=\"rId").append(sheetCount + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        xml.append("</Relationships>");
        return xml.toString();
    }

    private static String styles() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\">"
                + "<font><sz val=\"11\"/><color theme=\"1\"/><name val=\"Calibri\"/><family val=\"2\"/><scheme val=\"minor\"/></font>"
                + "<font><b/><sz val=\"11\"/><color theme=\"1\"/><name val=\"Calibri\"/><family val=\"2\"/><scheme val=\"minor\"/></font>"
                + "</fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "<dxfs count=\"0\"/>"
                + "<tableStyles count=\"0\" defaultTableStyle=\"TableStyleMedium2\" defaultPivotStyle=\"PivotStyleLight16\"/>"
                + "</styleSheet>";
    }

    private static void writeWorksheet(ZipOutputStream zip, StreamSheet sheet) throws Exception {
        int columns = Math.max(1, sheet.headers().size());
        int lastRow = 1 + sheet.rowCount();
        emit(zip, "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n");
        emit(zip, "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        emit(zip, "<dimension ref=\"A1:" + columnName(columns) + lastRow + "\"/>");
        emit(zip, "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/><selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/></sheetView></sheetViews>");
        emit(zip, "<sheetFormatPr defaultRowHeight=\"15\"/>");
        if ("Read Me".equals(sheet.name())) {
            emit(zip, "<cols><col min=\"1\" max=\"1\" width=\"14\" customWidth=\"1\"/><col min=\"2\" max=\"2\" width=\"26\" customWidth=\"1\"/><col min=\"3\" max=\"3\" width=\"100\" customWidth=\"1\"/></cols>");
        } else {
            emit(zip, "<cols><col min=\"1\" max=\"" + columns + "\" width=\"18\" customWidth=\"1\"/></cols>");
        }
        emit(zip, "<sheetData>");
        row(zip, 1, sheet.headers(), true);
        final int[] nextRow = {2};
        sheet.producer().produce(cells -> row(zip, nextRow[0]++, cells, false));
        emit(zip, "</sheetData></worksheet>");
    }

    private static void row(ZipOutputStream zip, int rowNumber, List<?> cells, boolean header) throws IOException {
        emit(zip, "<row r=\"" + rowNumber + "\">");
        for (int c = 0; c < cells.size(); c++) {
            Object value = cells.get(c);
            if (value == null) continue;
            String ref = columnName(c + 1) + rowNumber;
            if (header) {
                String text = value.toString();
                if (text.isEmpty()) {
                    emit(zip, "<c r=\"" + ref + "\" s=\"1\"/>");
                } else {
                    emit(zip, "<c r=\"" + ref + "\" s=\"1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + escape(text) + "</t></is></c>");
                }
            } else if (value instanceof Number number) {
                double d = number.doubleValue();
                if (!Double.isFinite(d)) continue;
                emit(zip, "<c r=\"" + ref + "\"><v>" + number(d) + "</v></c>");
            } else if (value instanceof Boolean flag) {
                emit(zip, "<c r=\"" + ref + "\" t=\"b\"><v>" + (flag ? "1" : "0") + "</v></c>");
            } else {
                String text = value.toString();
                if (text.isEmpty()) continue;
                emit(zip, "<c r=\"" + ref + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + escape(text) + "</t></is></c>");
            }
        }
        emit(zip, "</row>");
    }

    static String columnName(int column) {
        var name = new StringBuilder();
        while (column > 0) {
            int remainder = (column - 1) % 26;
            name.insert(0, (char) ('A' + remainder));
            column = (column - 1) / 26;
        }
        return name.toString();
    }

    static String number(double value) {
        if (value == 0) return "0";
        if (value == Math.rint(value) && Math.abs(value) < 1e15) return Long.toString((long) value);
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /** Escapes text for XML 1.0 and removes characters XML 1.0 does not allow. */
    static String escape(String value) {
        var out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            switch (cp) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> {
                    boolean allowed = cp == '\t' || cp == '\n' || cp == '\r'
                            || (cp >= 0x20 && cp <= 0xD7FF) || (cp >= 0xE000 && cp <= 0xFFFD)
                            || (cp >= 0x10000 && cp <= 0x10FFFF);
                    if (allowed) out.appendCodePoint(cp);
                }
            }
        }
        return out.toString();
    }
}

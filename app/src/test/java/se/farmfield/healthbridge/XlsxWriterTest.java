package se.farmfield.healthbridge;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import static org.junit.Assert.*;

/** Validates the pure-Java XLSX writer: ZIP integrity, OOXML parts, typed cells and escaping. */
public class XlsxWriterTest {
    static final Instant CREATED = Instant.parse("2026-12-16T10:00:00Z");

    static List<XlsxWriter.Sheet> sample() {
        var data = new ArrayList<List<Object>>();
        data.add(Arrays.asList("2026-11-30", 620d, ""));
        data.add(Arrays.asList("2026-12-01", "", "a < b & \"c\" > d"));
        data.add(Arrays.asList("2026-12-02", 24.667d, "ctrl\u0001char"));
        data.add(Arrays.asList("", 0d, "2026-12-03"));
        return List.of(
                new XlsxWriter.Sheet("Daily", List.of("date", "kcal_in", "note"), data),
                new XlsxWriter.Sheet("Read Me", List.of("Tab", "Column", "Note"), List.of(List.of("Daily", "sleep_min", "Blank means no measurement."))));
    }

    static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        var entries = new LinkedHashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) entries.put(entry.getName(), zip.readAllBytes());
        }
        return entries;
    }

    static Document parse(byte[] xml) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    static Element cell(Document sheet, String ref) {
        NodeList cells = sheet.getElementsByTagNameNS("*", "c");
        for (int i = 0; i < cells.getLength(); i++) {
            Element element = (Element) cells.item(i);
            if (ref.equals(element.getAttribute("r"))) return element;
        }
        return null;
    }

    static String text(Element cell) {
        if (cell == null) return null;
        NodeList textNodes = cell.getElementsByTagNameNS("*", "t");
        return textNodes.getLength() == 0 ? null : textNodes.item(0).getTextContent();
    }

    static String value(Element cell) {
        if (cell == null) return null;
        NodeList values = cell.getElementsByTagNameNS("*", "v");
        return values.getLength() == 0 ? null : values.item(0).getTextContent();
    }

    @Test public void workbookContainsAllRequiredPartsAndIsAValidZipWithGoodCrc() throws Exception {
        byte[] bytes = XlsxWriter.workbook(sample(), CREATED);
        var entries = unzip(bytes);
        for (String name : List.of("[Content_Types].xml", "_rels/.rels", "docProps/core.xml", "docProps/app.xml",
                "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml",
                "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml")) {
            assertTrue("Missing part " + name, entries.containsKey(name));
            assertTrue("Part should not be empty: " + name, entries.get(name).length > 0);
        }
        for (var entry : entries.entrySet()) {
            assertTrue("Every part in this workbook is XML: " + entry.getKey(), entry.getKey().endsWith(".xml") || entry.getKey().endsWith(".rels"));
            parse(entry.getValue());
        }
        // A real ZipFile read verifies every entry's compressed data and CRC.
        File temp = Files.createTempFile("xlsx-test", ".xlsx").toFile();
        try {
            Files.write(temp.toPath(), bytes);
            try (var zip = new ZipFile(temp)) {
                var all = zip.entries();
                int count = 0;
                while (all.hasMoreElements()) {
                    var entry = all.nextElement();
                    try (var input = zip.getInputStream(entry)) { assertTrue(input.readAllBytes().length > 0); }
                    count++;
                }
                assertEquals(entries.size(), count);
            }
        } finally { assertTrue(temp.delete()); }
    }

    @Test public void workbookListsSheetsInOrderWithRelationshipsAndContentTypes() throws Exception {
        var entries = unzip(XlsxWriter.workbook(sample(), CREATED));
        Document workbook = parse(entries.get("xl/workbook.xml"));
        var sheets = workbook.getElementsByTagNameNS("*", "sheet");
        assertEquals(2, sheets.getLength());
        assertEquals("Daily", ((Element) sheets.item(0)).getAttribute("name"));
        assertEquals("Read Me", ((Element) sheets.item(1)).getAttribute("name"));
        assertEquals("rId1", ((Element) sheets.item(0)).getAttribute("r:id"));
        assertEquals("rId2", ((Element) sheets.item(1)).getAttribute("r:id"));
        Document rels = parse(entries.get("xl/_rels/workbook.xml.rels"));
        assertEquals("worksheets/sheet1.xml", rels.getElementsByTagNameNS("*", "Relationship").item(0).getAttributes().getNamedItem("Target").getNodeValue());
        assertEquals("styles.xml", rels.getElementsByTagNameNS("*", "Relationship").item(2).getAttributes().getNamedItem("Target").getNodeValue());
        String types = new String(entries.get("[Content_Types].xml"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(types.contains("/xl/worksheets/sheet1.xml"));
        assertTrue(types.contains("/xl/worksheets/sheet2.xml"));
        assertTrue(types.contains("/xl/styles.xml"));
        String styles = new String(entries.get("xl/styles.xml"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(styles.contains("<b/>"));
        assertTrue(styles.contains("applyFont=\"1\""));
        assertTrue(styles.contains("cellStyles count=\"1\""));
        assertTrue(new String(entries.get("docProps/core.xml"), java.nio.charset.StandardCharsets.UTF_8).contains(CREATED.toString()));
    }

    @Test public void headersAreBoldInlineStringsWithFrozenTopRowAndRealDimensions() throws Exception {
        var entries = unzip(XlsxWriter.workbook(sample(), CREATED));
        Document sheet = parse(entries.get("xl/worksheets/sheet1.xml"));
        assertEquals("A1:C5", sheet.getDocumentElement().getElementsByTagNameNS("*", "dimension").item(0).getAttributes().getNamedItem("ref").getNodeValue());
        Element pane = (Element) sheet.getElementsByTagNameNS("*", "pane").item(0);
        assertEquals("1", pane.getAttribute("ySplit"));
        assertEquals("A2", pane.getAttribute("topLeftCell"));
        assertEquals("frozen", pane.getAttribute("state"));
        for (int i = 0; i < 3; i++) {
            Element header = cell(sheet, XlsxWriter.columnName(i + 1) + "1");
            assertNotNull(header);
            assertEquals("inlineStr", header.getAttribute("t"));
            assertEquals("1", header.getAttribute("s"));
            assertEquals(List.of("date", "kcal_in", "note").get(i), text(header));
        }
    }

    @Test public void numbersStayNumericStringsStayTextAndBlanksAreEmptyCells() throws Exception {
        var entries = unzip(XlsxWriter.workbook(sample(), CREATED));
        Document sheet = parse(entries.get("xl/worksheets/sheet1.xml"));

        Element date = cell(sheet, "A2");
        assertEquals("inlineStr", date.getAttribute("t"));
        assertEquals("2026-11-30", text(date));
        assertNull("Dates must not be converted to numbers", value(date));

        Element kcal = cell(sheet, "B2");
        assertEquals("Numeric cells have no t attribute", "", kcal.getAttribute("t"));
        assertEquals("620", value(kcal));
        assertNull(text(kcal));

        assertNull("Blank cells are omitted, so readers see an empty cell", cell(sheet, "C2"));
        assertNull("Blank numeric cell is empty", cell(sheet, "B3"));
        assertNull("Blank leading string is empty", cell(sheet, "A5"));

        Element decimal = cell(sheet, "B4");
        assertEquals("", decimal.getAttribute("t"));
        assertEquals("24.667", value(decimal));
        Element zero = cell(sheet, "B5");
        assertEquals("0", value(zero));
        assertEquals("inlineStr", cell(sheet, "C5").getAttribute("t"));
    }

    @Test public void stringsAreXmlEscapedAndIllegalXmlCharactersAreDropped() throws Exception {
        var entries = unzip(XlsxWriter.workbook(sample(), CREATED));
        String raw = new String(entries.get("xl/worksheets/sheet1.xml"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(raw.contains("a &lt; b &amp; &quot;c&quot; &gt; d"));
        assertFalse(raw.contains("ctrl\u0001char"));
        Document sheet = parse(entries.get("xl/worksheets/sheet1.xml"));
        assertEquals("a < b & \"c\" > d", text(cell(sheet, "C3")));
        assertEquals("ctrlchar", text(cell(sheet, "C4")));
        assertEquals("&amp;&lt;&gt;&quot;&apos;", XlsxWriter.escape("&<>\"'"));
    }

    @Test public void columnNamesAndNumbersFollowSpreadsheetConventions() {
        assertEquals("A", XlsxWriter.columnName(1));
        assertEquals("Z", XlsxWriter.columnName(26));
        assertEquals("AA", XlsxWriter.columnName(27));
        assertEquals("CN", XlsxWriter.columnName(92));
        assertEquals("620", XlsxWriter.number(620d));
        assertEquals("24.667", XlsxWriter.number(24.667d));
        assertEquals("0.001", XlsxWriter.number(0.001d));
        assertEquals("0", XlsxWriter.number(-0d));
    }

    @Test public void identicalInputsProduceTheSameReproducibleArchive() throws Exception {
        assertArrayEquals(XlsxWriter.workbook(sample(), CREATED), XlsxWriter.workbook(sample(), CREATED));
    }

    @Test public void emptyRowsStillWriteADimensionAndHeader() throws Exception {
        byte[] bytes = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Empty", List.of("a", "b"), List.of())), CREATED);
        Document sheet = parse(unzip(bytes).get("xl/worksheets/sheet1.xml"));
        assertEquals("A1:B1", sheet.getDocumentElement().getElementsByTagNameNS("*", "dimension").item(0).getAttributes().getNamedItem("ref").getNodeValue());
        assertEquals("a", text(cell(sheet, "A1")));
        assertEquals("b", text(cell(sheet, "B1")));
    }
}

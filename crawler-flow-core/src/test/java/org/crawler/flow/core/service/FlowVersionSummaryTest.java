package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class FlowVersionSummaryTest {
    @Test void versionListRequestsDatabaseCharacterCount() {
        class Jdbc extends JdbcTemplate {
            String query;
            @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
                query = sql;
                assertArrayEquals(new Object[]{"flow"}, args);
                return List.of();
            }
        }
        Jdbc jdbc = new Jdbc();
        assertTrue(new FlowVersionService(jdbc).list("flow").isEmpty());
        assertTrue(jdbc.query.toLowerCase(Locale.ROOT).contains("char_length(xml) as xmllength"));
    }

    @Test void summarySizesCountUnicodeCodePointsAndNullAsZero() {
        Map<String,Object> diff = FlowVersionService.diffSummary("中文😀", "A𠮷B");
        assertEquals(3, diff.get("sizeFrom"));
        assertEquals(3, diff.get("sizeTo"));
        diff = FlowVersionService.diffSummary(null, "");
        assertEquals(0, diff.get("sizeFrom"));
        assertEquals(0, diff.get("sizeTo"));
    }

    @Test void countsActualCellsWithEitherQuoteStyleWhitespaceAndReorderedAttributes() {
        String xml = "<mxGraphModel><root>"
            + "<mxCell id='n1' vertex = '1'/><mxCell vertex = \"1\" id='n2'/>"
            + "<mxCell id='e1' edge = '1'/><mxCell edge=\"1\" id='e2'/>"
            + "<mxCell vertex='0' edge='0'/><other vertex=\"1\" edge=\"1\"/>"
            + "<!-- <mxCell vertex=\"1\" edge=\"1\"/> -->"
            + "<label><![CDATA[<mxCell vertex=\"1\" edge=\"1\"/>]]></label>"
            + "<label>&lt;mxCell vertex=\"1\" edge=\"1\"/&gt;</label>"
            + "</root></mxGraphModel>";
        Map<String,Object> diff = FlowVersionService.diffSummary(xml, xml);
        assertEquals(2, diff.get("nodesFrom"));
        assertEquals(2, diff.get("nodesTo"));
        assertEquals(2, diff.get("edgesFrom"));
        assertEquals(2, diff.get("edgesTo"));
    }

    @Test void preservesShapeAndUniqueTrimmedLineSummaries() {
        String from = "<mxGraphModel>\n<root>\n"
            + "<mxCell vertex='1'><JsonProperty>{&quot;shape&quot;:&quot;start&quot;}</JsonProperty></mxCell>\n"
            + "</root>\n</mxGraphModel>";
        String extra = "<mxCell vertex='1'><JsonProperty>{\"shape\" : \"request\"}</JsonProperty></mxCell>";
        String to = from.replace("</root>", extra + "\n" + extra + "\n</root>");
        Map<String,Object> diff = FlowVersionService.diffSummary(from, to);
        assertEquals(Map.of("start", 1), diff.get("shapesFrom"));
        assertEquals(Map.of("start", 1, "request", 2), diff.get("shapesTo"));
        assertEquals(1, diff.get("linesAdded"));
        assertEquals(0, diff.get("linesRemoved"));
    }

    @Test void shapesComeOnlyFromRealCellProperties() {
        String xml = "<root>"
            + "<mxCell vertex='1'><JsonProperty as='data'>{&quot;shape&quot; : &quot;start&quot;}</JsonProperty></mxCell>"
            + "<mxCell vertex='1'><JsonProperty><![CDATA[{\"shape\":\"request\"}]]></JsonProperty></mxCell>"
            + "<!-- <mxCell vertex='1'><JsonProperty>{\"shape\":\"comment\"}</JsonProperty></mxCell> -->"
            + "<label><![CDATA[<mxCell><JsonProperty>{\"shape\":\"text\"}</JsonProperty></mxCell>]]></label>"
            + "<JsonProperty>{\"shape\":\"outside\"}</JsonProperty>"
            + "<mxCell><JsonProperty>{\"label\":\"shape\",\"options\":{\"shape\":\"nested\"}}</JsonProperty></mxCell>"
            + "<mxCell vertex='1'><JsonProperty>invalid JSON</JsonProperty></mxCell>"
            + "</root>";
        Map<String,Object> diff = FlowVersionService.diffSummary(xml, xml);
        assertEquals(3, diff.get("nodesFrom"));
        assertEquals(Map.of("start", 1, "request", 1), diff.get("shapesFrom"));
        assertEquals(Map.of("start", 1, "request", 1), diff.get("shapesTo"));
    }

    @Test void firstSaveWithEmptyPreviousXmlAndSpacedEncodedShapeIsSupported() {
        String xml = "<mxGraphModel><root><mxCell vertex = '1'>"
            + "<JsonProperty>{&quot;shape&quot; : &quot;start&quot;}</JsonProperty>"
            + "</mxCell></root></mxGraphModel>";
        Map<String,Object> diff = FlowVersionService.diffSummary("", xml);
        assertEquals(0, diff.get("nodesFrom"));
        assertEquals(1, diff.get("nodesTo"));
        assertEquals(Map.of(), diff.get("shapesFrom"));
        assertEquals(Map.of("start", 1), diff.get("shapesTo"));
        assertEquals(1, diff.get("linesAdded"));
    }

    @Test void malformedXmlKeepsSummaryAvailableWithoutCountingPartialCells() {
        String malformed = "<root><mxCell vertex=\"1\"/>";
        Map<String,Object> diff = assertDoesNotThrow(() -> FlowVersionService.diffSummary(malformed, null));
        assertEquals(0, diff.get("nodesFrom"));
        assertEquals(0, diff.get("edgesFrom"));
        assertEquals(malformed.length(), diff.get("sizeFrom"));
        assertEquals(1, diff.get("linesRemoved"));
    }

    @Test void rejectsDoctypeAndExternalResources() {
        for (String declaration : List.of(
                "<!DOCTYPE root SYSTEM 'http://127.0.0.1:1/forbidden'>",
                "<!DOCTYPE root [<!ENTITY external SYSTEM 'file:///forbidden'>]>",
                "<!DOCTYPE root [<!ENTITY cell '<mxCell vertex=\"1\"/>'>]>")) {
            String xml = declaration + "<root><mxCell vertex='1'/></root>";
            Map<String,Object> diff = assertDoesNotThrow(() -> FlowVersionService.diffSummary(xml, xml));
            assertEquals(0, diff.get("nodesFrom"));
            assertEquals(0, diff.get("edgesFrom"));
            assertEquals(Map.of(), diff.get("shapesFrom"));
        }
    }
}

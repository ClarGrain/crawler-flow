package com.crawler.flow.core.utils;

import com.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CrawlerFlowUtilsTest {
    private CrawlerNode load(String edgeProperties) {
        return CrawlerFlowUtils.loadXMLFromString("""
            <mxGraphModel><root>
              <mxCell id="0"><JsonProperty as="data">{"flowName":"test","threadCount":"1"}</JsonProperty></mxCell>
              <mxCell id="1" parent="0"/>
              <mxCell id="2" parent="1" vertex="1"><JsonProperty as="data">{"shape":"start"}</JsonProperty></mxCell>
              <mxCell id="3" parent="1" vertex="1"><JsonProperty as="data">{"shape":"output","output-name":["marker"],"output-value":["test"]}</JsonProperty></mxCell>
              <mxCell id="4" parent="1" edge="1" source="2" target="3"><mxGeometry as="geometry" relative="1"/>%s</mxCell>
            </root></mxGraphModel>
            """.formatted(edgeProperties));
    }

    @Test
    void unconditionalEdgeWithoutJsonPropertyLoadsAndConnectsOutput() {
        CrawlerNode root = load("");
        assertEquals("test", root.getStringJsonValue("flowName"));
        CrawlerNode start = root.getNextNodes().get(0);
        assertEquals("start", start.getStringJsonValue("shape"));
        CrawlerNode output = start.getNextNodes().get(0);
        assertEquals("output", output.getStringJsonValue("shape"));
        assertNull(output.getCondition(start.getNodeId()));
        assertEquals(List.of(Map.of("output-name", "marker", "output-value", "test")),
            output.getListJsonValue("output-name", "output-value"));
    }

    @Test
    void configuredEdgeConditionStillPreserved() {
        CrawlerNode start = load("<JsonProperty as=\"data\">{\"condition\":\"true\"}</JsonProperty>")
            .getNextNodes().get(0);
        assertEquals("true", start.getNextNodes().get(0).getCondition(start.getNodeId()));
    }
}

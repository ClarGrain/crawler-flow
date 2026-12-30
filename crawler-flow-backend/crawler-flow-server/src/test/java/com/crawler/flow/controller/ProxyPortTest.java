package com.crawler.flow.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.crawler.flow.core.model.ProxyConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProxyPortTest {
    private final ObjectMapper json = new ObjectMapper();
    private ProxyConfig read(String port) throws Exception {
        return json.readValue("{\"host\":\"example.invalid\",\"port\":"+port+"}", ProxyConfig.class);
    }

    @Test void fractionalNumbersMustNotBecomeUsableIntegers() throws Exception {
        assertNull(read("8.75").getPort());
        assertNull(read("\"2.7\"").getPort());
        assertNull(read("true").getPort());
        assertNull(read("2147483648").getPort());
        assertEquals(1, read("1").getPort());
        assertEquals(65535, read("\"65535\"").getPort());
        assertEquals(8080, json.readTree(json.writeValueAsBytes(read("8080"))).get("port").intValue());
    }
}

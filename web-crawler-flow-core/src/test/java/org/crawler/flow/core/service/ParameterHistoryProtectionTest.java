package org.crawler.flow.core.service;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParameterHistoryProtectionTest {
    @Test void redactsDeclaredAndCommonSensitiveFieldsAndNestedValues() {
        var schema=List.<Map<String,Object>>of(Map.of("name","custom","sensitive",true,"default","private"));
        var value=Map.<String,Object>of("custom","first-secret","apiKey","second-secret","page",2,
            "nested",Map.of("cookie","third-secret","keyword","normal"));
        var result=ParameterHistoryProtection.redact(schema,value);
        String json=com.alibaba.fastjson2.JSON.toJSONString(result);
        assertFalse(json.contains("first-secret"));
        assertFalse(json.contains("second-secret"));
        assertFalse(json.contains("third-secret"));
        assertEquals(2,result.get("page"));
        assertTrue(json.contains("normal"));
        assertFalse(ParameterHistoryProtection.publicSchema(schema).get(0).containsKey("default"));
        assertTrue(ParameterHistoryProtection.requiresFreshValues(null,Map.of("apiKey","secret")));
        assertFalse(ParameterHistoryProtection.requiresFreshValues(null,Map.of("keyword","normal","page",2)));
    }
    @Test void aPersistedRedactedHistoryCannotReplayEvenIfSchemaChanges(){
        var schema=List.<Map<String,Object>>of(Map.of("name","custom","sensitive",true));
        var history=ParameterHistoryProtection.redact(schema,Map.of("custom","private"));
        assertTrue(ParameterHistoryProtection.requiresFreshValues(null,history));
    }
}

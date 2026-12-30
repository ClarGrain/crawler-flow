package com.crawler.flow.controller;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EditorPreflightStatusTest {
    @Test void headUnsupportedIsNotTransportFailureOrActualRequestSuccess(){
        for(int status:List.of(405,501)){
            Map<String,Object> row=new LinkedHashMap<>();
            EditorPreviewController.describeHeadResponse(row,status);
            assertEquals("METHOD_UNSUPPORTED",row.get("status"));
            assertEquals("HEAD",row.get("probeMethod"));
            assertEquals(status,row.get("httpStatus"));
            assertTrue(row.get("message").toString().contains("实际请求未验证"));
        }
        Map<String,Object> row=new LinkedHashMap<>();
        EditorPreviewController.describeHeadResponse(row,403);
        assertEquals("HTTP_ERROR",row.get("status"));
        EditorPreviewController.describeHeadResponse(row,200);
        assertEquals("OK",row.get("status"));
    }
}

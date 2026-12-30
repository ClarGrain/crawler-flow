package org.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
class DataCenterWorkbookTest {
 @Test void createsValidZipWithEscapedTextAndNoFormulaCells()throws Exception{
  byte[] file=DataCenterWorkbook.write(List.of("名称"),List.of(Map.of("名称","=SUM(1)&<test>")));
  var parts=new HashMap<String,String>();
  try(var zip=new ZipInputStream(new ByteArrayInputStream(file))){for(ZipEntry e;(e=zip.getNextEntry())!=null;)parts.put(e.getName(),new String(zip.readAllBytes(),StandardCharsets.UTF_8));}
  assertEquals(5,parts.size());
  assertTrue(parts.get("xl/worksheets/sheet1.xml").contains("=SUM(1)&amp;&lt;test&gt;"));
  assertFalse(parts.get("xl/worksheets/sheet1.xml").contains("<f>"));
  assertTrue(parts.get("xl/worksheets/sheet1.xml").contains("名称"));
 }
}

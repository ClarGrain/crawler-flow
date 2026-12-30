package org.crawler.flow.core.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Minimal XLSX writer. Every value is an inline string, never an executable formula. */
public final class DataCenterWorkbook {
    private DataCenterWorkbook() {}
    public static byte[] write(List<String> fields,List<Map<String,Object>> rows){
        if(fields.size()>500||rows.size()>1048575)throw new IllegalArgumentException("导出超过 500 列或 1,048,575 行的限制");
        try(var bytes=new ByteArrayOutputStream();var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)){
            part(zip,"[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>");
            part(zip,"_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            part(zip,"xl/workbook.xml","<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"数据\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            part(zip,"xl/_rels/workbook.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            StringBuilder sheet=new StringBuilder("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews><sheetData>");
            row(sheet,fields);
            for(var data:rows){var values=new ArrayList<String>();for(String field:fields){Object v=data.get(field);values.add(v==null?"":String.valueOf(v));}row(sheet,values);}
            sheet.append("</sheetData></worksheet>");part(zip,"xl/worksheets/sheet1.xml",sheet.toString());zip.finish();return bytes.toByteArray();
        }catch(IOException e){throw new IllegalStateException("Excel 生成失败",e);}
    }
    private static void part(ZipOutputStream zip,String name,String xml)throws IOException{zip.putNextEntry(new ZipEntry(name));zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+xml).getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
    private static void row(StringBuilder xml,List<String> values){xml.append("<row>");for(String v:values)xml.append("<c t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(escape(v)).append("</t></is></c>");xml.append("</row>");}
    private static String escape(String s){if(s.codePointCount(0,s.length())>32767)throw new IllegalArgumentException("Excel 单元格超过 32767 字符，请改用 JSONL 导出；没有生成截断文件");var xml=new StringBuilder();s.codePoints().filter(c->c==9||c==10||c==13||c>=32&&c<=0xD7FF||c>=0xE000&&c<=0xFFFD||c>=0x10000&&c<=0x10FFFF).forEach(c->{switch(c){case '&'->xml.append("&amp;");case '<'->xml.append("&lt;");case '>'->xml.append("&gt;");default->xml.appendCodePoint(c);}});return xml.toString();}
}

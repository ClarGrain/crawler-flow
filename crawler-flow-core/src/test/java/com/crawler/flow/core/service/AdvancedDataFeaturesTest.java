package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import com.alibaba.fastjson2.JSON;
import java.util.*;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.zip.*;
import org.junit.jupiter.api.Test;

class AdvancedDataFeaturesTest {
    @Test void canonicalComparisonDoesNotTreatJsonFieldOrderAsAChange(){
        var first=new LinkedHashMap<String,Object>();first.put("price",10);first.put("name","x");
        var second=new LinkedHashMap<String,Object>();second.put("name","x");second.put("price",10);
        assertEquals(DataComparisonService.hash(JSON.toJSONString(DataComparisonService.canonical(first))),DataComparisonService.hash(JSON.toJSONString(DataComparisonService.canonical(second))));
    }
    @Test void schemaGeneratorHasNoArbitrarySqlSurface(){
        String sql=DataSourceGovernanceService.createSql("items",List.of(Map.of("name","price","type","NUMBER"),Map.of("name","title","type","VARCHAR","required",true)));
        assertEquals("create table items (price decimal(30,10), title varchar(1024) not null)",sql);
        assertThrows(IllegalArgumentException.class,()->DataSourceGovernanceService.createSql("items;drop table x",List.of(Map.of("name","x"))));
        assertThrows(IllegalArgumentException.class,()->DataSourceGovernanceService.createSql("items",List.of(Map.of("name","x","type","text); drop table x"))));
        assertThrows(IllegalArgumentException.class,()->DataSourceGovernanceService.createSql("items",List.of(Map.of("name","x"),Map.of("name","X"))));
    }
    @Test void imagePreviewReencodesToRasterAndRejectsNonImages()throws Exception{
        var image=new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB);var raw=new ByteArrayOutputStream();ImageIO.write(image,"png",raw);
        byte[] preview=DataImageService.sanitize(raw.toByteArray());
        assertEquals(3,ImageIO.read(new ByteArrayInputStream(preview)).getWidth());
        assertThrows(IllegalArgumentException.class,()->DataImageService.sanitize("<svg onload=alert(1)>".getBytes()));
    }
    @Test void workbookSupportsMoreThanFiveThousandRowsAndRefusesSilentCellTruncation()throws Exception{
        var rows=new ArrayList<Map<String,Object>>();for(int i=0;i<5100;i++)rows.add(Map.of("id",i));
        byte[] bytes=DataCenterWorkbook.write(List.of("id"),rows);
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){boolean found=false;ZipEntry part;
            while((part=zip.getNextEntry())!=null)if(part.getName().endsWith("sheet1.xml")){String sheet=new String(zip.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);assertTrue(sheet.contains(">5099<"));assertEquals(5101,sheet.split("<row>",-1).length-1);found=true;}
            assertTrue(found);
        }
        assertThrows(IllegalArgumentException.class,()->DataCenterWorkbook.write(List.of("x"),List.of(Map.of("x","x".repeat(32768)))));
    }
    @Test void priceMonitoringHandlesCurrencyZeroAndBoundary(){
        assertTrue(DataChangeService.exceeds("£10.00","£11.01",10));
        assertFalse(DataChangeService.exceeds("10","11",10));
        assertTrue(DataChangeService.exceeds("0","1",100));
        assertFalse(DataChangeService.exceeds("not-number","100",10));
    }
    @Test void analysisCountsMissingFieldsBeforeTheirFirstAppearance(){
        var aggregate=new DataAnalysisService.Accumulator("price","哪些字段有空值");
        aggregate.accept(Map.of("price",1));aggregate.accept(Map.of("price",2,"new",true));
        var result=aggregate.finish(2);assertEquals(1L,((Map<?,?>)result.get("empty")).get("new"));
    }
    @Test void analysisParsesCurrenciesAndAggregatesWholeScope(){
        var aggregate=new DataAnalysisService.Accumulator("price","价格的平均值");
        for(int i=0;i<6000;i++)aggregate.accept(Map.of("price","£10"));
        var result=aggregate.finish(6000);
        assertEquals(6000L,result.get("rows"));assertEquals(new java.math.BigDecimal("10.00000000"),result.get("average"));
    }
    @Test void perFlowPersistenceCapCannotExceedGlobalBudget(){
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){return (T)Long.valueOf(1);}
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){return List.of();}
            @Override public int update(String sql,Object...args){return 1;}
        };
        var policy=new DataLifecycleService(jdbc,new DataCenterService(jdbc),null);
        assertThrows(IllegalArgumentException.class,()->policy.save("tenant","flow",Map.of("persistRows",10001)));
        assertThrows(IllegalArgumentException.class,()->policy.save("tenant","flow",Map.of("persistRows",-1)));
        assertEquals(10000,policy.save("tenant","flow",Map.of("persistRows",500)).get("globalPersistRows"));
    }
    @Test void explicitQualityActionDefaultsToReportAndRejectsUnknownModes(){
        assertEquals("report",DataQualityAcceptanceService.normalize(Map.of()).get("action"));
        assertEquals("block",DataQualityAcceptanceService.normalize(Map.of("action","block")).get("action"));
        assertThrows(IllegalArgumentException.class,()->DataQualityAcceptanceService.normalize(Map.of("action","delete")));
    }
}

package org.crawler.flow.controller;

import java.lang.reflect.Proxy;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipInputStream;
import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.DataCenterService;

/** Offline controller regression harness with no server or database dependency. */
public class DataCenterExportRegression {
    static class Dataset extends DataCenterService {
        String sort;boolean desc;
        Dataset(){super(null);}
        @Override public List<String> exportColumns(String tenant,String flow,String execution,List<String> requested){
            if(requested!=null&&!List.of("amount").containsAll(requested))throw new IllegalArgumentException("invalid column");
            return requested==null?List.of("amount"):requested;
        }
        @Override public List<Map<String,Object>> completeRows(String tenant,String flow,String execution,String q,String sort,boolean desc){this.sort=sort;this.desc=desc;return List.of();}
    }
    public static void main(String[] args)throws Exception{
        var dataset=new Dataset();var controller=new DataCenterController(dataset);
        var request=(HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class[]{HttpServletRequest.class},(p,m,a)->null);
        byte[] bytes=controller.excel("flow","execution","absent","amount",true,"[\"amount\"]",request).getBody();
        if(!"amount".equals(dataset.sort)||!dataset.desc)throw new AssertionError("explicit sort was lost");
        String sheet="";
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8)){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry())if(entry.getName().equals("xl/worksheets/sheet1.xml"))sheet=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
        }
        if(!sheet.contains(">amount</t>")||sheet.split("<row>",-1).length!=2)throw new AssertionError("zero matches must retain exactly the header");
        try{controller.excel("flow","execution","absent",null,false,"[\"invalid\"]",request);throw new AssertionError("invalid column accepted");}catch(IllegalArgumentException expected){}
        System.out.println("PASS XLSX sort forwarding, empty filtered header and invalid column rejection");
    }
}

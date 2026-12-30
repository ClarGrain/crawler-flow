package com.crawler.flow.controller;

import java.lang.reflect.Proxy;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import com.crawler.flow.core.service.ApiKeyService;
import com.crawler.flow.security.AuthInterceptor;

public final class ApiKeyPrincipalTenantRegression {
    static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    static HttpServletRequest request(String principal,String sessionTenant){
        HttpSession session=sessionTenant==null?null:(HttpSession)Proxy.newProxyInstance(
            HttpSession.class.getClassLoader(),new Class<?>[]{HttpSession.class},
            (proxy,method,args)->method.getName().equals("getAttribute")&&AuthInterceptor.SESSION_TENANT.equals(args[0])?sessionTenant:null);
        return (HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
            new Class<?>[]{HttpServletRequest.class},(proxy,method,args)->switch(method.getName()){
                case "getAttribute" -> ApiKeyService.REQUEST_TENANT.equals(args[0])?principal:null;
                case "getSession" -> session;
                case "getParameter" -> "client-supplied-untrusted-tenant";
                default -> null;
            });
    }

    static void verifiedKeyScopeWinsWithoutUsingClientParameters(){
        check("tenant-a".equals(CrawlerFlowController.tenant(request("tenant-a",null))),"verified key fell back to default");
        check("tenant-a".equals(CrawlerFlowController.tenant(request("tenant-a","tenant-b"))),"verified request scope was ignored");
        check("tenant-b".equals(CrawlerFlowController.tenant(request(null,"tenant-b"))),"session compatibility changed");
        check("default".equals(CrawlerFlowController.tenant(request(null,null))),"legacy default changed");
        check("default".equals(CrawlerFlowController.tenant(null)),"null request compatibility changed");
    }
    public static void main(String[] args){
        verifiedKeyScopeWinsWithoutUsingClientParameters();
        System.out.println("API key request tenant regression passed");
    }
}

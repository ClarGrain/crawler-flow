package com.crawler.flow.core.job;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.service.*;
import org.junit.jupiter.api.Test;
import org.quartz.*;
import org.springframework.beans.factory.ObjectProvider;

class ScheduledDefinitionRefreshTest {
    static class TriggerableJob extends CrawlerJob {
        void fire(JobExecutionContext context)throws Exception{executeInternal(context);}
    }
    static class Flows extends CrawlerFlowService {
        CrawlerFlow current;
        @Override public CrawlerFlow get(String id){if(current==null)throw new IllegalArgumentException("removed");return current;}
    }
    static class Queue extends ExecutionQueueService {
        CrawlerFlow received;
        Queue(){super(null,null,null,1,1,true,"UTC","skip");}
        @Override public Map<String,Object> submit(CrawlerFlow flow,String trigger,Date next){received=flow;return Map.of();}
    }
    @Test @SuppressWarnings("unchecked") void scheduledTriggerUsesCurrentXmlAndSkipsDisabledAndArchived()throws Exception{
        var service=new Flows();var queue=new Queue();var job=new TriggerableJob();
        var old=new CrawlerFlow();old.setId("flow");old.setXml("old");old.setEnabled("1");
        var current=new CrawlerFlow();current.setId("flow");current.setXml("rolled-back");current.setEnabled("1");service.current=current;
        Field enabled=CrawlerJob.class.getDeclaredField("crawlerJobEnable");enabled.setAccessible(true);enabled.set(job,true);
        Field queued=CrawlerJob.class.getDeclaredField("taskQueue");queued.setAccessible(true);queued.set(job,queue);
        Field provider=CrawlerJob.class.getDeclaredField("crawlerFlowServiceProvider");provider.setAccessible(true);Object previous=provider.get(null);
        var objectProvider=(ObjectProvider<CrawlerFlowService>)Proxy.newProxyInstance(ObjectProvider.class.getClassLoader(),new Class[]{ObjectProvider.class},(p,m,a)->service);
        job.setCrawlerFlowService(objectProvider);
        var data=new JobDataMap();data.put(CrawlerJobManager.JOB_PARAM_NAME,old);
        var context=(JobExecutionContext)Proxy.newProxyInstance(JobExecutionContext.class.getClassLoader(),new Class[]{JobExecutionContext.class},(p,m,a)->switch(m.getName()){case "getMergedJobDataMap"->data;case "getNextFireTime"->new Date();default->null;});
        try{
            job.fire(context);assertSame(current,queue.received);assertEquals("rolled-back",queue.received.getXml());
            queue.received=null;current.setEnabled("0");job.fire(context);assertNull(queue.received);
            service.current=null;job.fire(context);assertNull(queue.received);
        }finally{provider.set(null,previous);queue.close();}
    }
}

package com.crawler.flow.core.service;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;

class LocalNaturalAnalysisTest {
    static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    static void rejected(Runnable action,String reason){try{action.run();throw new AssertionError(reason);}catch(IllegalArgumentException expected){}}
    static Map<String,Object> book(String name,String price,Object stock){return Map.of("书名",name,"价格",price,"库存",stock);}
    static final class Fixture {
        final Map<String,List<Map<String,Object>>> rows=new LinkedHashMap<>();
        final Map<String,LocalDate> dates=new LinkedHashMap<>();
        Fixture(){
            dates.put("old",LocalDate.of(2027,4,9));dates.put("new",LocalDate.of(2027,4,10));
            rows.put("old",List.of(book("A","£10","In stock"),book("B","£20","In stock"),book("C","£40","In stock")));
            rows.put("new",List.of(book("A","£12","In stock"),book("B","£19","Out of stock"),book("C","£60",0)));
        }
        final DataCenterService data=new DataCenterService(null){
            @Override public void guard(String tenant,String flow){check(tenant.equals("tenant-a")&&flow.equals("books"),"wrong tenant or dataset");}
            @Override public long visit(String tenant,String flow,String execution,String query,Consumer<Map<String,Object>> consumer){
                guard(tenant,flow);long count=0;
                for(var entry:rows.entrySet())if(execution==null||execution.isBlank()||execution.equals(entry.getKey())){
                    for(var row:entry.getValue()){consumer.accept(row);count++;}
                }
                return count;
            }
            @Override public List<Map<String,Object>> completeRows(String tenant,String flow,String execution,String query){
                guard(tenant,flow);return rows.getOrDefault(execution,List.of());
            }
        };
        DataAnalysisService service()throws Exception{
            DataAnalysisService service=new DataAnalysisService(data);
            JdbcTemplate jdbc=new JdbcTemplate(){
                @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                    check(args[0].equals("books")&&args[1].equals("tenant-a"),"metadata query must include flow and tenant");
                    Instant from=((Timestamp)args[2]).toInstant(),until=((Timestamp)args[3]).toInstant();
                    List<Map<String,Object>> result=new ArrayList<>();
                    for(var entry:dates.entrySet()){
                        Timestamp time=Timestamp.from(entry.getValue().atTime(9,0).atZone(ZoneId.of("Asia/Shanghai")).toInstant());
                        if(!time.toInstant().isBefore(from)&&time.toInstant().isBefore(until))result.add(Map.of("id",entry.getKey(),"start_time",time));
                    }
                    return result;
                }
            };
            set(service,"jdbc",jdbc);set(service,"clock",Clock.fixed(Instant.parse("2027-04-10T04:00:00Z"),ZoneId.of("Asia/Shanghai")));
            return service;
        }
    }
    static void set(Object instance,String name,Object value)throws Exception{Field f=DataAnalysisService.class.getDeclaredField(name);f.setAccessible(true);f.set(instance,value);}

    @org.junit.jupiter.api.Test void chineseDatesAndCurrencyUnitsAreExplicit(){
        LocalDate today=LocalDate.of(2027,4,10);
        check(DataAnalysisService.timeRange("最近七天价格趋势",today).from().equals(LocalDate.of(2027,4,4)),"Chinese seven-day range");
        check(DataAnalysisService.timeRange("过去一个月价格趋势",today).from().equals(LocalDate.of(2027,3,11)),"one-month range");
        check(DataAnalysisService.timeRange("最近7天到今天的价格趋势",today).from().equals(LocalDate.of(2027,4,4)),"relative range priority");
        check(DataAnalysisService.timeRange("今天库存",today).from().equals(today),"today range");
        check(DataAnalysisService.timeRange("昨天和今天价格",today).from().equals(today.minusDays(1)),"yesterday comparison");
        rejected(()->DataAnalysisService.timeRange("过去0天",today),"zero range was accepted");
        rejected(()->DataAnalysisService.timeRange("近9999天",today),"unbounded range was accepted");
        rejected(()->DataAnalysisService.timeRange("近一千天",today),"unbounded Chinese range was accepted");
        var measured=DataAnalysisService.measure("￥1,234.50元/斤");
        check(measured!=null&&measured.value().compareTo(new BigDecimal("1234.50"))==0&&measured.unit().equals("CNY/斤"),"currency-unit parsing");
        check(DataAnalysisService.measure("not a price")==null,"nonnumeric value was guessed");
    }

    @org.junit.jupiter.api.Test @SuppressWarnings("unchecked")
    void actualBookFieldsResolveAndPriceChangesAreRanked()throws Exception{
        var fixture=new Fixture();
        var result=fixture.service().analyze("tenant-a","books",null,"","过去一个月按书名比较价格，哪些图书涨价最多",null,null);
        check(result.get("operation").equals("涨价排行")&&result.get("field").equals("价格")&&result.get("keyField").equals("书名"),"actual field inference");
        var groups=(List<Map<String,Object>>)result.get("units");
        var changed=(List<Map<String,Object>>)groups.get(0).get("items");
        check(groups.get(0).get("unit").equals("GBP")&&changed.size()==2,"upward comparison must exclude decreases");
        check(changed.get(0).get("key").equals("C")&&changed.get(1).get("key").equals("A"),"ranking by actual increase");
        check(((BigDecimal)changed.get(0).get("difference")).compareTo(new BigDecimal("20"))==0,"price delta");
    }

    @org.junit.jupiter.api.Test @SuppressWarnings("unchecked")
    void dailyTrendAndStockQuestionsUseCompleteSelectedScope()throws Exception{
        var fixture=new Fixture();var service=fixture.service();
        var result=service.analyze("tenant-a","books",null,"","最近七天价格趋势",null,null);
        var points=(List<Map<String,Object>>)result.get("points");
        check(points.size()==7,"missing empty dates");
        check(result.get("field").equals("价格")&&((Number)result.get("rows")).intValue()==6,"trend range/field");
        check(((Number)points.get(6).get("rows")).intValue()==3,"current day rows");
        var stock=service.analyze("tenant-a","books",null,"","哪些图书缺货或库存为0",null,null);
        check(stock.get("field").equals("库存")&&((Number)stock.get("matches")).intValue()==2,"stock status and numeric zero");
        var today=service.analyze("tenant-a","books",null,"","今天有多少行数据",null,null);
        check(((Number)today.get("rows")).intValue()==3,"today must not include yesterday");
    }

    @org.junit.jupiter.api.Test @SuppressWarnings("unchecked")
    void outliersAreSeparatedByCurrencyAndInvalidValuesAreShown()throws Exception{
        Fixture fixture=new Fixture();fixture.dates.clear();fixture.dates.put("new",LocalDate.of(2027,4,10));fixture.rows.clear();
        fixture.rows.put("new",List.of(book("A","£10",1),book("B","£11",1),book("C","£12",1),book("D","£999",1),
            book("E","$1",1),book("F","$2",1),book("G","$3",1),book("H","$4",1),book("I","待定",1)));
        var result=fixture.service().analyze("tenant-a","books",null,"","价格有哪些异常值",null,null);
        check(((Number)result.get("matches")).intValue()==2,"IQR and invalid price");
        check(((List<?>)result.get("thresholds")).size()==2,"currencies must not share thresholds");
        check(((Number)result.get("invalidNumericRows")).intValue()==1,"invalid numeric count");
    }

    @org.junit.jupiter.api.Test void unknownFieldsAndPredictionsAreNotInvented()throws Exception{
        var service=new Fixture().service();
        rejected(()->service.analyze("tenant-a","books",null,"","最近7天评分趋势",null,null),"unknown score field silently became price");
        rejected(()->service.analyze("tenant-a","books",null,"","预测明天图书价格",null,null),"future prediction was guessed");
        rejected(()->service.analyze("tenant-a","books",null,"","价格平均值","不存在",null),"nonexistent explicit field accepted");
    }

    public static void main(String[] args)throws Exception{
        var tests=new LocalNaturalAnalysisTest();
        tests.chineseDatesAndCurrencyUnitsAreExplicit();
        tests.actualBookFieldsResolveAndPriceChangesAreRanked();
        tests.dailyTrendAndStockQuestionsUseCompleteSelectedScope();
        tests.outliersAreSeparatedByCurrencyAndInvalidValuesAreShown();
        tests.unknownFieldsAndPredictionsAreNotInvented();
        System.out.println("Local natural analysis: 5 checks passed");
    }
}

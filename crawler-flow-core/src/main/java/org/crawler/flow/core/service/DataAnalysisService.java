package org.crawler.flow.core.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Deterministic local question parsing. No external models, generated SQL or outbound data. */
@Service
public class DataAnalysisService {
    private final DataCenterService data;
    @Autowired(required=false) private JdbcTemplate jdbc;
    private Clock clock=Clock.systemDefaultZone();
    private static final int MAX_BATCHES=1000,MAX_VALUES=250000,MAX_PREVIEW=100;
    public DataAnalysisService(DataCenterService data){this.data=data;}

    public Map<String,Object> analyze(String tenant,String flow,String execution,String query,String question,String explicitField){
        return analyze(tenant,flow,execution,query,question,explicitField,null);
    }

    public Map<String,Object> analyze(String tenant,String flow,String execution,String query,String question,String explicitField,String explicitKey){
        String text=Objects.toString(question,"").trim();
        if(text.length()>1000)throw new IllegalArgumentException("问题最多 1000 字符");
        if(contains(text,"预测","预计","将来","为什么","原因","明天","下个月","下月","下周"))throw new IllegalArgumentException("本地分析只解释已有数据，不做未来预测或因果推断。可问：过去7天价格趋势、按书名比较涨价、库存缺货、价格异常值");
        if(text.isBlank())throw new IllegalArgumentException("请提问，例如“最近7天价格趋势”“哪些图书涨价最多”“库存里哪些缺货”");
        data.guard(tenant,flow);
        LocalDate today=LocalDate.now(clock);
        TimeRange range=timeRange(text,today);
        boolean trend=contains(text,"趋势","走势","每天","每日","按天");
        boolean changes=!trend&&contains(text,"涨","降价","降幅","价格变化","价格变动","比上","比较价格","对比价格");
        boolean stock=!trend&&!changes&&contains(text,"缺货","无货","售罄","售完","库存为0","库存等于0","out of stock");
        boolean anomalies=!trend&&!changes&&!stock&&contains(text,"异常","离群","极端","不正常");
        if(changes&&!range.explicit())range=new TimeRange(today.minusDays(365),today.plusDays(1),false);
        List<Batch> batches=null;
        if(range.explicit()||trend||changes){
            batches=batches(tenant,flow,range,changes);
            if(changes)batches=compareBatches(batches,execution,range.explicit());
            else if(execution!=null&&!execution.isBlank()){
                String selected=execution;
                batches=batches.stream().filter(batch->batch.id().equals(selected)).toList();
            }
            if(batches.isEmpty())throw new IllegalArgumentException("所选时间和批次范围没有已结束的运行记录，请调整时间或选择全部批次");
        }
        Scope scope=new Scope(tenant,flow,execution,query,batches);
        Set<String> fields=new LinkedHashSet<>();
        scope.visit(row->{fields.addAll(row.keySet());if(fields.size()>500)throw new IllegalArgumentException("分析字段超过500个，请选择单个批次");});
        boolean rowTrend=trend&&contains(text,"行数","采集量","输出量","数据量","条数","记录数","数量");
        String field=resolveField(fields,explicitField,text,stock?"stock":"number",!(rowTrend||!trend&&!changes&&!stock&&!anomalies&&!numericQuestion(text)));
        Map<String,Object> result;
        if(changes)result=changes(scope,fields,field,resolveKey(fields,explicitKey,text),text);
        else if(trend)result=trend(scope,field,rowTrend,range,today);
        else if(stock)result=stock(scope,field);
        else if(anomalies)result=anomalies(scope,field);
        else{
            Accumulator aggregate=new Accumulator(field,text);
            long count=scope.visit(aggregate::accept);result=aggregate.finish(count);
        }
        result.put("question",text);result.put("field",field);
        result.put("resolvedFields",fields);
        result.put("scope","完整所选数据，本机规则化分析；不调用外部模型，不执行生成的 SQL");
        result.put("time",Map.of("from",range.from().toString(),"to",range.until().minusDays(1).toString(),
            "timezone",clock.getZone().getId(),"applied",batches!=null));
        result.put("batchIds",batches==null?(execution==null||execution.isBlank()?List.of():List.of(execution)):batches.stream().map(Batch::id).toList());
        result.put("timeBasis","执行开始日期；每日含当天所有选中批次，重复采集的同一对象不会自动去重");
        result.put("notes",List.of("货币和计量单位分别统计，不做汇率或单位换算","预览最多100条，计数和聚合使用完整所选范围","不推测网页未提供的值，无法识别字段时需在下拉框明确选择"));
        return result;
    }

    static boolean contains(String value,String... terms){
        String lower=value.toLowerCase(Locale.ROOT);
        return Arrays.stream(terms).anyMatch(term->lower.contains(term.toLowerCase(Locale.ROOT)));
    }
    private static boolean numericQuestion(String q){return contains(q,"平均","最大","最小","总和","合计","求和","前10","前 10","排名","中位","价格","金额","最高","最低");}
    record TimeRange(LocalDate from,LocalDate until,boolean explicit){}
    static TimeRange timeRange(String q,LocalDate today){
        LocalDate from=today.minusDays(6),until=today.plusDays(1);boolean explicit=false;
        Matcher dates=Pattern.compile("(\\d{4}-\\d{2}-\\d{2})\\s*(?:到|至|~|～)\\s*(\\d{4}-\\d{2}-\\d{2})").matcher(q);
        Matcher relative=Pattern.compile("(?:过去|最近|近|前)\\s*([0-9]{1,4}|[零一二两三四五六七八九十百千万]+)\\s*(天|日|周|个月|月)").matcher(q);
        try{
            if(dates.find()){from=LocalDate.parse(dates.group(1));until=LocalDate.parse(dates.group(2)).plusDays(1);explicit=true;}
            else if(relative.find()){
                int n=chineseInt(relative.group(1));
                if(n<1||n>366)throw new IllegalArgumentException("分析时间需为1–366天（或相应月份）");
                from=switch(relative.group(2)){case "周"->today.minusDays(n*7L-1);case "月","个月"->today.minusMonths(n).plusDays(1);default->today.minusDays(n-1L);};
                explicit=true;
            }
            else if(contains(q,"过去一年","最近一年","近一年")){from=today.minusYears(1).plusDays(1);explicit=true;}
            else if(contains(q,"去年")){until=LocalDate.of(today.getYear(),1,1);from=until.minusYears(1);explicit=true;}
            else if(contains(q,"本月","这个月")){from=today.withDayOfMonth(1);explicit=true;}
            else if(contains(q,"上个月","上月")){until=today.withDayOfMonth(1);from=until.minusMonths(1);explicit=true;}
            else if(contains(q,"本周","这周")){from=today.minusDays(today.getDayOfWeek().getValue()-1);explicit=true;}
            else if(contains(q,"上周","上星期")){until=today.minusDays(today.getDayOfWeek().getValue()-1);from=until.minusWeeks(1);explicit=true;}
            else if(contains(q,"昨天","昨日")&&contains(q,"今天","今日")){from=today.minusDays(1);explicit=true;}
            else if(contains(q,"昨天","昨日")){from=today.minusDays(1);until=today;explicit=true;}
            else if(contains(q,"今天","今日")){from=today;explicit=true;}
        }catch(DateTimeException e){throw new IllegalArgumentException("日期无效，请使用 YYYY-MM-DD 到 YYYY-MM-DD");}
        long days=java.time.temporal.ChronoUnit.DAYS.between(from,until);
        if(days<1||days>366||until.isAfter(today.plusDays(1)))throw new IllegalArgumentException("分析日期范围应为今天以前的1–366天");
        return new TimeRange(from,until,explicit);
    }
    static int chineseInt(String value){
        if(value.matches("[0-9]+"))return Integer.parseInt(value);
        String digits="零一二三四五六七八九";int result=0,current=0;
        for(char c:value.toCharArray()){
            if(c=='两'){current=2;continue;}
            int digit=digits.indexOf(c);if(digit>=0){current=digit;continue;}
            if(c=='十'){result+=(current==0?1:current)*10;current=0;}
            else if(c=='百'){result+=(current==0?1:current)*100;current=0;}
            else if(c=='千'){result+=(current==0?1:current)*1000;current=0;}
            else if(c=='万'){result+=(current==0?1:current)*10000;current=0;}
            else throw new IllegalArgumentException("不能识别时间数字");
        }
        return result+current;
    }

    record Batch(String id,LocalDate day){}
    private List<Batch> batches(String tenant,String flow,TimeRange range,boolean comparison){
        if(jdbc==null)throw new IllegalArgumentException("时间和批次分析尚未初始化");
        String eligible=comparison?" and r.status in ('SUCCESS','PARTIALLY_SUCCEEDED') and exists(select 1 from sp_execution_output o where o.execution_id=r.id)":"";
        var rows=jdbc.queryForList("""
            select r.id,r.start_time from sp_execution_record r join sp_flow f on f.id=r.flow_id
            where r.flow_id=? and coalesce(f.tenant_id,'default')=? and r.end_time is not null
            and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL'))
            and r.start_time>=? and r.start_time<?
            """+eligible+" order by r.start_time,r.id limit 1001",flow,tenant,Timestamp.from(range.from().atStartOfDay(clock.getZone()).toInstant()),
            Timestamp.from(range.until().atStartOfDay(clock.getZone()).toInstant()));
        if(rows.size()>MAX_BATCHES)throw new IllegalArgumentException("范围超过1000个批次，请缩小日期或选择单次执行");
        List<Batch> result=new ArrayList<>();
        for(var row:rows){
            Object raw=row.get("start_time");LocalDate day;
            if(raw instanceof java.sql.Date date)day=date.toLocalDate();
            else if(raw instanceof java.util.Date date)day=date.toInstant().atZone(clock.getZone()).toLocalDate();
            else if(raw instanceof LocalDateTime date)day=date.toLocalDate();
            else day=LocalDate.parse(String.valueOf(raw).substring(0,10));
            result.add(new Batch(String.valueOf(row.get("id")),day));
        }
        return result;
    }
    static List<Batch> compareBatches(List<Batch> batches,String selected,boolean interval){
        if(selected!=null&&!selected.isBlank()){
            int index=-1;for(int i=0;i<batches.size();i++)if(batches.get(i).id().equals(selected))index=i;
            if(index<1)throw new IllegalArgumentException("所选批次在时间范围内没有上一批次，请选择全部批次或扩大日期范围");
            return List.of(batches.get(index-1),batches.get(index));
        }
        if(batches.size()<2)throw new IllegalArgumentException("至少需要两个已结束批次才能比较涨跌，请扩大日期范围");
        return interval?List.of(batches.get(0),batches.get(batches.size()-1)):batches.subList(batches.size()-2,batches.size());
    }

    private final class Scope {
        final String tenant,flow,execution,query;final List<Batch> batches;
        Scope(String tenant,String flow,String execution,String query,List<Batch> batches){this.tenant=tenant;this.flow=flow;this.execution=execution;this.query=query;this.batches=batches;}
        long visit(Consumer<Map<String,Object>> consumer){
            if(batches==null)return data.visit(tenant,flow,execution,query,consumer);
            long count=0;for(var batch:batches)count+=data.visit(tenant,flow,batch.id(),query,consumer);return count;
        }
    }
    static String resolveField(Set<String> fields,String explicit,String question,String kind,boolean required){
        if(explicit!=null&&!explicit.isBlank()){
            if(!fields.contains(explicit))throw new IllegalArgumentException("所选字段不在当前数据中："+explicit);
            return explicit;
        }
        List<String> mentioned=fields.stream().filter(field->!field.isBlank()&&question.replace("按"+field,"").replace("以"+field,"").contains(field)).sorted(Comparator.comparingInt(String::length).reversed()).toList();
        if(!mentioned.isEmpty()){
            List<String> valueFields=mentioned.stream().filter(field->kind.equals("stock")
                ?contains(field,"库存","stock","availability","inventory"):contains(field,"价","金额","费用","price","amount","cost")).toList();
            return valueFields.isEmpty()?mentioned.get(0):valueFields.get(0);
        }
        if(kind.equals("number")&&!contains(question,"价","金额","费用","成本","price","amount","cost","贵","便宜","涨","降","数值","异常")){
            if(required)throw new IllegalArgumentException("没有识别到实际字段，请在“分析字段”中明确选择");
            return "";
        }
        String[] aliases=kind.equals("stock")?new String[]{"库存","可用库存","库存状态","availability","stock","inventory","存量"}
            :new String[]{"价格","现价","售价","单价","金额","price","amount","cost","总价","费用"};
        for(String alias:aliases){
            List<String> candidates=fields.stream().filter(field->field.equalsIgnoreCase(alias)).toList();
            if(candidates.size()==1)return candidates.get(0);
        }
        List<String> candidates=fields.stream().filter(field->Arrays.stream(aliases).anyMatch(alias->field.toLowerCase(Locale.ROOT).contains(alias.toLowerCase(Locale.ROOT)))).toList();
        if(candidates.size()==1)return candidates.get(0);
        if(required)throw new IllegalArgumentException(candidates.size()>1?"匹配多个分析字段，请在“分析字段”中明确选择："+String.join("、",candidates):"没有找到对应字段，请在“分析字段”中明确选择");
        return "";
    }
    static String resolveKey(Set<String> fields,String explicit,String question){
        if(explicit!=null&&!explicit.isBlank()){
            if(!fields.contains(explicit))throw new IllegalArgumentException("唯一键字段不在当前数据中");return explicit;
        }
        for(String field:fields)if(question.contains("按"+field)||question.contains("以"+field))return field;
        for(String candidate:List.of("商品ID","图书ID","书名","商品名称","菜名","名称","标题","id","sku","name","title","编号","详情地址"))
            for(String field:fields)if(field.equalsIgnoreCase(candidate))return field;
        throw new IllegalArgumentException("请为价格比较选择唯一键，例如书名、商品ID或详情地址");
    }

    record Measure(BigDecimal value,String unit){}
    static Measure measure(Object raw){
        if(raw==null)return null;
        String s=String.valueOf(raw).trim();
        if(s.length()>256||s.isBlank())return null;
        String unit="";
        String[][] currencies={{"人民币","CNY"},{"RMB","CNY"},{"CNY","CNY"},{"GBP","GBP"},{"USD","USD"},{"EUR","EUR"},{"英镑","GBP"},{"美元","USD"},{"欧元","EUR"},{"£","GBP"},{"¥","CNY"},{"￥","CNY"},{"$","USD"},{"€","EUR"}};
        for(String[] currency:currencies)if(s.regionMatches(true,0,currency[0],0,currency[0].length())){unit=currency[1];s=s.substring(currency[0].length()).trim();break;}
        Matcher suffix=Pattern.compile("(?i)^(.*?)(元(?:/[^\\s]{1,12})?|GBP|USD|CNY|RMB|EUR|英镑|美元|欧元|件|本|个|%|/[^\\s]{1,12})$").matcher(s);
        if(suffix.matches()){
            s=suffix.group(1).trim();String tail=suffix.group(2);
            if(tail.startsWith("元")){if(!unit.isBlank()&&!unit.equals("CNY"))return null;unit="CNY"+tail.substring(1);}
            else if(tail.startsWith("/"))unit+=tail;
            else if(Set.of("件","本","个","%").contains(tail))unit=unit.isBlank()?tail:unit+"/"+tail;
            else{
                String normalized=tail.toUpperCase(Locale.ROOT).replace("RMB","CNY").replace("英镑","GBP").replace("美元","USD").replace("欧元","EUR");
                if(!unit.isBlank()&&!unit.equals(normalized))return null;unit=normalized;
            }
        }
        s=s.replace(",","");
        if(!s.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,2})?"))return null;
        try{
            BigDecimal n=new BigDecimal(s);
            if(n.precision()>100||Math.abs(n.scale())>100)return null;
            return new Measure(n,unit.isBlank()?"未标注":unit);
        }catch(NumberFormatException e){return null;}
    }
    static final class Stats {
        long count;BigDecimal sum=BigDecimal.ZERO,min,max;
        void add(BigDecimal n){count++;sum=sum.add(n);min=min==null?n:min.min(n);max=max==null?n:max.max(n);}
        Map<String,Object> json(String unit){
            var out=new LinkedHashMap<String,Object>();out.put("unit",unit);out.put("numericRows",count);
            out.put("min",min);out.put("max",max);out.put("sum",sum);
            out.put("average",count==0?null:sum.divide(BigDecimal.valueOf(count),8,RoundingMode.HALF_UP));return out;
        }
    }
    private Map<String,Object> trend(Scope scope,String field,boolean counts,TimeRange range,LocalDate today){
        Map<LocalDate,Map<String,Stats>> daily=new TreeMap<>();Map<LocalDate,Long> rowCounts=new TreeMap<>();
        long total=0;long[] numeric={0};
        for(var batch:scope.batches){
            long count=data.visit(scope.tenant,scope.flow,batch.id(),scope.query,row->{
                if(counts)return;Measure value=measure(row.get(field));if(value==null)return;
                numeric[0]++;
                daily.computeIfAbsent(batch.day(),k->new TreeMap<>()).computeIfAbsent(value.unit(),k->new Stats()).add(value.value());
            });
            rowCounts.merge(batch.day(),count,Long::sum);total+=count;
        }
        if(!counts&&numeric[0]==0)throw new IllegalArgumentException("该字段在所选时间没有可解析数值；库存状态可用“哪些缺货”筛选");
        List<Map<String,Object>> points=new ArrayList<>();
        for(LocalDate date=range.from();date.isBefore(range.until());date=date.plusDays(1)){
            var point=new LinkedHashMap<String,Object>();point.put("date",date.toString());point.put("rows",rowCounts.getOrDefault(date,0L));
            point.put("units",daily.getOrDefault(date,Map.of()).entrySet().stream().map(entry->entry.getValue().json(entry.getKey())).toList());points.add(point);
        }
        var result=new LinkedHashMap<String,Object>();result.put("operation",counts?"按日数据量趋势":"按日字段趋势");
        result.put("rows",total);result.put("numericRows",numeric[0]);result.put("excludedRows",counts?0:total-numeric[0]);result.put("points",points);result.put("appliedDefaultDays",!range.explicit()?7:null);return result;
    }
    static boolean outOfStock(Object raw){
        if(raw==null)return false;
        Measure number=measure(raw);if(number!=null)return number.value().signum()==0;
        String value=String.valueOf(raw).toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").trim();
        return contains(value,"out of stock","sold out","缺货","无货","售罄","售完","暂无库存","not available")
            ||value.matches("(?:库存|stock)\\s*[:：]?\\s*0(?:\\.0+)?(?:件|本|个)?");
    }
    private Map<String,Object> stock(Scope scope,String field){
        var preview=new ArrayList<Map<String,Object>>();long[] matches={0},missing={0};
        long total=scope.visit(row->{
            Object raw=row.get(field);if(raw==null||String.valueOf(raw).isBlank())missing[0]++;
            if(outOfStock(raw)){matches[0]++;if(preview.size()<MAX_PREVIEW)preview.add(row);}
        });
        var result=new LinkedHashMap<String,Object>();result.put("operation","缺货筛选");result.put("rows",total);
        result.put("matches",matches[0]);result.put("missingStockRows",missing[0]);result.put("items",preview);
        result.put("previewLimit",MAX_PREVIEW);result.put("rule","数值零，或明确的缺货/售罄/Out of stock 文案；空值不自动视作缺货");return result;
    }
    private Map<String,Object> changes(Scope scope,Set<String> fields,String field,String key,String question){
        Batch before=scope.batches.get(0),after=scope.batches.get(1);
        List<Map<String,Object>> old=data.completeRows(scope.tenant,scope.flow,before.id(),scope.query);
        List<Map<String,Object>> current=data.completeRows(scope.tenant,scope.flow,after.id(),scope.query);
        Map<String,Map<String,Object>> indexed=new LinkedHashMap<>();
        for(var row:old){
            String id=key(row,key);
            if(indexed.putIfAbsent(id,row)!=null)throw new IllegalArgumentException("上一批次的唯一键重复，请改选唯一键");
        }
        Set<String> seen=new HashSet<>();Map<String,List<Map<String,Object>>> ranked=new TreeMap<>();
        long excluded=0,added=0,unitMismatch=0,unchanged=0,removed=0;boolean down=contains(question,"降","跌","便宜"),up=!down&&contains(question,"涨","贵");
        for(var row:current){
            String id=key(row,key);
            if(!seen.add(id))throw new IllegalArgumentException("当前批次的唯一键重复，请改选唯一键");
            Map<String,Object> previous=indexed.get(id);
            if(previous==null){added++;continue;}
            Measure a=measure(previous.get(field)),b=measure(row.get(field));
            if(a==null||b==null){excluded++;continue;}
            if(!a.unit().equals(b.unit())){unitMismatch++;continue;}
            BigDecimal delta=b.value().subtract(a.value());
            if(delta.signum()==0){unchanged++;continue;}
            if(up&&delta.signum()<0||down&&delta.signum()>0)continue;
            var item=new LinkedHashMap<String,Object>();item.put("key",row.get(key));
            item.put("before",previous.get(field));item.put("after",row.get(field));item.put("difference",delta);
            item.put("percent",a.value().signum()==0?null:delta.multiply(BigDecimal.valueOf(100)).divide(a.value().abs(),8,RoundingMode.HALF_UP));
            item.put("zeroBase",a.value().signum()==0);
            ranked.computeIfAbsent(b.unit(),u->new ArrayList<>()).add(item);
        }
        for(String id:indexed.keySet())if(!seen.contains(id))removed++;
        int limit=20;Matcher top=Pattern.compile("(?:前|top\\s*)([0-9]{1,3})",Pattern.CASE_INSENSITIVE).matcher(question);
        if(top.find())limit=Math.min(100,Math.max(1,Integer.parseInt(top.group(1))));
        List<Map<String,Object>> groups=new ArrayList<>();boolean percentage=contains(question,"涨幅","降幅","百分比","比例");
        for(var group:ranked.entrySet()){
            var rows=group.getValue();
            rows.sort((a,b)->{
                BigDecimal x=(BigDecimal)a.get(percentage?"percent":"difference"),y=(BigDecimal)b.get(percentage?"percent":"difference");
                if(x==null||y==null)return x==null?(y==null?0:1):-1;
                return y.abs().compareTo(x.abs());
            });
            groups.add(Map.of("unit",group.getKey(),"matched",rows.size(),"items",rows.subList(0,Math.min(limit,rows.size()))));
        }
        var result=new LinkedHashMap<String,Object>();result.put("operation",down?"降价排行":up?"涨价排行":"价格变化排行");result.put("keyField",key);
        result.put("beforeExecution",before.id());result.put("beforeDate",before.day().toString());
        result.put("afterExecution",after.id());result.put("afterDate",after.day().toString());
        result.put("beforeRows",old.size());result.put("afterRows",current.size());result.put("rows",current.size());
        result.put("units",groups);result.put("added",added);result.put("removed",removed);result.put("unchanged",unchanged);
        result.put("invalidNumericRows",excluded);result.put("unitMismatchRows",unitMismatch);result.put("rankingLimit",limit);
        result.put("rankingBasis",percentage?"绝对涨跌百分比；原值为0不定义涨幅，排在最后":"绝对金额变化；不同单位分别排行");
        return result;
    }
    static String key(Map<String,Object> row,String field){
        Object value=row.get(field);
        if(value==null||String.valueOf(value).isBlank())throw new IllegalArgumentException("唯一键字段含空值，请改选字段");
        String result=com.alibaba.fastjson2.JSON.toJSONString(DataComparisonService.canonical(value));
        if(result.length()>8192)throw new IllegalArgumentException("唯一键值过长，请改选字段");
        return result;
    }
    static BigDecimal quantile(List<BigDecimal> sorted,double q){
        if(sorted.isEmpty())return null;
        double position=(sorted.size()-1)*q;int lower=(int)position,upper=(int)Math.ceil(position);
        return sorted.get(lower).add(sorted.get(upper).subtract(sorted.get(lower)).multiply(BigDecimal.valueOf(position-lower)));
    }
    private Map<String,Object> anomalies(Scope scope,String field){
        Map<String,List<BigDecimal>> values=new TreeMap<>();long[] count={0};
        long total=scope.visit(row->{
            Measure measure=measure(row.get(field));if(measure==null)return;
            if(++count[0]>MAX_VALUES)throw new IllegalArgumentException("异常分析超过25万个有效数值，请缩小日期或选择单个批次");
            values.computeIfAbsent(measure.unit(),unit->new ArrayList<>()).add(measure.value());
        });
        Map<String,BigDecimal[]> bounds=new TreeMap<>();List<Map<String,Object>> methods=new ArrayList<>();
        for(var entry:values.entrySet()){
            var numbers=entry.getValue();numbers.sort(Comparator.naturalOrder());
            var definition=new LinkedHashMap<String,Object>();definition.put("unit",entry.getKey());definition.put("count",numbers.size());
            if(numbers.size()>=4){
                BigDecimal q1=quantile(numbers,.25),q3=quantile(numbers,.75),margin=q3.subtract(q1).multiply(new BigDecimal("1.5"));
                BigDecimal low=q1.subtract(margin),high=q3.add(margin);bounds.put(entry.getKey(),new BigDecimal[]{low,high});
                definition.put("lower",low);definition.put("upper",high);definition.put("method","IQR 1.5倍四分位距");
            }else definition.put("method","有效数值少于4条，不判断统计离群");
            methods.add(definition);
        }
        List<Map<String,Object>> preview=new ArrayList<>();long[] matches={0},invalid={0};
        boolean price=contains(field,"价","金额","费用","price","amount","cost");
        scope.visit(row->{
            Object raw=row.get(field);Measure m=measure(raw);String reason=null;
            if(m==null){invalid[0]++;reason="字段为空或不能解析为数值";}
            else if(price&&m.value().signum()<0)reason="价格为负数";
            else if(bounds.containsKey(m.unit())){
                var limit=bounds.get(m.unit());if(m.value().compareTo(limit[0])<0||m.value().compareTo(limit[1])>0)reason="超出IQR阈值";
            }
            if(reason!=null){matches[0]++;if(preview.size()<MAX_PREVIEW)preview.add(Map.of("row",row,"reason",reason));}
        });
        var result=new LinkedHashMap<String,Object>();result.put("operation","数值异常分析");result.put("rows",total);result.put("numericRows",count[0]);
        result.put("matches",matches[0]);result.put("invalidNumericRows",invalid[0]);result.put("thresholds",methods);
        result.put("items",preview);result.put("previewLimit",MAX_PREVIEW);result.put("rule","每种货币/计量单位独立判断；无效值及价格负值单独列出");return result;
    }

    static final class Accumulator {
        final String field,question;
        final Map<String,Long> empty=new TreeMap<>(),groups=new HashMap<>();
        final Set<String> hashes=new HashSet<>();
        final PriorityQueue<BigDecimal> top=new PriorityQueue<>();
        final Map<String,Stats> unitStats=new TreeMap<>();
        BigDecimal sum=BigDecimal.ZERO,min,max;
        long numbers=0,duplicates=0,processed=0;
        boolean duplicateLimited=false,groupLimited=false;
        Accumulator(String field,String question){this.field=Objects.toString(field,"");this.question=question;}
        void accept(Map<String,Object> row){
            empty.keySet().forEach(k->{if(!row.containsKey(k))empty.merge(k,1L,Long::sum);});
            for(var item:row.entrySet()){
                if(empty.size()>500)throw new IllegalArgumentException("字段超过 500，请按批次分析");
                empty.putIfAbsent(item.getKey(),processed);
                if(item.getValue()==null||String.valueOf(item.getValue()).isBlank())empty.merge(item.getKey(),1L,Long::sum);
            }
            processed++;
            String hash=DataComparisonService.hash(com.alibaba.fastjson2.JSON.toJSONString(DataComparisonService.canonical(row)));
            if(hashes.size()<250000){if(!hashes.add(hash))duplicates++;}else if(hashes.contains(hash))duplicates++;else duplicateLimited=true;
            if(field.isBlank())return;
            Object raw=row.get(field);String value=raw==null?"(空)":String.valueOf(raw);
            if(groups.size()<5000||groups.containsKey(value))groups.merge(value,1L,Long::sum);else groupLimited=true;
            if(raw==null||value.isBlank())return;
            try{
                Measure parsed=measure(raw);
                if(parsed==null)throw new NumberFormatException();
                BigDecimal n=parsed.value();
                unitStats.computeIfAbsent(parsed.unit(),unit->new Stats()).add(n);
                if(n.precision()>100)throw new NumberFormatException();
                numbers++;sum=sum.add(n);min=min==null?n:min.min(n);max=max==null?n:max.max(n);
                top.add(n);if(top.size()>10)top.poll();
            }catch(NumberFormatException ignored){}
        }
        Map<String,Object> finish(long count){
            var result=new LinkedHashMap<String,Object>();result.put("scope","完整筛选范围，规则化本地分析，不调用外部模型");result.put("rows",count);result.put("field",field);result.put("question",question);
            if(question.matches("(?s).*(分组|分类|频次|分布|最多|出现|每种).*")){
                if(field.isBlank())throw new IllegalArgumentException("分组统计请选择字段");
                result.put("operation","分组频次");result.put("groups",groups.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()).limit(50).map(e->Map.of("value",e.getKey(),"count",e.getValue())).toList());
                result.put("groupsLimited",groupLimited);result.put("groupDistinctLimit",5000);
            }else if(question.matches("(?s).*(重复|去重).*")){
                result.put("operation","重复检测");result.put("duplicateRows",duplicates);result.put("distinctRows",hashes.size());result.put("limited",duplicateLimited);
                if(duplicateLimited)throw new IllegalArgumentException("超过 250000 个不同数据指纹，请按执行批次分别检测重复，未返回不完整结论");
            }else if(question.matches("(?s).*(空|缺失|完整).*")){result.put("operation","空值统计");result.put("empty",empty);}
            else if(question.matches("(?s).*(平均|最大|最小|总和|求和|前\\s*10|排名|中位|价格|涨|降).*")){
                if(field.isBlank()||numbers==0)throw new IllegalArgumentException("请选择含数值的分析字段");
                if(question.contains("中位"))throw new IllegalArgumentException("中位数请使用数值排序后分页定位中间项；当前提供均值、极值和总和");
                if(unitStats.size()>1){
                    result.put("operation","按单位数值聚合");result.put("numericRows",numbers);result.put("excludedRows",count-numbers);
                    result.put("units",unitStats.entrySet().stream().map(entry->entry.getValue().json(entry.getKey())).toList());return result;
                }
                result.put("operation","数值聚合");result.put("unit",unitStats.isEmpty()?"未标注":unitStats.keySet().iterator().next());result.put("numericRows",numbers);result.put("excludedRows",count-numbers);result.put("min",min);result.put("max",max);result.put("sum",sum);result.put("average",sum.divide(BigDecimal.valueOf(numbers),8,java.math.RoundingMode.HALF_UP));result.put("top10",top.stream().sorted(Comparator.reverseOrder()).toList());
            }else if(question.matches("(?s).*(多少|行数|数量|总数|数据).*")){result.put("operation","计数");}
            else throw new IllegalArgumentException("支持本地问题：多少行、字段空值、重复检测、价格平均值、按字段分组频次、前 10 排名。请选择对应字段");
            return result;
        }
    }
}

/* 仪表盘和资源监控共用图表。空样本保留缺口，不将缺失评分画成 0。 */
(function(){
    'use strict';
    const el=id=>document.getElementById(id);
    const panel=el('insights');
    if(!panel)return;
    const resources=panel.dataset.mode==='resources';
    const ranges=resources?{1:'1 小时',24:'24 小时',168:'7 天',720:'30 天',2160:'90 天'}:{7:'7 天',14:'14 天',30:'30 天',90:'90 天'};
    const metrics=resources?{cpu:'进程 CPU (%)',heap:'堆内存 (MB)',threads:'线程数',connections:'连接数',active:'运行峰值',waiting:'排队峰值',storage:'数据库 (MB)'}:
        {rows:'输出行数',quality:'平均质量分',duration:'平均耗时 (秒)',runs:'执行次数'};
    let range=resources?24:7, metric=Object.keys(metrics)[0], focus='', model, generation=0;
    const create=(tag,text,cls)=>{
        const n=document.createElement(tag);
        if(text!=null)n.textContent=text;
        if(cls)n.className=cls;
        return n;
    };
    const head=create('div',null,'op-toolbar'), tools=create('div',null,'op-stack');
    const label=create('h2',resources?'实例历史趋势':'流程表现与质量排行');
    const select=create('select');
    select.setAttribute('aria-label','指标');
    for(const [key,title] of Object.entries(metrics))select.add(new Option(title,key));
    const periods=create('div',null,'op-filter');
    for(const [n,title] of Object.entries(ranges)){
        const btn=create('button',title);
        btn.type='button';btn.dataset.range=n;
        btn.onclick=()=>{range=Number(n);focus='';load();};periods.append(btn);
    }
    const subtitle=create('div','','op-note'), plot=create('div',null,'op-plot');
    const ranking=create('div',null,'op-ranking');
    const feedback=create('p','','op-error');feedback.role='status';
    select.onchange=()=>{metric=select.value;draw();};
    tools.append(select,periods);head.append(label,tools);panel.append(head,feedback,plot,subtitle,ranking);
    function value(r){return r[metric]==null?null:Number(r[metric])/(metric==='duration'?1000:1);}
    function fmt(n){return n==null?'—':n.toLocaleString('zh-CN',{maximumFractionDigits:2});}
    function draw(){
        if(!model)return;
        const data=resources?model:model.days;
        const index=resources?null:model.flows.find(r=>r.id===focus);
        plot.replaceChildren();ranking.replaceChildren();
        if(!data?.length){subtitle.textContent='暂无采样，服务启动后每分钟记录一次。';return;}
        let max=Math.max(metric==='quality'||metric==='cpu'?100:1,...data.map(value).filter(x=>x!=null));
        const chart=create('div',null,'op-bars');
        const tooltip=create('div',null,'op-readout');
        for(const r of data){
            const v=value(r),when=resources?new Date(r.sampled).toLocaleString('zh-CN',{hour12:false}):r.date;
            const bar=create('button');
            bar.type='button';
            const col=create('span');
            col.style.height=v==null?'0':Math.max(1,v*100/max)+'%';
            bar.append(col);
            const desc=when+' · '+metrics[metric]+' '+fmt(v);
            bar.title=desc;bar.setAttribute('aria-label',desc);
            bar.onfocus=bar.onmouseenter=bar.onclick=()=>{tooltip.textContent=desc;};
            chart.append(bar);
        }
        const axis=create('div',null,'op-axis');
        const time=r=>resources?new Date(r.sampled).toLocaleString('zh-CN',{month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}):r.date;
        axis.append(create('span',time(data[0])),create('span','峰值 '+fmt(Math.max(...data.map(value).filter(v=>v!=null))) ),create('span',time(data[data.length-1])));
        if(!data.some(r=>value(r)!=null))axis.children[1].textContent='没有有效样本';
        tooltip.textContent=chart.lastElementChild.title;
        plot.append(tooltip,chart,axis);
        subtitle.textContent=resources?'采样周期 1 分钟，保留 90 天。CPU、堆内存、线程和连接数按时段取平均，其余显示峰值。':
            '按已结束的执行统计。评分结合运行状态、输出、空值和重复率，满分 100。选择流程查看单独趋势。';
        if(resources)return;
        if(index){
            const clear=create('button','× 返回全部流程','ws-btn');
            clear.onclick=()=>{focus='';load();};ranking.append(clear);
        }
        const sorted=model.flows.slice().sort((a,b)=>(value(b)??-1)-(value(a)??-1));
        if(!sorted.length)ranking.append(create('p','当前时间范围内没有已完成的流程。','op-note'));
        for(const [i,row] of sorted.entries()){
            const line=create('div',null,'op-rank');
            const name=create('button',(i+1)+'　'+row.name);name.type='button';
            name.onclick=()=>{focus=row.id;load();};
            const result=create('a','最近结果 ↗');result.href='history.html?view=results#execution='+encodeURIComponent(row.last);
            line.append(name,create('span',metrics[metric]+' '+fmt(value(row))),create('span',row.quality+' 分','op-score'),result);
            ranking.append(line);
        }
    }
    async function load(){
        const id=++generation;
        for(const b of periods.children)b.setAttribute('aria-pressed',String(+b.dataset.range===range));
        const path=resources?'monitor/series?hours='+range:'insights?days='+range+'&flowId='+encodeURIComponent(focus);
        try{
            const r=await fetch('/crawler/workspace/'+path), result=await r.json();
            if(id!==generation)return;
            if(!r.ok||result.code!==1)throw Error(result.message||'趋势读取失败');
            model=result.data;feedback.textContent='';draw();
        }catch(e){if(id===generation)feedback.textContent=e.message;}
    }
    el(resources?'reload':'gf-refresh')?.addEventListener('click',load);
    setInterval(()=>{if(!document.hidden&&panel.offsetWidth)load();},60000);
    load();
})();

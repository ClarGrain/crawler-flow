(function(){
    'use strict';
    const page=document.body.dataset.workspace, $=id=>document.getElementById(id);
    const panel=$('panel'), metrics=$('metrics'), status=$('ws-status');
    function node(tag, text, cls){
        const n=document.createElement(tag);
        if(text!=null)n.textContent=text;
        if(cls)n.className=cls;
        return n;
    }
    function metric(label,value,ratio){
        const box=node('article');
        box.append(node('span',label,'ws-meta'),node('strong',value??'—'));
        if(ratio!=null && ratio>=0){
            const meter=node('progress');
            meter.setAttribute('aria-label',label);
            meter.value=Math.min(1,ratio);
            box.append(meter);
        }
        metrics.append(box);
    }
    function link(url,title){
        const a=node('a',title);
        a.href=url;
        return a;
    }
    async function api(path,options){
        const resp=await fetch('/crawler/workspace/'+path,options);
        if(resp.status===401){location.replace('login.html');return;}
        const result=await resp.json();
        if(!resp.ok || result.code!==1)throw new Error(result.message||'读取失败');
        return result.data;
    }
    const bytes=n=>n==null?'—':n>=1073741824?(n/1073741824).toFixed(2)+' GB':(n/1048576).toFixed(1)+' MB';
    function monitor(s){
        const mb=s.heapMax>0?s.heapMax:null;
        metric('进程 CPU',s.cpu>=0?(s.cpu*100).toFixed(1)+'%':'—',s.cpu);
        metric('JVM 堆内存',bytes(s.heapUsed)+' / '+bytes(mb),mb?s.heapUsed/mb:null);
        metric('活跃连接 / 连接池上限',s.maxConnections?s.connections+' / '+s.maxConnections:'未提供',s.connections/s.maxConnections);
        metric('JVM 线程',s.threads);
        metric('数据库空间（估算）',bytes(s.storage));
        metric('执行中 / 并发上限',s.active+' / '+s.maxConcurrent,s.active/s.maxConcurrent);
        metric('排队中 / 队列上限',s.queued+' / '+s.queueCapacity,s.queued/s.queueCapacity);
        metric('本次连续运行',Math.floor(s.uptime/3600000)+' 时 '+Math.floor(s.uptime/60000)%60+' 分');
        panel.append(node('h2','运行配置'));
        const settings={'应用版本':s.version,'调度服务':s.schedulerEnabled?'开启':'关闭','选择器定时检查':s.selectorEnabled?'开启':'关闭','时区':s.timezone,'单次保存上限':(s.maxRows>0?s.maxRows:10000)+' 行','最后更新':new Date(s.now).toLocaleString('zh-CN')};
        for(const [key,val] of Object.entries(settings)){
            const row=node('div',null,'ws-day');
            row.append(node('span',key,'ws-meta'),node('b',val));panel.append(row);
        }
        const links=node('div',null,'ws-actions');
        links.append(link('tasks.html','查看运行任务 →'),link('calendar.html','查看调度日历 →'));panel.append(links);
    }
    function plus(date,n){
        const day=new Date(date+'T00:00:00Z');
        day.setUTCDate(day.getUTCDate()+n);
        return day.toISOString().slice(0,10);
    }
    function calendar(s){
        $('date').value=s.date;
        metric('全局调度',s.schedulerEnabled?'已开启':'已关闭');
        metric('调度时区',s.timezone);
        metric('已配置定时的流程',s.flows.length);
        metric('错过执行时',s.misfirePolicy==='skip'?'跳过':'补跑一次');
        if(!s.flows.length){
            const empty=node('div',null,'ws-empty');
            empty.append('还没有配置定时调度的流程。',link('crawlerList.html','到爬虫列表设置 Cron →'));panel.append(empty);return;
        }
        panel.append(node('h2','每个流程每天最多预览 6 个触发时间'));
        const coverage=s.conflictCoverage;
        if(coverage){
            const format=instant=>{try{return new Date(instant).toLocaleString('zh-CN',{timeZone:coverage.timezone==='Z'?'UTC':coverage.timezone});}catch(_){return instant+'（UTC）';}};
            panel.append(node('p','冲突检查窗口（'+coverage.timezone+'，结束不含）：'+format(coverage.from)+' – '+format(coverage.requestedUntil)+'。检查 '+coverage.checkedEvents+' 个已启用流程的触发事件。','ws-meta'));
            if(!coverage.complete){
                const skipped=coverage.excludedFlows||[];
                panel.append(node('p','检查覆盖不完整：已检查至 '+format(coverage.until)+'（不含）；'+
                    (skipped.length?'无法检查配置无效的流程：'+skipped.map(f=>f.name).join('、')+'。':'')+
                    '未检查区间或流程不能视为无冲突。','ws-error'));
            }
            if(coverage.conflictCount){
                panel.append(node('p','发现 '+coverage.conflictCount+' 个同刻触发时间（'+(s.schedulerEnabled?'已启用调度':'潜在计划，全局调度已关闭')+'），请考虑并发上限和错峰。','ws-error'));
                if(coverage.resultsTruncated)panel.append(node('p','详细结果仅列出前 '+s.conflicts.length+' 项。','ws-meta'));
            }else if(coverage.complete)panel.append(node('p','检查窗口内没有已启用流程的同刻触发冲突。','ws-meta'));
            if(s.conflicts?.length){
                const details=node('details');details.append(node('summary','查看同刻触发明细（'+s.conflicts.length+' 项）'));
                for(const conflict of s.conflicts){
                    const item=node('div',null,'ws-day'), participants=node('div');
                    item.append(node('time',format(conflict.instant)+'（'+coverage.timezone+'）'));
                    for(const flow of conflict.participants||[]){
                        const entry=node('div',null,'ws-event');
                        entry.append(link('editor.html?id='+encodeURIComponent(flow.id),flow.name),node('code',flow.localTime.replace('T',' ')+' · '+flow.timezone));participants.append(entry);
                    }
                    item.append(participants);details.append(item);
                }
                panel.append(details);
            }
        }else if(s.conflicts?.length)panel.append(node('p','发现 '+s.conflicts.length+' 个同刻触发时间，请考虑并发上限和错峰。','ws-error'));
        for(let i=0;i<7;i++){
            const day=plus(s.date,i), row=node('div',null,'ws-day');
            const time=node('time',day+' 周'+'日一二三四五六'[new Date(day).getUTCDay()]);
            const events=node('div');
            for(const flow of s.flows){
                const times=flow.days?.[i]||[];
                if(!times.length&&!flow.error)continue;
                const entry=node('div',null,'ws-event');
                const action=link('editor.html?id='+encodeURIComponent(flow.id),flow.name);
                action.title=flow.cron+' · '+flow.timezone;
                entry.append(action,node('span',flow.enabled!=='1'?'未启用':s.schedulerEnabled?'已启用':'全局已关','ws-meta'),
                    node('code',(flow.timezone?s.timezone===flow.timezone?'':flow.timezone+' ':'')+(flow.error || times.slice(0,6).join(' · ')+(times.length>6?' …':''))));
                events.append(entry);
            }
            if(!events.childElementCount)events.append(node('span','当天没有计划','ws-meta'));
            row.append(time,events);panel.append(row);
        }
    }
    function trash(rows){
        if(!rows.length){panel.append(node('div','回收站为空。移入的流程可以从这里恢复。','ws-empty'));return;}
        const wrap=node('div',null,'gf-table-wrap'),table=node('table',null,'gf-table');
        const head=table.createTHead().insertRow();
        ['流程','移除人','移除时间','调度表达式','操作'].forEach(t=>head.append(node('th',t)));
        const body=table.createTBody();
        for(const row of rows){
            const tr=body.insertRow();tr.dataset.trashId=row.id;
            for(const v of [row.name,row.deleted_by,String(row.deleted_at||'').replace('T',' ').slice(0,19),row.cron])tr.insertCell().textContent=v||'—';
            const btn=node('button','恢复','ws-btn');
            btn.onclick=async()=>{
                if(!confirm('恢复「'+row.name+'」并保持停用？'))return;
                btn.disabled=true;
                try{await api('restore?id='+encodeURIComponent(row.id),{method:'POST'});await load();}
                catch(e){status.textContent=e.message;btn.disabled=false;}
            };
            tr.insertCell().append(btn);
        }
        wrap.append(table);panel.append(wrap);
    }
    let seq=0;
    async function load(){
        const id=++seq;
        $('reload').disabled=true;
        try{
            const data=await api(page+($('date')?.value?'?date='+$('date').value:''));
            if(seq!==id)return;
            status.textContent='';
            metrics.replaceChildren();panel.replaceChildren();
            ({calendar,trash,monitor})[page](data);
        }catch(e){
            if(seq!==id)return;
            panel.replaceChildren();metrics.replaceChildren();
            status.textContent=e.message||'加载失败，请重试';
        }finally{if(seq===id)$('reload').disabled=false;}
    }
    if(page==='calendar'){
        $('date').onchange=load;
        for(const [id,n] of [['prev',-7],['next',7],['today',0]]){
            $(id).onclick=()=>{if(n&&!$('date').value)return;$('date').value=n?plus($('date').value,n):'';load();};
        }
    }
    $('reload').onclick=load;
    if(page==='monitor') setInterval(()=>{if(!document.hidden&&!$('reload').disabled)load();},15000);
    load();
})();

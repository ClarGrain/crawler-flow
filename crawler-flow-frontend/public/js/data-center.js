(function(root){
    'use strict';
    function text(v){
        return v==null?'':typeof v==='object'?JSON.stringify(v):String(v);
    }
    function assess(rows,rules){
        const fields=[...new Set(rows.flatMap(Object.keys))],issues=[];
        const seen=new Set(rows.map(r=>JSON.stringify(fields.map(f=>r[f]??null))));
        const duplicateRate=rows.length?1-seen.size/rows.length:0;
        const required=String(rules.required||'').split(/[,，]/).map(s=>s.trim()).filter(Boolean);
        const numeric=String(rules.numeric||'').split(/[,，]/).map(s=>s.trim()).filter(Boolean);
        const empty={
        };
        fields.forEach(f=>{
            empty[f]=rows.filter(r=>!text(r[f]).trim()).length;
        });
        if(rows.length<Number(rules.min||0))issues.push('行数 '+rows.length+' 少于 '+rules.min);
        required.forEach(f=>{
            const n=rows.filter(r=>!text(r[f]).trim()).length;
            if(n)issues.push(f+' 有 '+n+' 个空值');
        });
        numeric.forEach(f=>{
            const n=rows.filter(r=>!text(r[f]).trim()||!Number.isFinite(Number(r[f]))).length;
            if(n)issues.push(f+' 有 '+n+' 个非数值');
        });
        if(duplicateRate>Number(rules.duplicate??100)/100+1e-9)issues.push('重复率 '+(duplicateRate*100).toFixed(1)+'% 超过阈值');
        return{
            passed:!issues.length,rows:rows.length,fields:fields.length,duplicateRate,issues,empty
        };
    }
    function csv(rows,fields){
        return '\uFEFF'+[fields,...rows.map(r=>fields.map(f=>r[f]))].map(row=>row.map(v=>{
            let s=text(v);
            if(/^[\s]*[=+@-]/.test(s))s="'"+s;
            return '"'+s.replace(/"/g,'""')+'"';
        }).join(',')).join('\r\n');
    }
    const core={
        assess,csv
    };
    if(typeof module!=='undefined'&&module.exports){
        module.exports=core;
        return;
    }
    root.DataCenter=core;
    if(!root.document)return;
    const $=id=>document.getElementById('dc-'+id),api='/crawler/data-center/';
    let datasets=[],batches=[],rows=[],fields=[],visible=[],page=1,total=0,sort='',desc=false,seq=0,cleanup=null;
    let comparison=null,diffPage=1,policy={},comparisonSequence=0;
    let loadedQuery=null;
    let cleanupSequence=0;
    function cleanupScope(){
        const flowId=$('flow').value;
        const selected=datasets.find(dataset=>String(dataset.id)===flowId);
        return {
            flowId,
            flowName:selected?selected.name:flowId,
            executionId:$('execution').value,
            before:$('cutoff').value
        };
    }
    function sameCleanupScope(a,b){
        return a.flowId===b.flowId&&a.executionId===b.executionId&&a.before===b.before;
    }
    function invalidateCleanup(note){
        cleanupSequence++;
        cleanup=null;
        $('cleanup').disabled=true;
        if(note)$('cleanup-result').textContent=note;
    }
    function currentCleanup(){
        return !!cleanup&&cleanup.sequence===cleanupSequence&&cleanup.expiresAt>Date.now()
            &&sameCleanupScope(cleanup.context,cleanupScope());
    }
    function error(e){
        $('error').textContent=e.message||String(e);
        $('error').hidden=false;
    }
    async function request(path,options){
        const r=await fetch(path.startsWith('/')?path:api+path,options);
        if(r.status===401){
            location.href='/login.html';
            throw Error('登录已过期');
        }
        const j=await r.json();
        if(!r.ok||j.code!==1)throw Error(j.message||'请求失败 '+r.status);
        return j.data;
    }
    function params(extra={
    }){
        return new URLSearchParams({
            flowId:$('flow').value,executionId:$('execution').value,q:$('query').value,sort,desc,page,limit:$('size').value,...extra
        });
    }
    function opt(select,items,first){
        select.replaceChildren();
        if(first)select.add(new Option(first,''));
        for(const item of items)select.add(new Option(item.label,item.value));
    }
    function stat(label,value){
        const card=document.createElement('div');
        card.className='gf-stat';
        const l=document.createElement('div'),v=document.createElement('div');
        l.className='gf-stat-label';
        l.textContent=label;
        v.className='gf-stat-value';
        v.textContent=value;
        card.append(l,v);
        return card;
    }
    function renderStats(){
        const count=(key)=>datasets.reduce((n,d)=>n+Number(d[key]||0),0);
        $('stats').replaceChildren(stat('数据集',datasets.length),stat('已保存行数',count('savedRows')),stat('已保存批次',count('batches')),stat('内容大小（未含索引）',(count('dataBytes')/1024).toFixed(1)+' KB'));
    }
    async function load(){
        const token=++seq;
        loadedQuery=null;
        $('error').hidden=true;
        if(!$('flow').value){
            rows=[];
            fields=[];
            visible=[];
            total=0;
            render();
            return;
        }
        try{
            const key=params().toString();
            const data=await request('rows?'+key);
            if(token!==seq)return;
            loadedQuery=key;
            rows=data.rows;
            fields=data.fields;
            total=data.total;
            visible=fields.filter(f=>!hiddenColumns().includes(f));
            $('scope').textContent=data.serverSide?'完整服务端筛选，已保存 '+data.savedRows+' 行，命中 '+total+' 行。页面只加载当前页。':data.limited?'当前检索范围为最近 '+data.limit+' 行，已保存 '+data.savedRows+' 行。筛选、质量分析和筛选导出均限于此范围。':'当前批次范围共保存 '+data.savedRows+' 行。筛选命中 '+total+' 行。';
            render();
        }
        catch(e){
            if(token===seq)error(e);
        }
    }
    function hiddenColumns(){
        try{
            return JSON.parse(localStorage.getItem('gf-data-columns-'+$('flow').value)||'[]');
        }
        catch(e){
            return [];
        }
    }
    function render(){
        $('total').textContent='命中 '+total+' 行';
        $('page').textContent='第 '+page+' / '+Math.max(1,Math.ceil(total/Number($('size').value)))+' 页';
        $('prev').disabled=page<=1;
        $('next').disabled=page*Number($('size').value)>=total;
        const table=$('table');
        table.replaceChildren();
        const head=table.createTHead().insertRow();
        ['序号',...visible].forEach(f=>{
            const th=document.createElement('th');
            th.textContent=f+(sort===f?(desc?' ↓':' ↑'):'');
            if(f!=='序号')th.onclick=()=>{
                desc=sort===f?!desc:false;
                sort=f;
                page=1;
                load();
            };
            head.append(th);
        });
        const body=table.createTBody();
        rows.forEach((row,index)=>{
            const tr=body.insertRow();
            tr.insertCell().textContent=(page-1)*Number($('size').value)+index+1;
            visible.forEach(f=>{
                const td=tr.insertCell(),value=text(row[f]);
                if(/^https?:\/\//i.test(value)){
                    const a=document.createElement('a');
                    a.href=value;
                    a.target='_blank';
                    a.rel='noopener noreferrer';
                    a.textContent=value;
                    td.append(a);
                    if(/\.(png|jpe?g|gif)(?:[?#]|$)/i.test(value)||/image|photo|thumbnail|图片|封面/i.test(f)){
                        const preview=document.createElement('button');preview.type='button';preview.className='layui-btn layui-btn-xs';preview.textContent='预览图片';
                        preview.onclick=()=>previewImage(value,preview);
                        td.append(document.createTextNode(' '),preview);
                    }
                }
                else td.textContent=value;
                td.title='双击复制';
                td.ondblclick=()=>copy(value);
            });
        });
        if(!rows.length){
            const td=body.insertRow().insertCell();
            td.colSpan=visible.length+1;
            td.textContent='暂无匹配的已保存数据';
        }
        $('json-view').textContent=JSON.stringify(rows,null,2);
        const picker=$('field-picker');
        picker.replaceChildren();
        fields.forEach(f=>{
            const l=document.createElement('label'),c=document.createElement('input');
            c.type='checkbox';
            c.checked=visible.includes(f);
            c.onchange=()=>{
                const hidden=hiddenColumns().filter(x=>x!==f);
                if(!c.checked)hidden.push(f);
                try{
                    localStorage.setItem('gf-data-columns-'+$('flow').value,JSON.stringify(hidden));
                }
                catch(e){
                    error(Error('浏览器存储不可用'));
                }
                visible=fields.filter(x=>!hidden.includes(x));
                render();
            };
            l.append(c,document.createTextNode(' '+f));
            picker.append(l);
        });
        for(const id of ['key','analysis-field','analysis-key','change-value']){
            const current=$(id).value;
            const choices=fields.map(f=>({label:f,value:f}));
            if(id.startsWith('analysis-'))choices.unshift({label:'从实际字段自动识别',value:''});
            opt($(id),choices);
            if(fields.includes(current))$(id).value=current;
        }
    }
    async function changeDataset(){
        page=1;
        const flow=$('flow').value;
        comparison=null;comparisonSequence++;$('diff-result').replaceChildren();$('diff-prev').disabled=$('diff-next').disabled=true;
        invalidateCleanup('数据集已改变，请重新预览清理范围。');
        $('edit').href='editor.html?id='+encodeURIComponent($('flow').value);
        try{
            batches=$('flow').value?await request('executions?flowId='+encodeURIComponent($('flow').value)):[];
            if(flow!==$('flow').value)return;
            const options=batches.map(b=>({
                value:b.id,label:String(b.startTime||'').replace('T',' ')+' · '+b.status+' · 已存 '+b.savedRows+' 行'
            }));
            opt($('execution'),options,'全部已保存批次');
            opt($('before'),options);
            opt($('after'),options);
            if(options.length>1)$('before').selectedIndex=1;
            let rule={
            };
            try{
                rule=JSON.parse(localStorage.getItem('gf-data-quality-'+$('flow').value)||'{}');
            }
            catch(e){
            }
            $('min').value=rule.min??1;
            $('required').value=rule.required||'';
            $('number').value=rule.numeric||'';
            $('duplicate').value=rule.duplicate??0;
            loadServerRule();
            loadPolicy();
            await load();
            loadChangeRule();
        }
        catch(e){
            error(e);
        }
    }
    async function initialize(){
        invalidateCleanup('请先预览清理范围。');
        try{
            datasets=await request('datasets');
            const old=$('flow').value || new URLSearchParams(location.search).get('flowId');
            opt($('flow'),datasets.map(d=>({
                value:d.id,label:d.name+' · '+d.savedRows+' 行'
            })),datasets.length?null:'暂无数据集');
            if(datasets.some(d=>d.id===old))$('flow').value=old;
            renderStats();
            await changeDataset();
        }
        catch(e){
            error(e);
        }
    }
    function copy(value){
        if(navigator.clipboard)navigator.clipboard.writeText(value).then(()=>{
            $('export-status').textContent='已复制';
        }).catch(()=>error(Error('浏览器拒绝复制权限')));
        else error(Error('浏览器不支持剪贴板'));
    }
    function download(content,name,type){
        const url=URL.createObjectURL(new Blob([content],{
            type
        })),a=document.createElement('a');
        a.href=url;
        a.download=name;
        a.click();
        setTimeout(()=>URL.revokeObjectURL(url),2000);
    }
    async function allFiltered(){
        const data=await request('rows?'+params({
            page:1,limit:5000
        }));
        return data.rows;
    }
    async function busy(button,fn){
        button.disabled=true;
        $('error').hidden=true;
        try{
            await fn();
        }
        catch(e){
            error(e);
        }
        finally{
            button.disabled=button.id==='dc-cleanup'?(!currentCleanup()||!cleanup.count):false;
        }
    }
    $('refresh').onclick=initialize;
    $('flow').onchange=changeDataset;
    $('execution').onchange=()=>{
        invalidateCleanup('执行批次已改变，请重新预览清理范围。');
        page=1;
        load();
    };
    $('search').onclick=()=>{
        page=1;
        load();
    };
    $('query').onkeydown=e=>{
        if(e.key==='Enter')$('search').click();
    };
    $('size').onchange=()=>{
        page=1;
        load();
    };
    $('prev').onclick=()=>{
        page--;
        load();
    };
    $('next').onclick=()=>{
        page++;
        load();
    };
    $('columns').onclick=()=>{
        $('field-picker').hidden=!$('field-picker').hidden;
    };
    $('copy').onclick=()=>copy(JSON.stringify(rows.map(r=>Object.fromEntries(visible.map(f=>[f,r[f]]))),null,2));
    $('json').onclick=()=>{
        $('json-view').hidden=!$('json-view').hidden;
    };
    async function submitExport(filtered){
        // 查询词可能已经修改，但尚未点“查询”。不能使用上一轮行数或字段决定本次导出。
        if(filtered && loadedQuery!==params().toString()){
            page=1;
            await load();
            if(loadedQuery!==params().toString())return;
        }
        const body={flowId:$('flow').value,format:$('format').value};
        if($('execution').value)body.executionId=$('execution').value;
        if(filtered){
            if(total===0){
                $('export-status').textContent='当前筛选没有匹配数据，请调整筛选后再导出。';
                return;
            }
            body.q=$('query').value;
            body.columns=visible;
            if(sort){body.sort=sort;body.desc=desc;}
        }
        const job=await request('/crawler/export-tasks',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
        $('export-status').textContent='导出 '+job.id+' 已提交，可在“导出计划与历史”查看';
        if(!job.id)throw Error('导出任务未返回标识');
        for(let n=0;n<60;n++){
            await new Promise(resolve=>setTimeout(resolve,1000));
            const result=await request('/crawler/export-tasks/'+encodeURIComponent(job.id));
            $('export-status').textContent='导出任务 '+result.status;
            if(result.status==='FAILED')throw Error(result.errorMessage||'导出失败');
            if(result.status==='DONE'){
                const link=document.createElement('a');link.href=result.downloadUrl;link.textContent='下载 '+result.format+' · '+result.rowCount+' 行';
                $('export-status').replaceChildren(link);return;
            }
        }
        $('export-status').textContent='仍在处理，请到导出历史查看任务 '+job.id;
    }
    $('export').onclick=e=>busy(e.target,()=>submitExport(true));
    $('export-all').onclick=e=>busy(e.target,()=>submitExport(false));
    function renderDiff(d){
        comparison=d.comparisonId||comparison;diffPage=d.page||1;
        const wrap=$('diff-result');wrap.replaceChildren();
        const summary=document.createElement('p');
        summary.textContent='新增 '+(d.addedTotal??d.added.length)+' / 删除 '+(d.removedTotal??d.removed.length)+' / 变化 '+(d.changedTotal??d.changed.length)+' / 相同 '+d.unchanged+'。'+(d.scope||'');
        const pre=document.createElement('pre');pre.textContent=JSON.stringify({added:d.added,removed:d.removed,changed:d.changed},null,2);
        wrap.append(summary,pre);
        $('diff-page').textContent='第 '+diffPage+' / '+(d.pages||1)+' 页变化';
        $('diff-prev').disabled=diffPage<=1;$('diff-next').disabled=diffPage>=(d.pages||1);
    }
    $('diff').onclick=e=>busy(e.target,async()=>{
        const sequence=++comparisonSequence,flow=$('flow').value;
        const result=await request('compare?'+new URLSearchParams({flowId:flow,before:$('before').value,after:$('after').value,key:$('key').value}));
        if(sequence===comparisonSequence&&flow===$('flow').value)renderDiff(result);
    });
    for(const [id,change] of [['diff-prev',-1],['diff-next',1]])$(id).onclick=e=>busy(e.target,async()=>{
        if(!comparison)return;const id=comparison;const result=await request('compare-page?'+new URLSearchParams({id,page:diffPage+change,limit:200}));if(comparison===id)renderDiff(result);
    });
    async function loadServerRule(){
        if(!$('flow').value)return;
        const flow=$('flow').value;
        try{
            const rule=await request('quality-rule?flowId='+encodeURIComponent(flow));
            if(flow!==$('flow').value)return;
            $('quality-action').value=rule.action||'report';
            $('server-rule-status').textContent=rule.configured?'服务端规则 v'+rule.version:'尚无服务端规则';
            $('auto').checked=!!rule.enabled;
            if(rule.configured){
                $('min').value=rule.min??1;
                $('required').value=rule.required||'';
                $('number').value=rule.numeric||'';
                $('duplicate').value=rule.duplicate??100;
                $('empty').value=rule.empty??100;
                $('drop').value=rule.drop??100;
                $('range').value=rule.rangeField||'';
                $('min-value').value=rule.minValue??'';
                $('max-value').value=rule.maxValue??'';
            }
        }
        catch(e){
            $('server-rule-status').textContent='服务端质量规则暂不可用';
        }
    }
    $('save-server-rule').onclick=e=>busy(e.target,async()=>{
        const body={
            action:$('quality-action').value,flowId:$('flow').value,min:$('min').value,required:$('required').value,numeric:$('number').value,duplicate:$('duplicate').value,empty:$('empty').value,drop:$('drop').value,rangeField:$('range').value,minValue:$('min-value').value,maxValue:$('max-value').value,enabled:$('auto').checked
        };
        const rule=await request('quality-rule',{
            method:'POST',headers:{
                'Content-Type':'application/json'
            },body:JSON.stringify(body)
        });
        $('server-rule-status').textContent='已保存 v'+rule.version+'，'+(rule.enabled?'后续执行自动验收':'自动验收已关闭');
    });
    $('load-checks').onclick=e=>busy(e.target,async()=>{
        const checks=await request('quality-checks?flowId='+encodeURIComponent($('flow').value));
        $('check-history').hidden=false;
        $('check-history').textContent=checks.length?JSON.stringify(checks.map(c=>({
            ...c,report:typeof c.report==='string'?JSON.parse(c.report):c.report
        })),null,2):'暂无验收记录。保存并启用规则后，新执行完成会自动评估。';
    });
    $('validate').onclick=e=>busy(e.target,async()=>{
        const rules={
            min:Number($('min').value),required:$('required').value,numeric:$('number').value,duplicate:Number($('duplicate').value)
        };
        if(rules.min<0||rules.duplicate<0||rules.duplicate>100)throw Error('规则数值超出范围');
        try{
            localStorage.setItem('gf-data-quality-'+$('flow').value,JSON.stringify(rules));
        }
        catch(e){
            throw Error('无法保存浏览器规则');
        }
        const d=await request('validate',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({...rules,flowId:$('flow').value,executionId:$('execution').value,q:$('query').value})});
        const box=$('quality-result');
        box.replaceChildren();
        const title=document.createElement('h3');
        title.className=d.passed?'dc-good':'dc-bad';
        title.textContent=d.passed?'当前检索范围验收通过':'当前检索范围验收未通过';
        const pre=document.createElement('pre');
        pre.textContent=JSON.stringify(d,null,2);
        box.append(title,pre);
    });
    $('analysis-examples').addEventListener('click',event=>{
        const example=event.target.closest('[data-question]');
        if(!example)return;
        $('question').value=example.dataset.question;
        $('analysis-field').value='';
        $('analysis-key').value='';
        $('question').focus();
    });
    $('analyze').onclick=e=>busy(e.target,async()=>{
        const questionParams=()=>params({question:$('question').value,field:$('analysis-field').value,key:$('analysis-key').value}).toString();
        const requested=questionParams();
        $('analysis-summary').textContent='正在本机读取完整所选范围并分析…';
        try{
            const result=await request('analysis?'+requested);
            if(questionParams()!==requested){
                $('analysis-summary').textContent='分析期间范围或问题已改变，旧结果已忽略，请重新分析。';
                return;
            }
            const applied=result.time?.applied?result.time.from+' 至 '+result.time.to+'（'+result.time.timezone+'）':'当前所选全部批次';
            $('analysis-summary').textContent=result.operation+' · 字段 '+(result.field||'全部')+' · '+applied
                +(result.keyField?' · 唯一键 '+result.keyField:'')+' · 扫描 '+result.rows+' 行'
                +(result.matches!=null?'，匹配 '+result.matches+' 行':'')+'。'+(result.timeBasis||'');
            $('analysis-result').textContent=JSON.stringify(result,null,2);
        }catch(error){
            $('analysis-summary').textContent='分析未完成：'+error.message;
            throw error;
        }
    });
    async function previewImage(url,button){
        await busy(button,async()=>{
            if(!confirm('从公网目标读取图片进行安全预览？不携带登录凭据，最大 3MB。'))return;
            const response=await fetch(api+'image?'+new URLSearchParams({flowId:$('flow').value,url}));
            if(!response.ok){const result=await response.json();throw Error(result.message||'图片无法预览');}
            const objectURL=URL.createObjectURL(await response.blob());
            const dialog=document.createElement('dialog');dialog.className='dc-image-preview';
            const image=document.createElement('img'),close=document.createElement('button');
            image.src=objectURL;image.alt='数据中的图片';close.textContent='关闭';close.className='layui-btn';close.onclick=()=>dialog.close();
            dialog.append(image,close);dialog.onclose=()=>{URL.revokeObjectURL(objectURL);dialog.remove();};document.body.append(dialog);dialog.showModal();
        });
    }
    async function loadPolicy(){
        if(!$('flow').value)return;
        const flow=$('flow').value;
        try{
            const result=await request('policies?flowId='+encodeURIComponent(flow));
            if(flow!==$('flow').value)return;
            policy=result;
            $('export-cron').value=policy.export_cron||'0 0 9 * * ?';$('schedule-format').value=policy.export_format||'xlsx';
            $('export-enabled').checked=policy.export_enabled==='1';$('archive-enabled').checked=policy.archive_enabled==='1';$('retention-days').value=policy.retention_days||90;$('persist-rows').value=policy.persist_rows||0;$('persist-rows').max=policy.globalPersistRows||10000;
            $('policy-status').textContent=(policy.next_export?'下次导出 '+policy.next_export+'。':'导出计划未开启。')+(policy.last_error?'上次错误 '+policy.last_error:'');
        }catch(e){$('policy-status').textContent=e.message;}
    }
    async function savePolicy(){
        await request('policies',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({flowId:$('flow').value,exportEnabled:$('export-enabled').checked,cron:$('export-cron').value,format:$('schedule-format').value,archiveEnabled:$('archive-enabled').checked,retentionDays:$('retention-days').value,persistRows:$('persist-rows').value})});
        await loadPolicy();$('policy-status').textContent+=' 已保存，归档不会删除原始行。';
    }
    $('save-export').onclick=e=>busy(e.target,savePolicy);$('save-policy').onclick=e=>busy(e.target,savePolicy);
    function historyBox(target,records,format){
        const box=$(target);box.replaceChildren();
        if(!records.length){box.textContent='暂无历史记录';return;}
        for(const row of records){const line=document.createElement('p');line.className='dc-note';line.textContent=format(row);box.append(line);}
    }
    $('export-history').onclick=e=>busy(e.target,async()=>{
        const records=await request('/crawler/export-tasks?flowId='+encodeURIComponent($('flow').value));
        historyBox('history',records,row=>String(row.createDate||'')+' · '+row.format+' · '+row.status+' · '+(row.rowCount??'—')+' 行 '+(row.errorMessage||''));
        records.forEach((row,i)=>{if(row.downloadUrl&&new Date(row.expiresAt)>new Date()){const link=document.createElement('a');link.href=row.downloadUrl;link.textContent='下载';$('history').children[i].append(' ',link);}else if(row.status==='DONE')$('history').children[i].append('（下载链接已过期，请重新导出）');});
    });
    $('archives').onclick=e=>busy(e.target,async()=>{
        const records=await request('archives?flowId='+encodeURIComponent($('flow').value));
        historyBox('archive-history',records,row=>String(row.create_date||'')+' · '+row.status+' · '+(row.row_count??'—')+' 行 · '+(row.error_message||row.sha256||''));
        records.forEach((row,i)=>{if(row.status==='DONE'){const link=document.createElement('a');link.href=api+'archives/'+row.id+'/download';link.textContent='下载并校验归档';$('archive-history').children[i].append(' ',link);}});
    });
    $('archive-now').onclick=e=>busy(e.target,async()=>{
        if(!confirm('确认归档超过保留期的数据？文件会回读校验，原始数据保留。'))return;
        const result=await request('archive',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({flowId:$('flow').value,retentionDays:$('retention-days').value,persistRows:$('persist-rows').value})});
        $('cleanup-result').textContent='归档 '+result.id+' 已校验，共 '+result.rows+' 行，原始行保留。';$('archives').click();
    });
    async function loadChangeRule(){
        const flow=$('flow').value;
        try{const rule=await request('change-rule?flowId='+encodeURIComponent(flow));if(flow!==$('flow').value)return;if(fields.includes(rule.key_field))$('key').value=rule.key_field;if(fields.includes(rule.value_field))$('change-value').value=rule.value_field;$('change-threshold').value=rule.threshold_percent??10;$('change-enabled').checked=rule.enabled==='1';}
        catch(e){}
    }
    $('save-change').onclick=e=>busy(e.target,async()=>{
        await request('change-rule',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({flowId:$('flow').value,key:$('key').value,value:$('change-value').value,threshold:$('change-threshold').value,enabled:$('change-enabled').checked})});
        $('change-history').textContent='已保存。规则仅检查保存后完成的新批次，不发送外部通知。';
    });
    $('changes').onclick=e=>busy(e.target,async()=>{$('change-history').textContent=JSON.stringify(await request('changes?flowId='+encodeURIComponent($('flow').value)),null,2);});
    $('quarantines').onclick=e=>busy(e.target,async()=>{
        const records=await request('quarantines?flowId='+encodeURIComponent($('flow').value));
        $('check-history').hidden=false;$('check-history').replaceChildren();
        for(const row of records){const line=document.createElement('div'),link=document.createElement('a');line.textContent=row.create_date+' · '+row.report_json+' ';link.href=api+'quarantines/'+row.id+'/download';link.textContent='下载隔离结果';line.append(link);$('check-history').append(line);}
        if(!records.length)$('check-history').textContent='暂无隔离批次。';
    });
    $('cutoff').addEventListener('input',()=>invalidateCleanup('截止日期已改变，请重新预览清理范围。'));
    $('cutoff').addEventListener('change',()=>invalidateCleanup('截止日期已改变，请重新预览清理范围。'));
    $('preview-cleanup').onclick=e=>busy(e.target,async()=>{
        invalidateCleanup('正在预览清理范围…');
        const sequence=cleanupSequence;
        const context=cleanupScope();
        const result=await request('cleanup-preview?'+new URLSearchParams({
            flowId:context.flowId,before:context.before
        }));
        // A slow response belongs to its original dataset, batch and cutoff date.
        if(sequence!==cleanupSequence||!sameCleanupScope(context,cleanupScope()))return;
        const ttl=Number(result.expiresInSeconds);
        cleanup={
            ...result,
            context,
            sequence,
            expiresAt:Date.now()+(Number.isFinite(ttl)&&ttl>0?ttl:300)*1000
        };
        $('cleanup-result').textContent='数据集“'+context.flowName+'”，截止 '+context.before+'（不含当天），'
            +result.scope+'，将删除 '+result.count+' 行。清理涵盖该数据集全部历史批次，不受当前批次筛选限制。预览 5 分钟有效。';
        $('cleanup').disabled=!result.count;
    });
    $('cleanup').onclick=e=>busy(e.target,async()=>{
        if(!currentCleanup()){
            invalidateCleanup('清理范围已改变或预览已过期，请重新预览。');
            return;
        }
        const selected=cleanup;
        const context=selected.context;
        if(!confirm('此操作不可撤销。确认清理数据集“'+context.flowName+'”，截止 '+context.before
            +'（不含当天）的 '+selected.count+' 行历史输出？清理涵盖该数据集全部历史批次，不受当前批次筛选限制。流程与执行记录将保留。'))return;
        if(!currentCleanup()||cleanup!==selected){
            invalidateCleanup('清理范围已改变，请重新预览。');
            return;
        }
        // Consume the browser token before sending, so another click cannot reuse it.
        invalidateCleanup('正在清理数据集“'+context.flowName+'”…');
        const result=await request('cleanup',{
            method:'POST',headers:{
                'Content-Type':'application/json'
            },body:JSON.stringify({
                token:selected.token,expected:selected.count
            })
        });
        await initialize();
        $('cleanup-result').textContent='数据集“'+context.flowName+'”截止 '+context.before+' 已删除 '+result.deleted+' 行，原执行记录保留。';
    });
    function panel(name){
        if(!['browse','compare','quality','analysis','storage','exports'].includes(name))name='browse';
        document.querySelectorAll('[data-panel]').forEach(b=>b.classList.toggle('dc-active',b.dataset.panel===name));
        document.querySelectorAll('.dc-panel').forEach(p=>p.hidden=p.id!=='dc-'+name);
    }
    document.querySelectorAll('[data-panel]').forEach(b=>b.onclick=()=>{
        location.hash=b.dataset.panel;
    });
    root.addEventListener('hashchange',()=>panel(location.hash.slice(1)));
    panel(location.hash.slice(1));
    fetch('/auth/me').then(r=>r.json()).then(user=>{
        if(user.authEnabled!==false&&user.role!=='admin'){
            $('preview-cleanup').disabled=true;
            for(const name of ['save-export','save-policy','archive-now'])$(name).disabled=true;
            if(['viewer','operator'].includes(user.role)){ $('save-server-rule').disabled=true;$('save-change').disabled=true; }
            $('cleanup-result').textContent='清理历史数据需要管理员权限。';
        }
    }).catch(()=>{
    });
    initialize();
})(typeof window!=='undefined'?window:globalThis);

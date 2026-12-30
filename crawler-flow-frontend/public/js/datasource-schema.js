(function(){
    'use strict';
    const $=id=>document.getElementById('ds-'+id),id=new URLSearchParams(location.search).get('id');
    let preview=null,sequence=0;
    async function request(path,body){
        const response=await fetch(path,{method:body?'POST':'GET',headers:body?{'Content-Type':'application/json'}:{},body:body?JSON.stringify(body):undefined});
        const result=await response.json();if(!response.ok||result.code!==1)throw Error(result.message||'请求失败');return result.data;
    }
    async function busy(button,fn){button.disabled=true;$('error').textContent='';try{await fn();}catch(e){$('error').textContent=e.message;}finally{button.disabled=button.id==='ds-create'?!preview:false;}}
    function invalidate(){preview=null;sequence++;$('create').disabled=true;}
    async function status(){
        const info=await request('/datasource/usage?id='+encodeURIComponent(id));
        $('info').textContent='引用 '+info.usageCount+' 个流程 · '+info.health.status+' · 最近检查 '+(info.health.checkedAt||'无');
        $('auto').checked=info.health.automatic==='1';$('minutes').value=info.health.checkMinutes||15;
    }
    for(const field of ['fields','new-table'])$(field).addEventListener('input',invalidate);
    $('health').onclick=e=>busy(e.target,async()=>{await request('/datasource/health-policy',{id,enabled:$('auto').checked,minutes:$('minutes').value});await status();});
    $('test').onclick=e=>busy(e.target,async()=>{
        const r=await fetch('/datasource/test-saved?id='+encodeURIComponent(id),{method:'POST'});const j=await r.json();await status();if(!r.ok||j.code!==1)throw Error(j.message||'检测失败');
    });
    $('tables').onclick=e=>busy(e.target,async()=>{const tables=await request('/datasource/schema/tables?id='+encodeURIComponent(id));$('table').replaceChildren(...tables.map(t=>new Option(t.name,t.name)));$('metadata').textContent='读取 '+tables.length+' 个表/视图（最多 500 个）';});
    $('columns').onclick=e=>busy(e.target,async()=>{$('metadata').textContent=JSON.stringify(await request('/datasource/schema/columns?'+new URLSearchParams({id,table:$('table').value})),null,2);});
    $('preview').onclick=e=>busy(e.target,async()=>{
        invalidate();const seq=sequence,table=$('new-table').value,fields=$('fields').value;
        const result=await request('/datasource/schema/preview',{id,table,fields:JSON.parse(fields)});
        if(seq!==sequence||table!==$('new-table').value||fields!==$('fields').value)return;
        preview={...result,table,fields};$('sql').textContent=result.ddl+'\n'+result.warning;$('create').disabled=false;
    });
    $('create').onclick=e=>busy(e.target,async()=>{
        const selected=preview;if(!selected||selected.table!==$('new-table').value||selected.fields!==$('fields').value){invalidate();throw Error('映射已变化，请重新预览');}
        if(!confirm('确认在所选数据源创建新表 '+selected.table+'？不会覆盖现有表。'))return;
        if(preview!==selected||selected.table!==$('new-table').value||selected.fields!==$('fields').value){invalidate();throw Error('映射已变化，请重新预览');}
        invalidate();await request('/datasource/schema/create',{token:selected.token});$('sql').textContent='建表成功。请在执行 SQL 节点选择此数据源并配置字段映射。';
    });
    $('load-fields').onclick=e=>busy(e.target,async()=>{
        const dataset=$('dataset').value;if(!dataset)throw Error('请选择数据集');
        const result=await request('/crawler/data-center/rows?'+new URLSearchParams({flowId:dataset,limit:1}));
        const map=result.fields.map((field,i)=>({name:/^[a-zA-Z_][a-zA-Z0-9_]{0,62}$/.test(field)?field:'field_'+(i+1),source:field,type:'VARCHAR',required:false}));
        $('fields').value=JSON.stringify(map,null,2);invalidate();$('sql').textContent='已按输出字段生成映射，source 为原字段名，仅用于核对。请检查新字段名、类型和顺序。';
    });
    request('/crawler/data-center/datasets').then(rows=>$('dataset').replaceChildren(...rows.map(row=>new Option(row.name,row.id)))).catch(e=>$('error').textContent=e.message);
    if(!id){$('error').textContent='缺少数据源编号';document.querySelectorAll('button').forEach(b=>b.disabled=true);return;}
    status().catch(e=>$('error').textContent=e.message);
})();

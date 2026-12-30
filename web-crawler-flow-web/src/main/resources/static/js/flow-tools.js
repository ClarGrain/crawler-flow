/* global filter, flowsById, reloadTable, layui */
(function(){
    'use strict';
    const el = id => document.getElementById(id);
    let labels = new Map();
    const folder = el('flow-folder'), tag = el('flow-tag'), pinned = el('flow-pinned');
    const dialog = document.createElement('dialog');
    dialog.className = 'ws-dialog';
    dialog.setAttribute('aria-labelledby','org-title');
    dialog.innerHTML = '<form><h2 id="org-title"></h2><div class="ws-meta" id="org-hint"></div>'
        + '<div id="org-list" class="ws-checks"></div>'
        + '<label>分组<input name="folder" maxlength="64" list="folders" placeholder="输入或选择分组"></label><datalist id="folders"></datalist>'
        + '<label>标签<input name="tags" placeholder="用逗号分隔，最多 8 个"></label>'
        + '<label class="check"><input type="checkbox" name="pin">在本工作空间置顶</label>'
        + '<p class="ws-error" role="alert"></p><div class="ws-actions"><button class="ws-btn" type="button">取消</button><button class="ws-btn primary" type="submit">保存</button></div></form>';
    document.body.append(dialog);
    const form=dialog.querySelector('form'), error=form.querySelector('.ws-error');
    form.querySelector('button[type=button]').onclick=()=>dialog.close();
    async function api(path, options){
        const r=await fetch('/crawler/workspace/'+path, options);
        const result=await r.json();
        if(!r.ok || result.code!==1) throw new Error(result.message||'请求失败');
        return result.data;
    }
    function renderLabels(){
        document.querySelectorAll('.gf-flow-results[data-flow]').forEach(cell=>{
            const row=labels.get(cell.dataset.flow);
            cell.querySelector('.ws-tags')?.remove();
            if(!row) return;
            const box=document.createElement('div');
            box.className='ws-tags';
            for(const name of [row.pinned?'★ 置顶':'',row.folder,...(row.tags||'').split(',')]){
                if(!name)continue;
                const span=document.createElement('span');
                span.textContent=name;
                box.append(span);
            }
            if(box.childElementCount)cell.append(box);
        });
    }
    async function load(){
        const rows=await api('labels');
        if(!Array.isArray(rows))return;
        labels=new Map(rows.map(r=>[r.id,r]));
        const groups=new Set(rows.map(r=>r.folder).filter(Boolean));
        const tags=new Set(rows.flatMap(r=>(r.tags||'').split(',')).filter(Boolean));
        for(const [select,values,key] of [[folder,groups,'folder'],[tag,tags,'tag']]){
            select.options.length=1;
            values.forEach(v=>select.add(new Option(v,v)));
            select.value=values.has(filter[key]) ? filter[key] : '';
            filter[key]=select.value;
        }
        el('folders').replaceChildren(...Array.from(groups,v=>new Option(v,v)));
        renderLabels();
    }
    document.addEventListener('gf-flow-rendered',renderLabels);
    folder.onchange=()=>{filter.folder=folder.value;reloadTable();};
    tag.onchange=()=>{filter.tag=tag.value;reloadTable();};
    pinned.onclick=()=>{
        filter.pinned=filter.pinned?'':'1';
        pinned.setAttribute('aria-pressed',String(!!filter.pinned));
        pinned.textContent=filter.pinned?'★ 仅看置顶':'☆ 仅看置顶';
        reloadTable();
    };
    function edit(id){
        const batch=!id, meta=labels.get(id)||{};
        form.reset();
        error.textContent='';
        el('org-title').textContent=batch?'批量管理':'分组与标签';
        el('org-hint').textContent=batch?'勾选当前页的流程。留空的分组和标签保持原样，填写后会替换原值。':flowsById[id].name;
        el('org-list').hidden=!batch;
        el('org-list').replaceChildren();
        for(const row of Object.values(flowsById)){
            if(id && id!==row.id) continue;
            const check=document.createElement('input'), label=document.createElement('label');
            check.type='checkbox'; check.name='ids'; check.value=row.id; check.checked=!batch;
            label.className='check';label.append(check,row.name);el('org-list').append(label);
        }
        form.elements.folder.value=meta.folder||'';
        form.elements.tags.value=meta.tags||'';
        form.elements.pin.checked=!!meta.pinned;
        form.elements.pin.parentElement.hidden=batch;
        dialog.showModal();
    }
    el('flow-batch').onclick=()=>edit();
    document.addEventListener('click',e=>{
        const b=e.target.closest('.btn-organize');
        if(b)edit(b.dataset.id);
    });
    form.onsubmit=async e=>{
        e.preventDefault();
        const batch=!el('org-list').hidden;
        const update={ids:new FormData(form).getAll('ids'),folder:form.elements.folder.value.trim(),tags:form.elements.tags.value.trim()};
        if(!update.ids.length){error.textContent='请至少选择一个流程';return;}
        if(batch && !update.folder && !update.tags){error.textContent='请填写分组或标签';return;}
        if(batch){update.folder=update.folder||null;update.tags=update.tags||null;}
        else update.pinned=form.elements.pin.checked;
        const submit=form.querySelector('[type=submit]');
        submit.disabled=true;
        try{
            await api('organize',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(update)});
            await load();
            dialog.close();reloadTable();
        }catch(err){error.textContent=err.message;}
        finally{submit.disabled=false;}
    };
    load().catch(()=>{el('flow-batch').disabled=true;el('flow-batch').title='分组加载失败，请刷新';});
    api('overview').then(data=>{
        if(typeof data.schedulerEnabled!=='boolean')return;
        el('schedule-status').textContent=data.schedulerEnabled?'调度服务已开启 · '+data.timezone:'全局调度关闭，仅可手动运行';
    }).catch(()=>{el('schedule-status').textContent='调度状态不可用';});
})();

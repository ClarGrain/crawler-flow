(function(){
    'use strict';
    const el=id=>document.getElementById(id);
    const prompt=document.createElement('dialog');
    prompt.className='ws-dialog';
    prompt.setAttribute('aria-label','告警指派');
    prompt.innerHTML='<form><h2 id="route-title"></h2><label id="route-which">流程<select id="route-flow"></select></label>'
        +'<label>负责人<select id="route-assignee"></select></label>'
        +'<label id="route-time">漏调度宽限时间（分钟）<input type="number" min="0" max="1440" step="1" required value="0" id="route-grace"></label>'
        +'<p class="op-note" id="route-hint"></p><p class="op-error" role="alert"></p>'
        +'<div class="ws-actions"><button type="button" class="ws-btn">取消</button><button class="ws-btn primary" type="submit">确定</button></div></form>';
    document.body.append(prompt);
    const form=prompt.querySelector('form'), who=el('route-assignee'), which=el('route-flow'), grace=el('route-grace');
    const msg=prompt.querySelector('.op-error'), submit=form.querySelector('[type=submit]');
    form.querySelector('button[type=button]').onclick=()=>prompt.close();
    async function call(path,params){
        const res=await fetch('/alerts/'+path,params?{method:'POST',body:new URLSearchParams(params)}:{});
        const result=await res.json();
        if(!res.ok||result.code!==1)throw Error(result.message||'操作未完成');
        return result.data;
    }
    let generation=0;
    async function update(){
        const buttons=Array.from(document.querySelectorAll('#records-body [data-assign]'));
        if(!buttons.length)return;
        const version=++generation;
        const query=new URLSearchParams();
        buttons.forEach(b=>query.append('ids',b.dataset.assign));
        try{
            const data=await call('records/owners?'+query);
            if(generation!==version||!Array.isArray(data))return;
            const people=new Map(data.map(r=>[r.alert_id,r.assignee]));
            for(const b of buttons){
                b.textContent=people.get(b.dataset.assign)||'指派';
                b.title=people.has(b.dataset.assign)?'已指派，点击转派':'指定负责人';
            }
        }catch(err){buttons.forEach(b=>b.title=err.message);}
    }
    const refresh=()=>el('gf-refresh').click();
    async function edit(id,owner){
        const single=!!id;
        el('route-title').textContent=single?'指派告警':'自动指派与漏调度';
        el('route-which').hidden=single;
        el('route-time').hidden=single;
        grace.disabled=single;
        el('route-hint').textContent=single?'仅能分配给本租户启用的运营、编辑或管理账号。':'新告警每分钟自动分配，不覆盖人工指派。填 0 关闭漏调度检查。全局调度关闭时不产生漏调度告警。';
        submit.disabled=true;msg.textContent='';which.replaceChildren();who.replaceChildren();prompt.showModal();
        try{
            const data=await call('routing');
            if(!single)who.add(new Option('不自动分配',''));
            data.members.forEach(name=>who.add(new Option(name,name)));
            if(single){
                if(!who.options.length)throw Error('没有可选负责人');
                if(data.members.includes(owner))who.value=owner;
            }else{
                if(!data.routes.length)throw Error('请先创建流程');
                data.routes.forEach(r=>which.add(new Option(r.name,r.id)));
                which.onchange=()=>{
                    const row=data.routes[which.selectedIndex];
                    who.value=row.assignee||'';
                    grace.value=row.grace;
                };
                which.onchange();
            }
            submit.disabled=false;
            form.onsubmit=async event=>{
                event.preventDefault();
                submit.disabled=true;
                try{
                    await call(single?'records/assign':'routing',single?{id,assignee:who.value}:{flowId:which.value,assignee:who.value,grace:grace.value});
                    prompt.close();refresh();
                }catch(err){msg.textContent=err.message;}
                finally{submit.disabled=false;}
            };
        }catch(err){msg.textContent=err.message;}
    }
    el('route-edit').onclick=()=>edit();
    el('records-body').addEventListener('click',e=>{
        const b=e.target.closest('[data-assign]');
        if(b)edit(b.dataset.assign,b.textContent);
    });
    new MutationObserver(update).observe(el('records-body'),{childList:true});
    update();
})();

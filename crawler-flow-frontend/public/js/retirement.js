(function(){
    'use strict';
    const panel=document.getElementById('panel');
    const status=document.getElementById('ws-status');
    async function request(path,form){
        const resp=await fetch('/crawler/workspace/'+path,form?{method:'POST',body:new URLSearchParams(form)}:{});
        const r=await resp.json();
        if(!resp.ok||r.code!==1)throw Error(r.message||'请求未完成');
        return r.data;
    }
    function offer(){
        for(const row of panel.querySelectorAll('tr[data-trash-id]')){
            if(row.querySelector('.purge'))continue;
            const purge=document.createElement('button');
            purge.className='ws-btn danger purge';purge.textContent='永久清除';purge.type='button';
            purge.onclick=async()=>{
                purge.disabled=true;
                try{
                    const info=await request('purge-preview?id='+encodeURIComponent(row.dataset.trashId));
                    const dlg=document.createElement('dialog');dlg.className='ws-dialog';
                    dlg.innerHTML='<form><h2>永久清除流程定义</h2><p class="ws-meta"></p><label>输入完整流程名称以确认<input autocomplete="off" required></label>'
                        +'<p class="ws-error" role="alert"></p><div class="ws-actions"><button type="button" class="ws-btn">取消</button>'
                        +'<button class="ws-btn danger" type="submit" disabled>确认永久清除</button></div></form>';
                    const confirm=dlg.querySelector('[type=submit]'),field=dlg.querySelector('input');
                    dlg.querySelector('.ws-meta').textContent='将清除「'+info.name+'」的流程定义、'+info.versions+' 个版本、'+info.checkpoints+' 个检查点、云端草稿及策略，无法撤销。保留 '+info.runs+' 条运行记录和 '+info.outputs+' 行结果。';
                    field.oninput=()=>{confirm.disabled=field.value!==info.name;};
                    dlg.querySelector('[type=button]').onclick=()=>dlg.close();
                    dlg.onclose=()=>dlg.remove();
                    dlg.querySelector('form').onsubmit=async e=>{
                        e.preventDefault();
                        if(confirm.disabled||field.value!==info.name)return;
                        confirm.disabled=true;
                        try{
                            await request('purge',{id:info.id,name:field.value,deletedAt:info.deleted_at});
                            dlg.close();document.getElementById('reload').click();
                        }catch(err){dlg.querySelector('.ws-error').textContent=err.message;}
                    };
                    document.body.append(dlg);dlg.showModal();
                }catch(err){status.textContent=err.message;}
                finally{purge.disabled=false;}
            };
            row.lastElementChild.append(' ',purge);
        }
    }
    fetch('/auth/me').then(r=>r.json()).then(user=>{
        if(user.role!=='admin'&&user.authEnabled!==false)return;
        new MutationObserver(offer).observe(panel,{childList:true,subtree:true});offer();
    }).catch(()=>{});
})();

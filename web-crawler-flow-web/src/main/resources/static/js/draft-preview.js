/* 模板库和 AI 中心共用，只有用户确认后才在本窗口打开未保存的草稿。 */
(function(){
    'use strict';
    window.gfPreviewDraft = function(draft){
        const xml=new DOMParser().parseFromString(draft.xml,'application/xml');
        if(xml.querySelector('parsererror') || xml.documentElement.tagName!=='mxGraphModel'){
            layui.layer.msg('无法解析流程，请检查 XML');return;
        }
        const dialog=document.createElement('dialog');
        dialog.setAttribute('aria-label','配置流程草稿');
        dialog.className='ws-dialog';
        dialog.innerHTML='<form><h2>配置流程草稿</h2><div class="ws-tags"></div><label>流程名称<input required maxlength="64" name="flowName"></label>'
            +'<div id="draft-fields" style="display:grid;gap:12px"></div><div class="ws-meta"></div><p class="ws-error" role="alert"></p>'
            +'<div class="ws-actions"><button class="ws-btn" type="button">取消</button><button class="ws-btn primary">在画布中检查</button></div></form>';
        const form=dialog.querySelector('form'),fields=form.querySelector('#draft-fields');
        const error=form.querySelector('.ws-error');
        const updates=[];
        form.elements.flowName.value=draft.name||'';
        form.querySelector('.ws-meta').textContent=(draft.cron?'建议调度 '+draft.cron+'。':'')
            +'进入画布后可检查字段、调试节点和试跑。此步骤不会保存、执行或启动定时任务。';
        function input(label,value,onChange){
            const group=document.createElement('label'),field=document.createElement('input');
            group.append(label,field);field.value=value||'';
            field.oninput=()=>onChange(field.value.trim());
            fields.append(group);
        }
        for(const cell of xml.querySelectorAll('root > mxCell')){
            const prop=cell.querySelector('JsonProperty');
            if(!prop)continue;
            let data;
            try{data=JSON.parse(prop.textContent);}catch(e){continue;}
            if(!data || typeof data!=='object')continue;
            updates.push(()=>{prop.textContent=JSON.stringify(data);});
            if(cell.getAttribute('id')==='0'){
                updates.unshift(()=>{data.flowName=form.elements.flowName.value.trim();});
                continue;
            }
            if(!cell.hasAttribute('vertex'))continue;
            const title=cell.getAttribute('value')||data.shape;
            const tag=document.createElement('span');tag.textContent=title;form.querySelector('.ws-tags').append(tag);
            if(['request','jsonApi','render'].includes(data.shape)){
                const key=data.shape==='render'?'render-url':'url';
                input(title+' · 网址',data[key],value=>{data[key]=value;});
                if(data.shape!=='render')input(title+' · 凭据名称（可选）',data.credential,value=>{data.credential=value;});
            }
            if(data.shape==='attachment')input(title+' · 文件地址',data['attachment-url'],value=>{data['attachment-url']=value;});
            if(data.shape==='variable'&&Array.isArray(data['variable-value'])){
                data['variable-value'].forEach((expr,index)=>{
                    if(typeof expr!=='string'||!expr.includes('extract.'))return;
                    input('提取表达式 · '+(data['variable-name']?.[index]||index+1),expr,value=>{data['variable-value'][index]=value;});
                });
            }
            if(data.shape==='executeSql')input(title+' · 数据源 ID',data.datasourceId,value=>{data.datasourceId=value;});
            if(Array.isArray(data['output-name'])){
                data['output-name'].forEach((name,i)=>input('输出列 '+(i+1),name,value=>{data['output-name'][i]=value;}));
            }
        }
        document.body.append(dialog);
        dialog.onclose=()=>dialog.remove();
        form.querySelector('button[type=button]').onclick=()=>dialog.close();
        form.onsubmit=e=>{
            e.preventDefault();
            const name=form.elements.flowName.value.trim();
            if(!name){error.textContent='请输入流程名称';return;}
            updates.forEach(update=>update());
            const token=crypto.getRandomValues(new Uint32Array(3)).join('-');
            const content=new XMLSerializer().serializeToString(xml);
            try{
                sessionStorage.setItem('gf-import-'+token,JSON.stringify({xml:content,name}));
                location.assign('editor.html?draft='+token);
            }catch(err){error.textContent='会话存储不可用，请检查浏览器设置。';}
        };
        dialog.showModal();
    };
})();

/* 生成结果和修复建议都要经过确认。选择器验证只发送用户粘贴的样本到本系统。 */
(function(){
    'use strict';
    const el=id=>document.getElementById(id);
    function dialog(title){
        const dlg=document.createElement('dialog');dlg.className='ws-dialog ai-preview';
        dlg.setAttribute('aria-label',title);
        dlg.innerHTML='<form><h2></h2><div class="ai-fields"></div><p class="op-note"></p><p class="op-error" role="alert"></p><div class="ws-actions"><button type="button" class="ws-btn">取消</button><button class="ws-btn primary">确认</button></div></form>';
        dlg.querySelector('h2').textContent=title;
        dlg.querySelector('[type=button]').onclick=()=>dlg.close();
        dlg.onclose=()=>dlg.remove();document.body.append(dlg);
        return {dlg,form:dlg.querySelector('form'),fields:dlg.querySelector('.ai-fields'),note:dlg.querySelector('.op-note'),error:dlg.querySelector('.op-error'),submit:dlg.querySelector('.primary')};
    }
    function parse(xml){
        const doc=new DOMParser().parseFromString(xml,'application/xml');
        if(doc.querySelector('parsererror')||doc.documentElement.tagName!=='mxGraphModel')throw Error('流程定义无法读取');
        const cells=[];
        for(const cell of doc.querySelectorAll('root > mxCell')){
            const property=cell.querySelector('JsonProperty');
            if(!property)continue;
            cells.push({property,id:cell.getAttribute('id'),title:cell.getAttribute('value'),data:JSON.parse(property.textContent)});
        }
        return {doc,cells};
    }
    function serialize(model){
        for(const c of model.cells)c.property.textContent=JSON.stringify(c.data);
        return new XMLSerializer().serializeToString(model.doc);
    }
    async function send(url,payload){
        const response=await fetch(url,payload?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(payload)}:{});
        const result=await response.json();
        if(!response.ok || (!Array.isArray(result) && result.code!==1))throw Error(result.message||'请求失败');
        return result.code===1?result.data:result;
    }
    function detailLink(parent,id,text){
        const a=document.createElement('a');a.className='ws-btn primary';a.textContent=text;
        a.href='editor.html?id='+encodeURIComponent(id);
        parent.append(a);
    }
    function complete(ui,id,text){
        ui.fields.replaceChildren();
        ui.note.textContent=text;
        ui.submit.hidden=true;
        ui.form.querySelector('[type=button]').textContent='关闭';
        detailLink(ui.fields,id,'打开画布');
    }
    window.gfPlanDraft=function(draft){
        const {dlg,form,fields,note,error,submit}=dialog('确认采集方案');
        const model=parse(draft.xml);
        const names=model.cells.flatMap(c=>c.data['output-name']||[]);
        fields.innerHTML='<label>流程名称<input required name="flowTitle" maxlength="64"></label>'
            +'<label class="check"><input type="checkbox" name="scheduled">保存调度计划，默认停用</label><label>Cron<input name="cron" placeholder="0 0 9 * * ?"></label>'
            +'<label class="check"><input type="checkbox" name="quality">采集结果自动验收</label>'
            +'<label>最少行数<input type="number" min="0" name="minimum" value="1"></label><label>必填列（逗号分隔）<input name="requiredFields"></label>'
            +'<label class="check"><input type="checkbox" name="alarm">连续失败时告警</label><label>连续次数<input type="number" min="1" max="1000" name="failures" value="3"></label>'
            +'<label class="check"><input type="checkbox" name="changes">监控数值变化</label>'
            +'<label>唯一标识列<select name="key"></select></label><label>数值列<select name="valueField"></select></label>'
            +'<label>变化百分比<input type="number" min="0" max="100000" step="any" name="change" value="10"></label>';
        const f=form.elements;
        f.flowTitle.value=draft.name;
        f.cron.value=draft.cron||'0 0 9 * * ?';
        f.scheduled.checked=!!draft.cron;
        f.minimum.value=draft.description.match(/(?:至少|不少于)\s*(\d+)\s*(?:条|行)/)?.[1]||'1';
        f.failures.value=draft.description.match(/连续失败\s*(\d+)/)?.[1]||'3';
        f.requiredFields.value=names.filter(Boolean).join(',');
        f.quality.checked=!!names.length;
        f.alarm.checked=/失败|告警|通知/.test(draft.description);
        const change=draft.description.match(/(?:变化|波动|涨跌|超过)[^0-9]{0,8}(\d+(?:\.\d+)?)\s*%/);
        if(change)f.change.value=change[1];
        for(const n of names){f.key.add(new Option(n,n));f.valueField.add(new Option(n,n));}
        f.key.value=names.find(n=>/名称|书名|编号|地址|链接|标题|^id$/i.test(n))||names[0];
        f.valueField.value=names.find(n=>/价|金额|数量|price|amount/i.test(n))||names[1];
        f.changes.disabled=names.length<2;
        f.changes.checked=!!change&&!f.changes.disabled;
        const groups={scheduled:['cron'],quality:['minimum','requiredFields'],alarm:['failures'],changes:['key','valueField','change']};
        for(const [toggle,controls] of Object.entries(groups)){
            const update=()=>controls.forEach(c=>{
                f[c].disabled=!f[toggle].checked;f[c].closest('label').hidden=f[c].disabled;
                f[c].required=!f[c].disabled && c!=='requiredFields';
            });
            f[toggle].onchange=update;update();
        }
        note.textContent='请核对选中的配置。保存后不会自动启用或执行。验收和变化告警将从后续执行生效。';
        submit.textContent='确认创建';
        form.onsubmit=async event=>{
            event.preventDefault();
            if(submit.disabled||submit.hidden)return;
            const name=f.flowTitle.value.trim();
            const root=model.cells.find(c=>c.id==='0');
            if(root)root.data.flowName=name;
            const body={name,xml:serialize(model)};
            if(f.scheduled.checked)body.cron=f.cron.value.trim();
            if(f.quality.checked){body.minimum=Number(f.minimum.value);body.required=f.requiredFields.value.trim();}
            if(f.alarm.checked)body.failures=Number(f.failures.value);
            if(f.changes.checked){
                if(f.key.value===f.valueField.value){error.textContent='请选择两个不同的列';return;}
                Object.assign(body,{key:f.key.value,value:f.valueField.value,changePercent:Number(f.change.value)});
            }
            submit.disabled=true;error.textContent='';
            try{
                const r=await send('/ai/flows/create',body);
                complete({form,note,fields,submit},r.id,'创建成功。'+(r.applied.join('、')||'未添加自动策略'));
            }catch(e){error.textContent=e.message;}
            finally{submit.disabled=false;}
        };
        dlg.showModal();
    };
    window.gfApplyRepair=async function(old,next,html){
        const ui=dialog('验证并修复选择器');
        const {form,dlg,fields,note,submit,error}=ui;
        fields.innerHTML='<label>选择流程<select name="flow"></select></label><div id="repair-options"></div>';
        const choices=fields.querySelector('#repair-options');
        const select=form.elements.flow;
        note.textContent='只修改所选字段。系统会校验版本并保留回滚记录。';
        submit.disabled=true;submit.textContent='保存修复版本';
        dlg.showModal();
        let model,revision,targets=[],seq=0;
        if(!html||!next||!old||old===next){error.textContent='请填写页面样本、原选择器和不同的新选择器。';return;}
        async function inspect(){
            const id=++seq;
            choices.replaceChildren();submit.disabled=true;error.textContent='';
            try{
                const response=await send('/crawler/editor/revision?id='+encodeURIComponent(select.value));
                if(id!==seq)return;
                model=parse(response.xml);revision=response.revision;targets=[];
                for(const cell of model.cells){
                    if(cell.data.shape==='rowExtract'){
                        const rowFields=JSON.parse(cell.data['row-fields']||'[]');
                        const addRowTarget=(key,index,name)=>{
                            targets.push({cell,key,index});
                            const label=document.createElement('label'),box=document.createElement('input');
                            label.className='check';box.type='checkbox';box.checked=true;box.name='target';box.value=targets.length-1;
                            label.append(box,(cell.title||cell.id)+' · '+name);choices.append(label);
                        };
                        if(cell.data['row-selector']===old)addRowTarget('row-selector',null,'行容器');
                        rowFields.forEach((field,index)=>{
                            if(field.selector===old)addRowTarget('row-fields',index,field.name);
                        });
                    }
                    for(const key of ['variable-value','output-value','render-wait-selector']){
                        const data=cell.data[key];
                        if(data==null)continue;
                        (Array.isArray(data)?data:[data]).forEach((v,i)=>{
                            if(typeof v!=='string')return;
                            const literal=["'",'"'].find(q=>v.includes(q+old+q));
                            if(key==='render-wait-selector'?v!==old:!literal||!/(?:extract\.(?:selectors?|xpaths?)\()/.test(v))return;
                            const name=cell.data[key.replace('value','name')]?.[i];
                            targets.push({cell,key,v,i,literal});
                            const label=document.createElement('label'),box=document.createElement('input');
                            label.className='check';box.type='checkbox';box.checked=true;box.name='target';box.value=targets.length-1;
                            label.append(box,(cell.title||cell.id)+' · '+(name||key));choices.append(label);
                        });
                    }
                }
                if(!targets.length)throw Error('该流程中没有找到与原选择器完全匹配的提取字段。');
                submit.disabled=false;
            }catch(e){error.textContent=e.message;}
        }
        form.onsubmit=async e=>{
            e.preventDefault();
            if(submit.disabled||submit.hidden)return;
            const selected=new FormData(form).getAll('target').map(k=>targets[Number(k)]);
            if(!selected.length){error.textContent='至少选择一项';return;}
            if(/[\r\n\\]/.test(next)||next.includes('${')||selected.some(t=>t.literal && next.includes(t.literal))){
                error.textContent='新选择器含有与表达式冲突的字符，请到画布手动检查。';return;
            }
            if(!confirm('确认将所选字段更新为「'+next+'」并保存新版本？'))return;
            submit.disabled=true;select.disabled=true;
            try{
                for(const {cell,key,v,i,literal,index} of selected){
                    if(key==='row-fields'){
                        const rowFields=JSON.parse(cell.data[key]);
                        rowFields[index].selector=next;
                        cell.data[key]=JSON.stringify(rowFields);
                        continue;
                    }
                    const changed=literal?v.replaceAll(literal+old+literal,()=>literal+next+literal):next;
                    if(Array.isArray(cell.data[key]))cell.data[key][i]=changed;
                    else cell.data[key]=changed;
                }
                const result=await send('/crawler/editor/save',{id:select.value,name:select.selectedOptions[0].text,
                    xml:serialize(model),revision});
                if(result.conflict)throw Error('流程已有更新，请重新核对要修复的字段。');
                complete(ui,result.id,'修复已保存。请试跑并核对输出，历史版本可回滚。');
            }catch(err){await inspect();error.textContent=err.message;}
            finally{select.disabled=false;}
        };
        try{
            const test=selector=>send('/crawler/selector/test',{html,selector,type:selector.startsWith('/')?'xpath':'css',limit:3});
            const [a,b,flows]=await Promise.all([test(old).catch(()=>null),test(next),send('/crawler/other')]);
            if(!b.count)throw Error('候选选择器未匹配当前样本，已停止修改。');
            note.textContent=old+' → '+next+'。样本匹配 '+(a?.count??'无效')+' → '+b.count+'。请确认目标字段。';
            for(const flow of flows)select.add(new Option(flow.name,flow.id));
            if(!flows.length)throw Error('请先创建流程');
            select.onchange=inspect;await inspect();
        }catch(err){error.textContent=err.message;}
    };
})();

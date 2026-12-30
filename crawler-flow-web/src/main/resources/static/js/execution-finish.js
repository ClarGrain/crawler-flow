/* Cross-page selections remain explicit until cleared. Every mutation is tenant-checked by the API. */
(function(){
'use strict';
const $=id=>document.getElementById(id);
const page=location.pathname.split('/').pop();
const base='/crawler/';
const state={selected:new Set()};
function el(tag,text){const n=document.createElement(tag);if(text!=null)n.textContent=text;return n;}
async function api(path,body){
 const r=await fetch(base+path,body?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}:{});
 let j;
 try{j=await r.json();}catch(_){const e=Error('服务器响应无效（HTTP '+r.status+'）');e.retryable=r.ok||r.status===408||r.status===429||r.status>=500;throw e;}
 if(!r.ok||j?.code!=null&&j.code!==1){const e=Error(j?.message||'请求失败（HTTP '+r.status+'）');e.retryable=!r.ok&&(r.status===408||r.status===429||r.status>=500);throw e;}
 return j?.code===1?j.data:j;
}
function message(s){if(window.layui?.layer)layui.layer.msg(s);else alert(s);}
function button(text,action){const b=el('button',text);b.type='button';b.className='ws-btn';b.onclick=async()=>{b.disabled=true;try{await action();}catch(e){message(e.message);}finally{b.disabled=false;}};return b;}
function selectionBar(container,fetchAll,mutate){
 const bar=el('div');bar.className='ws-filter';
 const count=el('span','已选 0 条');count.role='status';
 bar.append(button('选中当前页',()=>{document.querySelectorAll('input.finish-select').forEach(c=>{c.checked=true;state.selected.add(c.value);});update();}),
  button('跨页选择当前筛选结果',async()=>{const rows=await fetchAll();rows.forEach(r=>state.selected.add(r.id));render();update();}),
  button('清空选择',()=>{state.selected.clear();render();update();}),count);
 container.prepend(bar);
 function update(){const value='已选 '+state.selected.size+' 条（跨页保留）';if(count.textContent!==value)count.textContent=value;}
 function render(){
  const query=page==='history.html'?'#history-body tr[data-id]':'.gf-flow-results[data-flow]';
  document.querySelectorAll(query).forEach(cell=>{
   if(cell.querySelector('input.finish-select'))return;
   const id=cell.dataset.id||cell.dataset.flow;
   const input=document.createElement('input');input.type='checkbox';input.className='finish-select';input.value=id;input.checked=state.selected.has(id);
   input.setAttribute('aria-label','选择此记录');input.style.cssText='width:15px;height:15px;accent-color:var(--gf-accent);margin-right:8px;flex:none';
   input.onclick=e=>e.stopPropagation();
   input.onchange=()=>{if(input.checked)state.selected.add(id);else state.selected.delete(id);update();};
   if(page==='history.html')cell.cells[0].prepend(input);else cell.prepend(input);
  });
  document.querySelectorAll('input.finish-select').forEach(c=>c.checked=state.selected.has(c.value));update();
 }
 new MutationObserver(render).observe(container,{subtree:true,childList:true});
 return {bar,render,ids:()=>Array.from(state.selected)};
}
async function collect(path,params){
 const rows=[];for(let p=1;p<=3;p++){
  params.set('page',p);params.set('limit','200');
  const page=await api(path+'?'+params);
  rows.push(...page.content);
  if(rows.length>=page.totalElements)break;
 }
 if(rows.length>500)throw Error('最多选择500条，请缩小筛选范围');
 return rows;
}
if(page==='history.html'){
 const form=$('gf-history-filters');
 for(const [key,label] of [['minDuration','最短耗时 ms'],['maxDuration','最长耗时 ms'],['minOutput','最少输出行'],['maxOutput','最多输出行']]){
  const input=el('input');input.type='number';input.min='0';input.name=key;input.placeholder=label;input.setAttribute('aria-label',label);input.className='layui-input';input.style.width='134px';
  input.value=new URLSearchParams(location.search).get(key)||'';form.append(input);
 }
 const selection=selectionBar(document.querySelector('.gf-run-log'),()=>collect('executions',new URLSearchParams(new FormData(form))));
 selection.bar.append(button('续跑已选记录',async()=>{
  const ids=selection.ids();if(!ids.length)throw Error('请先选择执行记录');
  if(ids.length>500)throw Error('最多选择500条，请缩小筛选范围');
  await showBatchResume(ids);
 }));
 const observer=new MutationObserver(()=>{
  document.querySelectorAll('#history-body tr[data-id]').forEach(row=>{
   if(row.querySelector('.finish-progress'))return;
   const action=button('节点与明细',()=>showProgress(row.dataset.id));action.classList.add('finish-progress');
   row.lastElementChild.append(action);
  });
 });
 observer.observe($('history-body'),{childList:true});
}
if(page==='crawlerList.html'){
 const tools=$('flow-tools');let favorites=new Set();
 const selection=selectionBar(document.querySelector('.gf-page'),()=>collect('list',new URLSearchParams(Object.entries(window.filter||{}))));
 for(const [text,enabled] of [['启用已选调度',true],['停用已选调度',false]]){
  selection.bar.append(button(text,async()=>{
   const ids=selection.ids();if(!ids.length)throw Error('请先选择流程');
   if(!confirm(text+' '+ids.length+' 个流程？'))return;
   const result=await api('workspace/batch-status',{ids,enabled});
   message('成功 '+result.filter(x=>x.ok).length+' / '+result.length+'。'+result.filter(x=>!x.ok).slice(0,4).map(x=>x.message).join('；'));
   window.reloadTable();
  }));
 }
 tools.append(button('☆ 我的收藏',function(){
  window.filter.favorite=window.filter.favorite?'':'1';
  this?.setAttribute?.('aria-pressed',String(!!window.filter.favorite));window.reloadTable();
 }));
 function fav(){
  document.querySelectorAll('.gf-flow-results[data-flow]').forEach(cell=>{
   if(cell.querySelector('.finish-favorite'))return;
   const id=cell.dataset.flow;
   const b=button(favorites.has(id)?'★ 取消收藏':'☆ 收藏',async()=>{
    await api('workspace/favorite?id='+encodeURIComponent(id)+'&selected='+!favorites.has(id),{});
    if(favorites.has(id))favorites.delete(id);else favorites.add(id);
    b.textContent=favorites.has(id)?'★':'☆';
   });
   b.classList.add('finish-favorite');b.title='我的收藏';b.textContent=favorites.has(id)?'★':'☆';cell.append(b);
  });
 }
 api('workspace/favorites').then(ids=>{favorites=new Set(ids);fav();}).catch(()=>{});
 document.addEventListener('gf-flow-rendered',fav);
}
function resultLink(id,label){
 const a=el('a',label||id);a.href='history.html?view=results#execution='+encodeURIComponent(id);a.target='_blank';a.rel='noopener';return a;
}
function openDialog(label){
 const dialog=el('dialog');dialog.className='ws-dialog';dialog.style.width='min(1000px,92vw)';dialog.setAttribute('aria-label',label);
 dialog.append(el('h2',label),button('关闭',()=>dialog.close()));
 dialog.onclose=()=>dialog.remove();
 document.body.append(dialog);dialog.showModal();return dialog;
}
function resultTable(headers){
 const wrap=el('div');wrap.className='gf-table-wrap';const table=el('table');table.className='gf-table';
 const head=table.createTHead().insertRow();headers.forEach(text=>head.append(el('th',text)));
 const body=table.createTBody();wrap.append(table);return {wrap,body};
}
function saveReport(rows){
 // JSON preserves multiline failures and avoids interpreting spreadsheet formula text.
 const url=URL.createObjectURL(new Blob([JSON.stringify(rows,null,2)],{type:'application/json;charset=utf-8'}));
 const a=el('a');a.href=url;a.download='crawler-resume-report.json';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
}
async function showBatchResume(ids,existingDialog){
 const dialog=existingDialog||openDialog('批量续跑预检与结果');
 if(existingDialog)dialog.replaceChildren(el('h2','批量续跑预检与结果'),button('关闭',()=>dialog.close()));
 const state=el('p','正在检查 '+ids.length+' 条记录，不会执行任务…');state.role='status';dialog.append(state);
 let checks;
 try{checks=await api('executions/resume-selected/preflight',{ids});}
 catch(e){state.textContent='预检失败：'+e.message;dialog.append(button('重新预检',()=>showBatchResume(ids,dialog)));return;}
 if(!dialog.open)return;
 const eligible=checks.filter(x=>x.eligible).map(x=>x.id);
 const view=resultTable(['原执行记录','流程','预检','原因','新执行记录']);
 dialog.append(view.wrap);
 let report=checks.map(x=>({id:x.id,flowName:x.flowName||'',status:x.eligible?'待确认':'不符合条件',message:x.message||''}));
 function render(){
  view.body.replaceChildren();
  for(const item of report){
   const row=view.body.insertRow();
   row.insertCell().append(resultLink(item.id));
   row.insertCell().textContent=item.flowName||'—';row.insertCell().textContent=item.status;
   row.insertCell().textContent=item.message||'—';
   const newCell=row.insertCell();if(item.newExecutionId)newCell.append(resultLink(item.newExecutionId));else newCell.textContent='—';
  }
 }
 state.textContent='共 '+checks.length+' 条 · 可续跑 '+eligible.length+' 条 · 不符合条件 '+(checks.length-eligible.length)+' 条。预检不占用 checkpoint，实际执行时会重新校验。';
 render();
 const actions=el('div');actions.className='ws-actions';
 const download=button('导出完整报告',()=>saveReport(report));actions.append(download);
 let submit;
 if(eligible.length){
  submit=button('确认续跑 '+eligible.length+' 条',async()=>{
   if(!confirm('确认执行这 '+eligible.length+' 条通过预检的记录？将真实续跑流程。'))return;
   submit.remove();
   const close=dialog.querySelector('button');close.disabled=true;download.disabled=true;dialog.oncancel=e=>e.preventDefault();
   state.textContent='正在续跑 '+eligible.length+' 条… 请勿重复提交。';
   // Keep a single outcome for every original selection, including rows rejected in preflight.
   try{
    const results=await api('executions/resume-selected',{ids:eligible,mode:'from_failure'});
    const byId=new Map(results.map(x=>[x.id,x]));
    report=report.map(item=>{
     if(item.status!=='待确认')return item;
     const result=byId.get(item.id);
     if(!result)return {...item,status:'状态待核对',message:'未收到此记录的执行结果，请核对后重试'};
     const response=result.response,data=response?.data;
     const ok=response?.code===1&&data?.success===true&&!data.leaseLost&&data.checkpointConsumed!==false;
     const error=[data?.error,...(Array.isArray(data?.errors)?data.errors:[])].filter(Boolean).join('；');
     return {...item,status:ok?'续跑成功':response?.code===1?'续跑未确认完成':'未受理',
        message:ok?'完成，输出 '+(data.outputCount||0)+' 行':result.error||error||(data?.leaseLost?'checkpoint 租约异常，请核对结果':null)||(response?.code===1?'续跑未确认完成':response?.message)||'续跑失败',
        newExecutionId:data?.executionId||null};
    });
   }catch(e){
    // Network abort may occur after a successful submission; never auto-repeat a mutation.
    report=report.map(item=>item.status==='待确认'?{...item,status:'状态待核对',message:'请求未返回，请先刷新预检核对：'+e.message}:item);
   }
   close.disabled=false;download.disabled=false;dialog.oncancel=null;
   const succeeded=report.filter(x=>x.status==='续跑成功').length;
   state.textContent='成功 '+succeeded+' 条 · 其他 '+(report.length-succeeded)+' 条。下方保留每条结果。';
   render();
   const retry=report.filter(x=>x.status!=='续跑成功').map(x=>x.id);
   if(retry.length)actions.append(button('重新预检未成功项',()=>showBatchResume(retry,dialog)));
  });
  actions.append(submit);
 }
 dialog.append(actions);
}
async function showProgress(id){
 const dialog=el('dialog');dialog.className='ws-dialog';dialog.style.width='min(1000px,92vw)';dialog.setAttribute('aria-label','节点与增量明细');
 const title=el('h2','执行节点与增量明细'),state=el('p','正在加载…'),notice=el('p'),timestamp=el('p','尚未收到数据'),rows=el('pre'),close=button('关闭',()=>dialog.close());
 notice.role='status';timestamp.className='ws-meta';
 const timings=resultTable(['节点','状态','耗时（ms）']);
 const replay=el('a','在画布回放 →');
 replay.href='editor.html?executionId='+encodeURIComponent(id);
 replay.className='ws-btn';
 let timer,closed=false,pending=false,delay=2000,active=true;
 const retry=button('立即重试',()=>{if(!pending){clearTimeout(timer);return refresh();}});
 dialog.append(title,close,replay,retry,state,timestamp,notice,timings.wrap,rows);document.body.append(dialog);dialog.showModal();
 dialog.onclose=()=>{closed=true;clearTimeout(timer);dialog.remove();};
 function schedule(ms){clearTimeout(timer);if(!closed&&active)timer=setTimeout(refresh,ms);}
 async function refresh(){
  if(closed||pending)return;
  if(document.hidden){schedule(2000);return;}
  pending=true;
  try{
   const d=await api('executions/'+encodeURIComponent(id)+'/progress');if(closed)return;
   state.textContent=(d.state||'')+' · 已输出 '+(d.outputCount||0)+' 行 · 预览前 '+d.previewLimit+' 行';
   timestamp.textContent='最后成功更新：'+new Date().toLocaleString('zh-CN');
   notice.textContent='';delay=2000;
   timings.body.replaceChildren();
   const list=Array.isArray(d.nodeTimings)?d.nodeTimings:Object.values(d.nodeTimings||{});
   list.slice(-200).forEach(t=>{
    const tr=timings.body.insertRow();
    tr.insertCell().textContent=t.nodeName||t.name||t.nodeId||'节点';
    tr.insertCell().textContent=({SUCCESS:'成功',FAILED:'失败'})[t.status]||t.status||'—';
    tr.insertCell().textContent=t.durationMs??'—';
   });
   if(list.length>200)notice.textContent='显示最近 200 条节点耗时记录。';
   rows.textContent=JSON.stringify(d.preview||[],null,2);
   active=['RUNNING','PAUSED','QUEUED'].includes(d.state);
   if(active)schedule(2000);
  }catch(e){
   if(closed)return;
   // Keep last successful snapshot and retry with a bounded exponential backoff.
   delay=Math.min(30000,delay*2);
   notice.textContent='读取失败：'+e.message+'。保留上次数据，'+delay/1000+' 秒后自动重试。';
   if(e.retryable===false){
    notice.textContent='读取失败：'+e.message+'。保留上次数据，请核对权限或状态后手动重试。';active=false;
   }else{active=true;schedule(delay);}
  }finally{pending=false;}
 }
 refresh();
}
if(page==='tasks.html'){
 new MutationObserver(()=>{
  document.querySelectorAll('#tasks tr').forEach(row=>{
   const id=row.dataset.executionId||row.querySelector('[data-id]')?.dataset.id;
   if(id&&!row.querySelector('.finish-progress')){
    const b=button('节点与明细',()=>showProgress(id));b.className+=' finish-progress';row.lastElementChild.append(b);
   }
  });
 }).observe($('tasks'),{childList:true});
}
})();

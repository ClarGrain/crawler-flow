/* Replays recorded node completions. Visualization never writes to the workflow model. */
(function(){
 'use strict';
 let opened=null;
 const ACTIVE=new Set(['RUNNING','QUEUED','PAUSED']);
 const STATES={SUCCESS:'成功',FAILED:'失败',PARTIALLY_SUCCEEDED:'部分成功',RUNNING:'运行中',QUEUED:'排队中',PAUSED:'已暂停',CANCELLED:'已取消'};
 function element(tag,text,className){
  const node=document.createElement(tag);
  if(text!=null)node.textContent=text;
  if(className)node.className=className;
  return node;
 }
 function timings(value){
  if(typeof value==='string'){try{value=JSON.parse(value);}catch(e){return [];}}
  if(!Array.isArray(value))return [];
  return value.slice(0,1000).filter(item=>item&&typeof item==='object').map(item=>({
   nodeId:String(item.nodeId??''),
   nodeName:String(item.nodeName??item.nodeId??'未命名节点'),
   durationMs:Math.max(0,Number(item.durationMs)||0),
   status:String(item.status||'UNKNOWN')
  }));
 }
 async function read(path,signal){
  const response=await fetch(path,{signal});
  const data=await response.json();
  if(!response.ok||data.code!==1)throw Error(data.message||'执行数据读取失败');
  return data.data;
 }
 window.gfOpenExecutionReplay=async function(options){
  if(opened)opened.close();
  const {graph,model,flowId}=options;
  if(!flowId||flowId==='new'){layui.layer.msg('请先保存流程');return;}
  const dialog=element('dialog',null,'er-dialog');
  dialog.setAttribute('aria-labelledby','er-title');
  const head=element('header'),title=element('h2','正式执行 · 节点轨迹回放');
  title.id='er-title';
  const close=element('button','关闭');
  close.type='button';close.setAttribute('aria-label','关闭执行回放');
  head.append(title,close);
  const note=element('p','按真实节点完成顺序，在当前画布中定位。历史版本已删除的节点会明确提示，回放不会再次执行任务或修改流程。','er-note');
  const batch=element('select');batch.id='er-execution';batch.setAttribute('aria-label','选择执行记录');
  const status=element('p','正在读取…','er-status');status.setAttribute('role','status');
  const error=element('p',null,'er-error');error.setAttribute('role','alert');
  const controls=element('div',null,'er-controls');
  const button=(id,text)=>{const b=element('button',text);b.type='button';b.id=id;controls.append(b);return b;};
  const start=button('er-start','从头播放'),prev=button('er-prev','上一步'),play=button('er-play','播放'),next=button('er-next','下一步');
  const speed=element('select');speed.id='er-speed';speed.setAttribute('aria-label','播放速度');
  for(const value of [.5,1,2,4])speed.add(new Option(value+'×',String(value)));speed.value='1';controls.append(speed);
  const range=element('input');range.id='er-range';range.type='range';range.min='0';range.max='0';range.value='0';range.setAttribute('aria-label','跳转到节点事件');
  const current=element('p','尚无节点事件','er-current');
  const jump=element('select');jump.id='er-jump';jump.setAttribute('aria-label','按节点跳转');
  const help=element('p','演示停留时间按节点耗时和速度换算，限制在 0.25–2.5 秒。实际耗时单独展示。','er-note');
  const timeline=element('ol',null,'er-timeline');
  const details=element('details',null,'er-preview'),summary=element('summary','本次结果样本（最多 100 行）'),preview=element('pre');
  details.append(summary,preview);
  dialog.append(head,note,batch,status,error,controls,range,current,jump,help,timeline,details);
  document.body.append(dialog);
  opened=dialog;
  let closed=false,seq=0,polling=false,controller=null,pollTimer=null,playTimer=null;
  let items=[],position=-1,playing=false,executionState='',record=null,highlighted=null,shownCell=null;
  const originalVisibility=graph.isCellVisible;
  function replayVisibility(cell){return cell===shownCell||originalVisibility.call(this,cell);}
  graph.isCellVisible=replayVisibility;
  function clearHighlight(){
   if(highlighted){highlighted.classList.remove('er-active-node','er-failed-node');highlighted=null;}
   if(shownCell){const old=shownCell;shownCell=null;graph.view.invalidate(old);graph.view.validate();}
  }
  function pause(){
   playing=false;clearTimeout(playTimer);playTimer=null;play.textContent='播放';
   play.setAttribute('aria-pressed','false');
  }
  function alive(){return !closed&&dialog.open;}
  function highlight(item){
   clearHighlight();
   const cell=item.nodeId?model.getCell(item.nodeId):null;
   if(!cell)return '此节点在当前版本中不存在，可通过版本管理查看执行时定义';
   // A collapsed node may be shown temporarily through the view, without changing visible in XML.
   if(!originalVisibility.call(graph,cell)){shownCell=cell;graph.view.invalidate(cell);graph.view.validate();}
   const shape=graph.view.getState(cell)?.shape?.node;
   if(shape){highlighted=shape;shape.classList.add('er-active-node');if(item.status==='FAILED')shape.classList.add('er-failed-node');}
   graph.scrollCellToVisible(cell);
   return '';
  }
  function controlsState(){
   const empty=!items.length;
   start.disabled=empty;prev.disabled=empty||position<=0;next.disabled=empty||position>=items.length-1;
   play.disabled=empty;range.disabled=empty;jump.disabled=empty;
   range.max=String(Math.max(0,items.length-1));range.value=String(Math.max(0,position));
  }
  function show(index){
   if(!items.length){position=-1;current.textContent='尚无节点事件';clearHighlight();controlsState();return;}
   position=Math.max(0,Math.min(items.length-1,index));
   const item=items[position],message=highlight(item);
   const sum=items.slice(0,position+1).reduce((n,row)=>n+row.durationMs,0);
   current.textContent='第 '+(position+1)+' / '+items.length+' 步 · '+item.nodeName+' · '+(STATES[item.status]||item.status)+' · '+item.durationMs+' ms · 累计节点耗时 '+sum+' ms'+(message?'。'+message:'');
   jump.value=String(position);
   timeline.querySelectorAll('li').forEach((li,n)=>{
    li.classList.toggle('er-selected',n===position);
    const b=li.firstElementChild;
    if(n===position)b.setAttribute('aria-current','step');else b.removeAttribute('aria-current');
   });
   controlsState();
  }
  function schedule(){
   clearTimeout(playTimer);playTimer=null;
   if(!playing||!alive())return;
   if(position>=items.length-1){
    if(!ACTIVE.has(executionState))pause();
    else current.textContent+=' · 等待新的节点事件';
    return;
   }
   const millis=Math.min(2500,Math.max(250,(items[position]?.durationMs||500)/Number(speed.value)));
   playTimer=setTimeout(()=>{if(!playing||!alive())return;show(position+1);schedule();},millis);
  }
  function resume(fromStart=false){
   if(!items.length)return;
   if(fromStart||position>=items.length-1&&!ACTIVE.has(executionState))show(0);
   playing=true;play.textContent='暂停';play.setAttribute('aria-pressed','true');schedule();
  }
  function step(index){pause();show(index);}
  play.onclick=()=>playing?pause():resume();
  start.onclick=()=>{pause();show(0);resume();};
  prev.onclick=()=>step(position-1);next.onclick=()=>step(position+1);
  speed.onchange=()=>{if(playing)schedule();};
  range.oninput=()=>step(Number(range.value));
  jump.onchange=()=>step(Number(jump.value));
  close.onclick=()=>dialog.close();
  function rebuild(){
   timeline.replaceChildren();jump.replaceChildren();
   items.forEach((item,index)=>{
    const li=element('li'),b=element('button',(index+1)+'. '+item.nodeName+' · '+(STATES[item.status]||item.status)+' · '+item.durationMs+' ms');
    b.type='button';b.onclick=()=>step(index);li.append(b);timeline.append(li);
    jump.add(new Option((index+1)+'. '+item.nodeName,String(index)));
   });
  }
  async function refresh(reset){
   if(closed||polling&&!reset)return;
   const token=++seq;
   if(controller)controller.abort();
   controller=new AbortController();
   const signal=controller.signal;
   polling=true;
   if(reset){pause();items=[];position=-1;record=null;error.textContent='';timeline.replaceChildren();jump.replaceChildren();show(-1);}
   try{
    const execution=await read('/crawler/executions/'+encodeURIComponent(batch.value),signal);
    if(token!==seq||closed)return;
    if(String(execution.flowId)!==String(flowId))throw Error('所选执行不属于当前流程，已停止回放');
    record=execution;
    let progress;
    try{progress=await read('/crawler/executions/'+encodeURIComponent(batch.value)+'/progress',signal);}
    catch(e){
     if(signal.aborted)throw e;
     progress={state:execution.status,nodeTimings:execution.nodeTimingsJson,outputCount:execution.outputCount};
    }
    if(token!==seq||closed)return;
    const previousLength=items.length,previous=position;
    items=timings(progress.nodeTimings??execution.nodeTimingsJson);
    executionState=String(progress.state||execution.status||'UNKNOWN');
    const saved=execution.savedCount==null?'': ' · 已保存 '+execution.savedCount+' 行';
    status.textContent=(execution.flowName||'流程')+' · '+(STATES[executionState]||executionState)+' · 输出 '+(progress.outputCount??execution.outputCount??0)+' 行'+saved+(progress.nodeName?' · 当前节点 '+progress.nodeName:'');
    const sample=JSON.stringify(Array.isArray(progress.preview)?progress.preview.slice(0,100):[],null,2);
    preview.textContent=sample.length>200000?sample.slice(0,200000)+'\n…样本超过 200,000 字符，余下内容请在结果页查看':sample;
    rebuild();show(reset||previous<0?0:previous);
    error.textContent='';
    if(playing&&items.length>previousLength&&!playTimer)schedule();
    if(!ACTIVE.has(executionState)&&position>=items.length-1)pause();
   }catch(e){
    if(signal.aborted||closed||token!==seq)return;
    pause();error.textContent=e.message||'读取失败，请重新选择执行记录';
   }finally{if(token===seq)polling=false;controlsState();}
  }
  batch.onchange=()=>refresh(true);
  dialog.addEventListener('close',()=>{
   closed=true;++seq;pause();clearInterval(pollTimer);controller?.abort();clearHighlight();
   if(graph.isCellVisible===replayVisibility)graph.isCellVisible=originalVisibility;
   if(opened===dialog)opened=null;
   dialog.remove();
  });
  dialog.showModal();controlsState();
  try{
   const response=await fetch('/crawler/executions?flowId='+encodeURIComponent(flowId)+'&limit=50');
   const list=await response.json();
   if(closed)return;
   if(!response.ok||!Array.isArray(list.content))throw Error('执行列表读取失败');
   list.content.forEach(row=>batch.add(new Option((row.startTime||'')+' · '+(STATES[row.status]||row.status)+' · '+row.id,row.id)));
   const requested=options.executionId;
   if(requested&&!list.content.some(row=>row.id===requested))batch.add(new Option('指定执行 · '+requested,requested));
   if(requested)batch.value=requested;
   if(!batch.value){status.textContent='当前流程还没有执行记录';return;}
   await refresh(true);
   pollTimer=setInterval(()=>{if(alive()&&ACTIVE.has(executionState)&&!document.hidden)refresh(false);},2500);
  }catch(e){if(!closed){error.textContent=e.message;status.textContent='暂时无法加载执行轨迹';}}
 };
})();

/* 编辑器工作台。草稿仅保存在当前浏览器会话，页面预览不加载外部资源。 */
(function () {
 'use strict';
 const $id = id => document.getElementById(id);
  function message(text) { layui.layer.msg(text); }
 function panel(options,box){document.body.append(box);options.content=layui.$(box);options.end=()=>box.remove();return layui.layer.open(options);}
 function selectorFrameScript(token) {
  document.addEventListener('click',event=>{
   event.preventDefault();
   event.stopPropagation();
   const element=event.target;
   if(element===document.body)return;
   const parts=[];
   let node=element;
   while(node&&node!==document.body&&parts.length<5){
    let selector=node.localName;
    if(node.id){
     selector+='#'+CSS.escape(node.id);
     parts.unshift(selector);
     break;
    }
    if(node.classList.length){
     selector+='.'+Array.from(node.classList).slice(0,2).map(c=>CSS.escape(c)).join('.');
    }
    parts.unshift(selector);
    node=node.parentElement;
   }
   document.querySelectorAll('[data-ew-selected]').forEach(n=>n.removeAttribute('data-ew-selected'));
   element.setAttribute('data-ew-selected','');
   const xpath=[];
   node=element;
   while(node&&node!==document.body){
    xpath.unshift(node.localName);
    node=node.parentElement;
   }
   parent.postMessage({kind:'gfPick',token,selector:parts.join(' > '),xpath:'//'+xpath.join('/')},'*');
  },true);
 }
 function boot(scope) {
  if (!window.editor || !editor.graph) return;
  const graph=editor.graph, model=graph.getModel();
  let baseline=editor.getXML(), inflight=null, saveTimer, dirtyTimer, approved=false, initialized=false, saveError=false, externalSaving=false;
  const currentId=()=>new URLSearchParams(location.search).get('id') || window.flowId || 'new';
  const draftKey=()=> 'gf-editor-draft:'+scope+':'+currentId();
  const state=document.createElement('span');state.id='gf-editor-save-state';state.role='status';state.textContent='已加载';
  document.querySelector('.gf-editor-brand').append(state);
  const getXML=()=>editor.getXML();
  function isDirty(){return initialized && getXML()!==baseline;}
  let signedOut=false;
  function saveDraft(){
   if(signedOut||!isDirty())return;
   try {const xml=getXML();if(xml.length<800000)sessionStorage.setItem(draftKey(),JSON.stringify({xml,time:Date.now()}));}
   catch(e){ state.textContent='草稿缓存不可用，请保存'; }
  }
  function changed(){
   if(!initialized)return;
   approved=false;
   clearTimeout(dirtyTimer);
   dirtyTimer=setTimeout(()=>{
    if(!inflight&&!saveError&&!externalSaving)state.textContent=isDirty()?'有未保存修改':'已保存';
    clearTimeout(saveTimer);saveTimer=setTimeout(saveDraft,700);
   },60);
  }
  model.addListener(mxEvent.CHANGE,changed);
  document.addEventListener('input',e=>{if(e.target.closest('.properties-container,.xml-container'))changed();});
  document.addEventListener('keyup',e=>{if(e.target.closest('.properties-container'))changed();});
  function rootData(){const root=model.getRoot();return root.data||(root.data=new JsonProperty());}
  function validate(){
   const children=model.getChildren(graph.getDefaultParent())||[];
   const cells=children.filter(c=>c.isVertex()), edges=children.filter(c=>c.isEdge());
   const errors=[],warnings=[], starts=cells.filter(c=>c.data&&c.data.get('shape')==='start');
   const issue=(cell,text)=>errors.push({id:cell&&String(cell.id),text});
   function checkProxy(cell, value, pool){
    const entries=pool?String(value||'').split(/[\r\n,;]+/):[String(value||'')];
    for(const entry of entries){
     const proxy=entry.trim();
     if(!proxy || proxy.includes('${') || (!pool && /^(none|direct)$/i.test(proxy)))continue;
     const match=proxy.match(/^(?:(?:https?|socks5):\/\/)?(?:[^/]+@)?([^/@]+):(\d{1,5})(?:\/.*)?$/i);
     if(!match || !match[1].trim() || Number(match[2])<1 || Number(match[2])>65535){
      issue(cell,'代理配置无效，请使用 host:port 或 http、https、socks5 协议，端口为 1 到 65535 的整数');
      break;
     }
    }
   }
   checkProxy(null,rootData().get('proxy-pool'),true);
   if(starts.length!==1)issue(null,'流程需要且只能有一个开始节点');
   if(cells.length<2)issue(null,'请添加请求或处理节点');
   for(const c of cells){const p=c.data&&c.data.object||{},name=c.value||c.id;
    if(['request','jsonApi'].includes(p.shape)){
     checkProxy(c,p.proxy,false);
     checkProxy(c,p['proxy-pool'],true);
    }
    const required={condition:['condition-expression'],pagination:['pages-from','pages-to'],regexExtract:['regex-source','regex-pattern'],attachment:['attachment-url'],workbook:['workbook-source'],channelNotify:['notify-channel','notify-url','notify-text'],rowExtract:['row-selector','row-fields','row-target']};
    for(const field of required[p.shape]||[])if(!String(p[field]||'').trim())issue(c,name+' 需要填写 '+field);
    if(['request','jsonApi'].includes(p.shape)&&!String(p.url||'').trim())issue(c,name+'需要填写 URL');
    if(p.shape==='render'&&!String(p['render-url']||'').trim())issue(c,name+'需要填写渲染 URL');
    if(p.shape==='output'){
     const names=p['output-name']||[],values=p['output-value']||[];
     if(!names.some(s=>String(s).trim()))issue(c,name+'至少需要一个输出字段');
     if(names.length!==values.length||values.some(v=>!String(v||'').trim()))issue(c,name+'的输出字段和值需要逐一完整配置');
     if(new Set(names).size!==names.length)issue(c,name+'存在重复的输出字段名称');
    }
    if(p.shape==='variable'&&(p['variable-name']||[]).some(n=>!String(n).trim()))issue(c,name+'存在空变量名');
    for(const [key,v] of Object.entries(p))for(const s of Array.isArray(v)?v:[v]){
     if(typeof s==='string'&&s.includes('${')&&!s.slice(s.indexOf('${')).includes('}'))issue(c,name+'的 '+key+' 表达式缺少右括号');
    }
   }
   const reachable=new Set(starts.map(c=>c.id)); let grew=true;
   while(grew){grew=false;for(const e of edges)if(e.source&&e.target&&reachable.has(e.source.id)&&!reachable.has(e.target.id)){reachable.add(e.target.id);grew=true;}}
   cells.filter(c=>!reachable.has(c.id)).forEach(c=>issue(c,'节点“'+(c.value||c.id)+'”无法从开始节点到达'));
   if(edges.some(e=>!e.source||!e.target))issue(null,'存在未连接完整的连线');
   if(edges.some(e=>e.source===e.target))warnings.push('存在自循环，请确认循环次数或退出条件');
   if(cells.every(c=>!c.data||c.data.get('shape')!=='output'))warnings.push('没有输出节点，运行后可能没有结果明细');
   return {errors,warnings};
  }
  function showValidation(){const result=validate();const box=document.createElement('div');box.className='ew-validation';
   const title=document.createElement('h3');title.textContent=result.errors.length?'请先处理 '+result.errors.length+' 项配置问题':'基础配置检查通过';box.append(title);
   result.errors.forEach(i=>{const b=document.createElement('button');b.type='button';b.textContent=i.text;b.onclick=()=>{const cell=model.getCell(i.id);if(cell){graph.setSelectionCell(cell);graph.scrollCellToVisible(cell);}};box.append(b);});
   result.warnings.forEach(t=>{const p=document.createElement('p');p.textContent=t;box.append(p);});
   if(!result.errors.length){const p=document.createElement('p');p.textContent='表达式求值和数据源连接请继续使用节点调试或小样本试跑确认。';box.append(p);}
   panel({type:1,title:'运行前检查',area:[Math.min(560,innerWidth-24)+'px','auto']},box);return result;
  }
  window.gfEditorCanLeave=async function(reason,ask=window.cfConfirm){
   if(inflight||externalSaving){message('正在保存，请稍候');return false;}
   if(!isDirty()||approved)return true;
   const reviewed=getXML();
   let accept;try{accept=await ask(reason==='logout'?'本页有未保存的修改，退出登录将清除会话草稿。仍要退出吗？':'流程尚未保存。离开后可在当前浏览器会话恢复草稿，确定离开吗？');}catch(e){message('确认未完成，请重试');return false;}
   if(!accept)return false;
   if(inflight||externalSaving||getXML()!==reviewed){message('草稿已发生变化，请重新确认');return false;}
   if(reason==='logout')return true;
   saveDraft();approved=true;return true;
  };
  window.gfEditorSignedOut=function(){
   signedOut=true;
   approved=true;
   clearTimeout(dirtyTimer);
   clearTimeout(saveTimer);
  };
  addEventListener('beforeunload',e=>{saveDraft();if(isDirty()&&!approved){e.preventDefault();e.returnValue='';}});
  const saveButton=document.querySelector('.btn-save');
  function save(){
   if(inflight)return inflight;
   const xml=getXML(), name=rootData().get('flowName')||rootData().get('crawlerName') || rootData().get('gitleeName')||'未定义名称';
   const previousKey=draftKey(), values={xml,name}; const id=currentId();if(id!=='new')values.id=id;
   saveError=false;state.textContent='保存中…';saveButton.setAttribute('aria-disabled','true');
   inflight=new Promise(resolve=>{
    layui.$.ajax({url:'crawler/save',type:'POST',data:values,
     success:function(id){
      if(typeof id!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(id.trim())){saveError=true;state.textContent='保存失败，请检查服务返回';message(state.textContent);resolve(false);return;}
      window.flowId=id.trim();const url=new URL(location.href);url.searchParams.set('id',window.flowId);url.searchParams.delete('draft');history.replaceState(null,'',url);
      baseline=xml;try{sessionStorage.removeItem(previousKey);sessionStorage.removeItem(draftKey());}catch(e){}
      state.textContent=getXML()===xml?'已保存':'有未保存修改';message('保存成功');resolve(true);
     },
     error:function(xhr){saveError=true;state.textContent='保存失败，修改已保留';message((xhr.responseJSON&&xhr.responseJSON.message)||'保存失败，请检查网络后重试');saveDraft();resolve(false);},
     complete:function(){saveButton.removeAttribute('aria-disabled');inflight=null;}
    });
   });return inflight;
  }
  window.gfEditorSave=save;
  window.Save=save;
  document.addEventListener('click',e=>{
   if(e.target.closest('.btn-return')){
    e.preventDefault();e.stopImmediatePropagation();
    void window.gfEditorCanLeave().then(ok=>{if(ok)location.href='crawlerList.html';});
    return;
   }
   if(e.target.closest('.btn-test')){const r=validate();if(r.errors.length){e.preventDefault();e.stopImmediatePropagation();showValidation();}}
  },true);
  function addTool(label,action,title){const b=document.createElement('button');b.type='button';b.className='ew-tool';b.textContent=label;b.title=title||label;b.onclick=action;document.querySelector('.toolbar-container ul').append(b);return b;}
  addTool('检查配置',showValidation);
  function layout(){
   const vertices=graph.getChildVertices(graph.getDefaultParent()),edges=graph.getChildEdges(graph.getDefaultParent());
   const pending=new Set(vertices);let wave=0;
   model.beginUpdate();try{
    while(pending.size){let row=[...pending].filter(c=>!edges.some(e=>e.target===c&&e.source&&pending.has(e.source)&&e.source!==c));if(!row.length)row=[[...pending][0]];
     row.forEach((c,i)=>{const geo=model.getGeometry(c).clone();geo.x=70+wave*190;geo.y=70+i*130;model.setGeometry(c,geo);pending.delete(c);});wave++;
    }
   }finally{model.endUpdate();}
   graph.view.scaleAndTranslate(1,0,0);message('已按连线自动排列，可撤销');
  }
  addTool('自动布局',layout);
  addTool('适应画布',()=>{graph.fit(32);graph.center();});
  addTool('放大',()=>graph.zoomIn());addTool('缩小',()=>graph.zoomOut());
  addTool('全屏',async()=>{
   try{
    if(document.fullscreenElement)await document.exitFullscreen();
    else await document.documentElement.requestFullscreen();
   }catch(e){message('浏览器未允许全屏，可使用适应画布');}
  });
  let outline=null;
  addTool('缩略图',()=>{
   let nav=$id('ew-minimap');
   if(nav){nav.hidden=!nav.hidden;return;}
   nav=document.createElement('div');nav.id='ew-minimap';
   const header=document.createElement('header');header.textContent='画布导航';
   const close=document.createElement('button');close.type='button';close.textContent='关闭';close.onclick=()=>{nav.hidden=true;};
   header.append(close);
   const canvas=document.createElement('div');canvas.className='ew-minimap-canvas';
   nav.append(header,canvas);document.querySelector('.main-container').append(nav);
   if(typeof mxOutline==='function')outline=new mxOutline(graph,canvas);
   else canvas.textContent='当前画布库不支持缩略图';
  });

  function insert(shape,label,props,x,y){const cell=graph.insertVertex(graph.getDefaultParent(),null,label,x,y,64,64,shape);cell.data=new JsonProperty(Object.assign({shape},props||{}));return cell;}
  function edge(a,b){const c=graph.insertEdge(graph.getDefaultParent(),null,'',a,b);c.data=new JsonProperty({condition:''});return c;}
  function connectNew(source,shape,label,props){const geo=model.getGeometry(source);const c=insert(shape,label,props,geo.x+190,geo.y);edge(source,c);return c;}
  function recommend(){
   const selected=graph.getSelectionCell();if(!selected||!selected.isVertex()){message('先选中一个节点');return;}
   const box=document.createElement('div');box.className='ew-validation';
   for(const [shape,title,props] of [['variable','提取或定义变量',{}],['transform','清洗列表',{'transform-operations':'trim\nfilterNotBlank\ndistinct'}],['output','输出数据',{'output-name':['字段名'],'output-value':['${变量名}']}],['request','继续抓取页面',{method:'GET',url:''}]]){
    const b=document.createElement('button');b.textContent=title;b.type='button';b.onclick=()=>{model.beginUpdate();try{graph.setSelectionCell(connectNew(selected,shape,title,props));}finally{model.endUpdate();}layui.layer.closeAll('page');};box.append(b);
   }
   panel({type:1,title:'添加并连接下一节点',area:['320px','auto']},box);
  }
  addTool('推荐下一步',recommend);
  const connect=graph.connectionHandler.connect;
  graph.connectionHandler.connect=function(source,target,event,dropTarget){
   if(source&&!target){graph.setSelectionCell(source);recommend();return;}
   return connect.apply(this,arguments);
  };
  addTool('常用组合',()=>{
   const box=document.createElement('div');box.className='ew-validation';
   const combos=[['列表采集','request','网页请求',{url:'',method:'GET'},'variable','提取列表',{'variable-name':['items'],'variable-value':["${extract.selectors(resp.html,'.item','text')}"]},'output','输出列表',{'loopVariableName':'i','loopCount':'${list.length(items)}','output-name':['内容'],'output-value':['${items[i]}']}],
    ['清洗并输出','transform','清洗列表',{'transform-source':'${items}','transform-target':'cleanItems','transform-operations':'trim\nfilterNotBlank\ndistinct'},'output','输出列表',{'loopVariableName':'i','loopCount':'${list.length(cleanItems)}','output-name':['内容'],'output-value':['${cleanItems[i]}']}],
    ['分页请求','variable','配置页数',{'variable-name':['pageCount'],'variable-value':['5']},'request','按页抓取',{url:'https://example.com/list?page=${page+1}',method:'GET',loopVariableName:'page',loopCount:'${pageCount}'},'output','输出页面',{'output-name':['页码','页面'],'output-value':['${page}','${resp.html}']}]];
   combos.forEach(combo=>{const b=document.createElement('button');b.type='button';b.textContent=combo[0];b.onclick=()=>{
    let source=graph.getSelectionCell();if(!source||!source.isVertex())source=graph.getChildVertices(graph.getDefaultParent()).find(c=>c.data&&c.data.get('shape')==='start');
    model.beginUpdate();try{for(let i=1;i<combo.length;i+=3){const geo=source?model.getGeometry(source):{x:-110,y:70};const c=insert(combo[i],combo[i+1],combo[i+2],geo.x+190,geo.y);if(source)edge(source,c);source=c;}}finally{model.endUpdate();}
    graph.setSelectionCell(source);layui.layer.closeAll('page');message('组合已插入，请替换 URL 和字段后检查配置');
   };box.append(b);});
   panel({type:1,title:'插入可编辑的节点组合',area:['350px','auto']},box);
  });
  const nodeEvents=new Map();
  document.addEventListener('gf-editor-node-event',event=>{
   const detail=event.detail||{},m=detail.message||{};if(!m.nodeId)return;
   nodeEvents.set(String(m.nodeId),{name:m.nodeName||m.shape||m.nodeId,status:{nodeStart:'执行中',nodeEnd:'已完成',nodeError:'失败'}[detail.eventType]||detail.eventType,time:new Date().toLocaleTimeString(),variables:m.variables||{}});
  });
  addTool('节点运行详情',()=>{
   const box=document.createElement('div');box.className='ew-validation';
   if(!nodeEvents.size){const p=document.createElement('p');p.textContent='尚无节点事件。使用测试运行后可查看各节点状态及最近变量。';box.append(p);}
   for(const [id,item] of nodeEvents){const button=document.createElement('button');button.textContent=item.name+' · '+item.status+' · '+item.time;button.onclick=()=>{const c=model.getCell(id);if(c){graph.setSelectionCell(c);graph.scrollCellToVisible(c);}};const pre=document.createElement('pre');pre.textContent=JSON.stringify(item.variables,null,2).slice(0,10000);box.append(button,pre);}
   panel({type:1,title:'最近测试的节点执行情况',area:[Math.min(750,innerWidth-24)+'px','70vh']},box);
  });
  let sourceHTML='',sampleDoc=null,iframeToken='',pickerFields=[];
  const picker=document.createElement('dialog');picker.id='ew-picker';picker.className='ew-picker';
  picker.innerHTML=[
   "<header><h2>可视化选字段</h2><button type=\"button\" id=\"ew-close\">关闭</button></header>",
   "<p>加载公开页面样本、粘贴 HTML，或使用节点调试样本。预览完全隔离，不执行原网页脚本或加载远程资源。</p><div class=\"ew-picker-grid\"><section><label>采集 URL（新建请求时填写）<input id=\"ew-source-url\" placeholder=\"https://example.com/list\"></label>",
   "<label>页面 HTML<textarea id=\"ew-html\" rows=\"5\" maxlength=\"800000\" placeholder=\"粘贴页面 HTML\"></textarea></label>",
   "<div class=\"ew-actions\"><button type=\"button\" id=\"ew-load-url\">加载公开网页样本</button><button type=\"button\" id=\"ew-preview\">生成安全预览</button><button type=\"button\" id=\"ew-use-debug\">使用节点调试样本</button><button type=\"button\" id=\"ew-detect-list\">识别重复列表</button></div><iframe id=\"ew-frame\" sandbox=\"allow-scripts\" referrerpolicy=\"no-referrer\" title=\"隔离的元素选择预览\"></iframe></section>",
   "<section><label>行容器 CSS（留空沿用独立字段模式）<input id=\"ew-row-selector\" placeholder=\"例如 article.item\"></label><label>最多提取行数（0 不限）<input id=\"ew-row-limit\" type=\"number\" min=\"0\" value=\"0\"></label><label>字段名称<input id=\"ew-field\" placeholder=\"例如 标题\"></label>",
   "<label>选择器类型<select id=\"ew-selector-kind\"><option value=\"css\">CSS</option><option value=\"xpath\">XPath</option></select></label>",
   "<label>选择器<input id=\"ew-selector\" placeholder=\"例如 .item h3 或 //article/h3\"></label>",
   "<label>提取类型<select id=\"ew-type\"><option value=\"text\">文本</option><option value=\"attr\">属性</option><option value=\"outerhtml\">外部 HTML</option></select></label>",
   "<label>属性名<input id=\"ew-attr\" value=\"href\"></label>",
   "<button type=\"button\" id=\"ew-add-field\">添加字段并预览</button><div id=\"ew-list-choices\"></div><div id=\"ew-fields\"></div><p id=\"ew-pick-note\" role=\"status\"></p><button type=\"button\" id=\"ew-create\">生成提取与输出节点</button></section>",
   "</div>"
  ].join('');
  document.body.append(picker);
  $id('ew-close').onclick=()=>picker.close();
  window.gfResetPickerFields=()=>{
   pickerFields=[];sampleDoc=null;sourceHTML='';iframeToken='';
   $id('ew-frame').srcdoc='';$id('ew-list-choices').replaceChildren();
   $id('ew-row-selector').value='';$id('ew-row-limit').value='0';
   $id('ew-field').value='';$id('ew-selector').value='';$id('ew-pick-note').textContent='';updateFields();
  };
  const fieldValue=(node,type,attr)=>!node?'':String(node.nodeType!==1?node.nodeValue||'':type==='attr'?node.getAttribute(attr)||'':type==='outerhtml'?node.outerHTML:node.textContent.trim());
  function rowMatch(container,selector){return selector===':scope'?container:container.querySelector(selector);}
  function relativeSelector(selector){
   const rowSelector=$id('ew-row-selector').value.trim();
   if(!sampleDoc||!rowSelector)return selector;
   const picked=sampleDoc.querySelector(selector),container=picked?.closest(rowSelector);
   if(!container)return selector;
   if(picked===container)return ':scope';
   const parts=[];let node=picked;
   while(node&&node!==container){parts.unshift(node.localName+(node.classList.length?'.'+Array.from(node.classList).slice(0,2).map(c=>CSS.escape(c)).join('.'):''));node=node.parentElement;}
   return parts.join(' > ');
  }

  function preview(){
   sourceHTML=$id('ew-html').value;if(!sourceHTML.trim()){message('请先粘贴 HTML 或使用调试样本');return;}
   sampleDoc=new DOMParser().parseFromString(sourceHTML,'text/html');
   const safe=new DOMParser().parseFromString(sourceHTML,'text/html');
   safe.querySelectorAll('script,iframe,object,embed,form,base,meta,link,frame,frameset,applet,svg,math,template,style,audio,video,source,track,input,select,textarea,button').forEach(e=>e.remove());
   safe.querySelectorAll('*').forEach(el=>Array.from(el.attributes).forEach(a=>{if(!['id','class','title','alt','colspan','rowspan'].includes(a.name))el.removeAttribute(a.name);}));
   iframeToken=crypto.getRandomValues(new Uint32Array(4)).join('-');
   const script='('+selectorFrameScript.toString()+')('+JSON.stringify(iframeToken)+');';
   $id('ew-frame').srcdoc='<!doctype html><meta http-equiv="Content-Security-Policy" content="default-src \'none\'; script-src \'nonce-'+iframeToken+'\'; style-src \'unsafe-inline\'; img-src \'none\'; connect-src \'none\'; form-action \'none\'; base-uri \'none\'"><style>body{background:#0b1921;color:#c7dfe8;font:14px/1.7 sans-serif;padding:15px}*{cursor:crosshair}*:hover{outline:1px solid #51e5dc}[data-ew-selected]{outline:2px solid #51e5dc}</style>'+safe.body.innerHTML+'<script nonce="'+iframeToken+'">'+script+'</script>';
   $id('ew-pick-note').textContent='点击预览中的内容，自动生成选择器';
  }
  addEventListener('message',e=>{if(e.source!==$id('ew-frame').contentWindow||!e.data||e.data.kind!=='gfPick'||e.data.token!==iframeToken)return;let selector=String(($id('ew-selector-kind').value==='xpath'?e.data.xpath:e.data.selector)||'').slice(0,1500);try{if($id('ew-selector-kind').value==='css')selector=relativeSelector(selector);}catch(error){}$id('ew-selector').value=selector;});
  $id('ew-detect-list').onclick=()=>{
   if(!sampleDoc){preview();if(!sampleDoc)return;}
   const candidates=new Map();
   Array.from(sampleDoc.querySelectorAll('article,li,tr,[class]')).slice(0,5000).forEach(node=>{
    const siblings=Array.from(node.parentElement?.children||[]).filter(n=>n.tagName===node.tagName&&n.className===node.className);
    if(siblings.length<2)return;
    const selector=node.localName+(node.classList.length?'.'+Array.from(node.classList).slice(0,2).map(c=>CSS.escape(c)).join('.'):'');
    if(!candidates.has(selector))candidates.set(selector,sampleDoc.querySelectorAll(selector).length);
   });
   const choices=$id('ew-list-choices');choices.replaceChildren();
   if(!candidates.size){$id('ew-pick-note').textContent='样本中没有发现明显的重复列表，请直接点选或填写选择器。';return;}
   Array.from(candidates).sort((a,b)=>b[1]-a[1]).slice(0,8).forEach(([selector,count])=>{
    const button=document.createElement('button');button.type='button';button.textContent=selector+' · '+count+' 项';
    button.onclick=()=>{if(pickerFields.length){pickerFields=[];updateFields();}$id('ew-row-selector').value=selector;$id('ew-selector-kind').value='css';$id('ew-selector').value=':scope';$id('ew-type').value='text';if(!$id('ew-field').value)$id('ew-field').value='列表内容';};choices.append(button);
   });
   $id('ew-pick-note').textContent='选择行容器候选，再点选容器内的字段。每个容器独立提取，缺失字段留空。';
  };
  $id('ew-preview').onclick=preview;
  let pageRequest=null;
  $id('ew-load-url').onclick=async()=>{
   const url=$id('ew-source-url').value.trim();
   if(!/^https?:\/\//i.test(url)){message('请填写 HTTP 或 HTTPS 公网 URL');return;}
   try{if(new URL(url).username||new URL(url).password){message('页面预览不接受带账号密码的 URL');return;}}catch(e){message('URL 格式不正确');return;}
   if(pageRequest)pageRequest.abort();
   const request=new AbortController();pageRequest=request;const button=$id('ew-load-url');button.disabled=true;
   $id('ew-pick-note').textContent='正在读取公开页面样本，不携带用户凭据…';
   try{
    const response=await fetch('/crawler/selector/test',{method:'POST',headers:{'Content-Type':'application/json'},signal:request.signal,body:JSON.stringify({url,selector:'body',type:'css',limit:1})});
    const bean=await response.json();
    if(pageRequest!==request||!picker.open)return;
    if(!response.ok||bean.code!==1)throw Error(bean.message||'页面加载失败');
    const sample=bean.data||{};
    if(sample.status&&sample.status>=400)throw Error('目标网站返回 HTTP '+sample.status);
    const fragment=String(sample.highlightHtml||sample.items?.[0]?.html||'').slice(0,60000);
    if(!fragment)throw Error('没有可预览的页面内容');
    const doc=new DOMParser().parseFromString(fragment,'text/html');
    const wrapper=doc.querySelector('.gf-hl');
    $id('ew-html').value=wrapper?wrapper.innerHTML:fragment;
    window.gfSetPickerSample?.('static',url);
    preview();
    $id('ew-pick-note').textContent='已加载服务端清理的静态样本。样本有长度限制，匹配数仅供预览，请通过试跑核对整页结果。';
   }catch(e){if(e.name!=='AbortError')$id('ew-pick-note').textContent='加载失败。'+e.message;}
   finally{if(pageRequest===request){button.disabled=false;pageRequest=null;}}
  };
  picker.addEventListener('close',()=>{if(pageRequest){pageRequest.abort();pageRequest=null;}$id('ew-load-url').disabled=false;});
  $id('ew-use-debug').onclick=()=>{if(!window.gfEditorSampleHTML){message('请先调试请求节点，或粘贴 HTML');return;}$id('ew-html').value=window.gfEditorSampleHTML;window.gfSetPickerSample?.('manual','');preview();};
  function updateFields(){
   $id('ew-fields').replaceChildren();pickerFields.forEach((f,i)=>{const row=document.createElement('div');row.className='ew-field-preview';const text=document.createElement('p');text.textContent=f.name+' · '+f.count+' 个匹配 · '+f.sample.join(' / ');const del=document.createElement('button');del.type='button';del.textContent='移除';del.onclick=()=>{pickerFields.splice(i,1);updateFields();};row.append(text,del);$id('ew-fields').append(row);});
  }
  $id('ew-add-field').onclick=()=>{
   if(!sampleDoc){preview();if(!sampleDoc)return;}
   const name=$id('ew-field').value.trim(),type=$id('ew-type').value,attr=$id('ew-attr').value.trim(),kind=$id('ew-selector-kind').value,rowSelector=$id('ew-row-selector').value.trim();
   let selector=$id('ew-selector').value.trim();
   if(!name||!selector){message('请填写字段名称和选择器');return;}
   if(pickerFields.some(f=>f.name===name)){message('字段名称不能重复');return;}
   if(type==='attr'&&!/^[\w:-]+$/.test(attr)){message('请输入有效属性名');return;}
   if(rowSelector&&kind!=='css'){message('容器级提取请使用相对 CSS 选择器');return;}
   let nodes;
   try{
    if(rowSelector){
     selector=relativeSelector(selector);$id('ew-selector').value=selector;
     const containers=Array.from(sampleDoc.querySelectorAll(rowSelector));
     if(!containers.length){message('行容器没有匹配内容');return;}
     nodes=containers.map(container=>rowMatch(container,selector));
    }else if(kind==='xpath'){
     if(type==='outerhtml'){message('XPath 请使用文本或属性提取');return;}
     const result=sampleDoc.evaluate(selector,sampleDoc,null,XPathResult.ORDERED_NODE_SNAPSHOT_TYPE,null);
     nodes=Array.from({length:result.snapshotLength},(_,i)=>result.snapshotItem(i));
    }else nodes=Array.from(sampleDoc.querySelectorAll(selector));
   }catch(e){message('选择器格式错误，请核对 CSS 或 XPath 类型');return;}
   if(!nodes.length||!nodes.some(Boolean)){message('选择器没有匹配内容，请先调整');return;}
   pickerFields.push({name,selector,type,attr,kind,rowSelector,count:nodes.length,sample:nodes.slice(0,3).map(n=>fieldValue(n,type,attr).slice(0,150))});updateFields();
   $id('ew-pick-note').textContent=rowSelector?'已预览 '+nodes.length+' 行，每行缺失字段保留为空。':'已预览 '+nodes.length+' 个匹配。请为每个字段选择相同列表层级。';
  };
  $id('ew-create').onclick=()=>{
   if(!pickerFields.length){message('至少添加一个字段');return;}
   const rowSelector=$id('ew-row-selector').value.trim(),rowLimit=$id('ew-row-limit').value.trim()||'0',sample=window.gfPickerSource?.()||{};
   if(!/^\d+$/.test(rowLimit)||Number(rowLimit)>2147483647){message('行数限制必须是非负整数');return;}
   if(pickerFields.some(f=>(f.rowSelector||'')!==rowSelector)){message('行容器已更改，请重新添加字段并预览');return;}
   if(!rowSelector&&new Set(pickerFields.map(f=>f.count)).size!==1){message('字段匹配数量不一致，请调整为相同列表层级，避免数据错位');return;}
   const selected=graph.getSelectionCell();let source=selected&&selected.isVertex()?selected:graph.getChildVertices(graph.getDefaultParent()).find(c=>c.data&&c.data.get('shape')==='start');
   const sourceShape=source?.data?.get('shape');
   const reusableSource=sample.dynamic
    ?sourceShape==='render'&&source.data.get('render-url')===sample.url&&source.data.get('render-driver')==='playwright'
      &&source.data.get('render-require-js')==='1'&&(source.data.get('render-wait-selector')||'')===(sample.waitFor||'')
    :sample.mode==='static'
      ?sourceShape==='request'&&source.data.get('url')===sample.url
      :['request','render','jsonApi'].includes(sourceShape);
   if(!reusableSource){
    const url=sample.dynamic?String(sample.url||''):$id('ew-source-url').value.trim();
    if(!/^https?:\/\//i.test(url)){message('请填写采集 URL，或先选中画布中的请求节点');return;}
   }
   const prefix='picked_'+Date.now().toString(36)+'_',names=pickerFields.map((f,i)=>prefix+i);
   const quote=s=>String(s).replace(/\\/g,'\\\\').replace(/'/g,"\\'").replace(/\r?\n/g,' ');
   const expressions=pickerFields.map(f=>{
    if(f.kind==='xpath'){
     let expression=f.selector;
     if(!/\/(?:text\(\)|@[\w:-]+)\s*$/.test(expression))expression+=f.type==='attr'?'/@'+f.attr:'/text()';
     return "${extract.xpaths(resp.html,'"+quote(expression)+"')}";
    }
    return "${extract.selectors(resp.html,'"+quote(f.selector)+"','"+f.type+"'"+(f.type==='attr'?",'"+quote(f.attr)+"'":'')+")}";
   });
   model.beginUpdate();try{
    if(sample.dynamic&&!reusableSource){
     const geo=source?model.getGeometry(source):{x:-120,y:80};
     const render=insert('render','渲染动态页面',{'render-url':sample.url,'render-driver':'playwright','render-wait-selector':sample.waitFor||'','render-wait-timeout':'12000','render-settle':'600','render-require-js':'1'},geo.x+190,geo.y);
     if(source)edge(source,render);source=render;
    }else if(!reusableSource){const geo=source?model.getGeometry(source):{x:-120,y:80};const request=insert('request','抓取目标页面',{url:$id('ew-source-url').value.trim(),method:'GET',timeout:'30000','tls-validate':'1','follow-redirect':'1'},geo.x+190,geo.y);if(source)edge(source,request);source=request;}
    const geo=model.getGeometry(source);
    const target=prefix+'rows';
    let extraction;
    if(rowSelector){
     extraction=insert('rowExtract','按容器提取字段',{'row-source':'${resp.html}','row-selector':rowSelector,'row-fields':JSON.stringify(pickerFields.map(({name,selector,type,attr})=>({name,selector,type,...(type==='attr'?{attr}: {})}))),'row-target':target,'row-limit':rowLimit},geo.x+190,geo.y);
    }else{
     const keys=pickerFields.map(f=>"'"+quote(f.name)+"'").join(',');
     const rows="${list.rows(["+keys+"],["+names.join(',')+"],"+Number(rowLimit)+")}";
     extraction=insert('variable','提取页面字段',{'variable-name':[...names,target],'variable-value':[...expressions,rows]},geo.x+190,geo.y);
    }
    const outputData={loopVariableName:'i',loopCount:'${list.length('+target+')}', 'output-name':pickerFields.map(f=>f.name),'output-value':pickerFields.map(f=>"${"+target+"[i]['"+quote(f.name)+"']}")};
    const outputs=insert('output','输出采集明细',outputData,geo.x+380,geo.y);
    if(source)edge(source,extraction);edge(extraction,outputs);graph.setSelectionCell(outputs);
   }finally{model.endUpdate();}
   picker.close();message('已连接请求、提取和输出节点，请检查 URL 后试跑');
  };
  addTool('可视化选字段',()=>{const c=graph.getSelectionCell();if(c&&c.data)$id('ew-source-url').value=c.data.get('url')||c.data.get('render-url')||$id('ew-source-url').value;picker.showModal();});
  // 工具栏可滚动，但常用动作和完整操作列表始终有可见入口。
  const toolbar=document.querySelector('.toolbar-container');
  const list=toolbar.querySelector('ul');
  const tools=[...list.querySelectorAll('button.ew-tool')];
  const first=list.querySelector('.btn-debug-node');
  for(const title of ['可视化选字段','检查配置','自动布局']){
   const action=tools.find(btn=>btn.textContent===title);
   if(action && first)list.insertBefore(action,first);
  }
  const trigger=document.createElement('button');
  trigger.type='button';
  trigger.className='ew-tool ew-more';
  trigger.textContent='全部工具';
  trigger.setAttribute('aria-haspopup','dialog');
  const menu=document.createElement('dialog');
  menu.className='ew-menu';
  menu.setAttribute('aria-label','编排工具');
  menu.innerHTML='<header><strong>编排工具</strong><button type="button">关闭</button></header><div></div>';
  menu.querySelector('header button').onclick=()=>menu.close();
  const grid=menu.querySelector('div');
  trigger.onclick=()=>{
   grid.replaceChildren();
   for(const action of list.querySelectorAll('li:not(.gf-tool-sep),button.ew-tool')){
    if(!action.textContent.trim()||getComputedStyle(action).display==='none')continue;
    const button=document.createElement('button');
    button.type='button';
    button.textContent=action.textContent.trim();
    button.disabled=action.disabled||action.getAttribute('aria-disabled')==='true';
    button.onclick=()=>{menu.close();action.click();};
    grid.append(button);
   }
   menu.showModal();
  };
  toolbar.append(trigger);
  document.body.append(menu);
  window.gfEditorWorkbench={isDirty,validate,showValidation,save,layout,markChanged:changed,setExternalSaving:function(on){externalSaving=!!on;if(on)saveError=false;},markExternalSaveError:function(text){saveError=true;state.textContent=text;},acceptSaved:function(xml,previousId){try{sessionStorage.removeItem("gf-editor-draft:"+scope+":"+(previousId||currentId()));sessionStorage.removeItem(draftKey());}catch(e){}baseline=xml;saveError=false;state.textContent=getXML()===xml?"已保存":"有未保存修改";}};
  function validXML(xml){if(typeof xml!=='string'||xml.length>800000)throw Error('流程大小不符合限制');const d=new DOMParser().parseFromString(xml,'text/xml');if(d.querySelector('parsererror')||d.documentElement.tagName!=='mxGraphModel'||!d.querySelector('root > mxCell[id="0"]'))throw Error('无效流程 XML');return xml;}
  let imported=false;
  const token=new URLSearchParams(location.search).get('draft');
  if(token&&/^[a-zA-Z0-9_-]{1,100}$/.test(token)){
   try{const key='gf-import-'+token,raw=sessionStorage.getItem(key);if(raw){const p=JSON.parse(raw);validXML(p.xml);
    if(p.owner&&p.owner!==scope){sessionStorage.removeItem(key);throw Error('草稿不属于当前账号');}
    if(p.sourceId&&String(p.sourceId)!==String(currentId()))throw Error('恢复草稿的流程编号不匹配');
    if(p.baseXml)validXML(p.baseXml);
    window.gfEditorImport={baseXml:typeof p.baseXml==='string'?p.baseXml:null,sourceId:p.sourceId||null};
    editor.setXML(p.xml);rootData().set('flowName',String(p.name||rootData().get('flowName')||'导入草稿'));graph.clearSelection();editor.onSelectedCell();sessionStorage.removeItem(key);imported=true;state.textContent='已加载草稿，请检查后保存';}}
   catch(e){window.gfEditorImport=null;editor.setXML(baseline);graph.clearSelection();editor.onSelectedCell();message('草稿加载失败，原内容保留');}
  }
  const storage=draftKey();let draft;
  try{draft=JSON.parse(sessionStorage.getItem(storage)||'null');}catch(e){}
  initialized=true;
  if(imported){saveDraft();}
  else if(draft&&draft.xml&&draft.xml!==baseline){
   const banner=document.createElement('div');banner.className='ew-draft-banner';banner.innerHTML='<span>检测到当前浏览器会话中的未保存草稿</span><button type="button">恢复草稿</button><button type="button">丢弃草稿</button>';
   banner.querySelectorAll('button')[0].onclick=()=>{const original=getXML();try{validXML(draft.xml);editor.setXML(draft.xml);graph.clearSelection();editor.onSelectedCell();state.textContent='草稿已恢复，请保存';banner.remove();changed();}catch(e){editor.setXML(original);graph.clearSelection();editor.onSelectedCell();message('草稿无法解析，当前流程未修改');}};
   banner.querySelectorAll('button')[1].onclick=()=>{sessionStorage.removeItem(storage);banner.remove();};document.body.append(banner);
  }
  setTimeout(()=>{if(!imported&&!isDirty())baseline=getXML();},150);
 }
 async function init(){
  // 同一浏览器会话可能切换账号；身份不可用时不恢复其他会话的草稿。
  let scope=crypto.getRandomValues(new Uint32Array(3)).join('-');
  try{
   const response=await fetch('/auth/me',{signal:AbortSignal.timeout(3000)});
   const user=await response.json();
   if(response.ok && (user.username || user.authEnabled===false)){
    scope=JSON.stringify([user.tenantId||'default', user.username||'local']);
   }
  }catch(e){ /* 离线时草稿限制在本页实例 */ }
  try{
   if(!window.editor?.graph)throw new Error('编辑器尚未初始化');
   boot(scope);
  }finally{
   if(shell){shell.inert=false;shell.removeAttribute('aria-busy');}
  }
 }
 // 初始化期间不能将用户首次输入误认成已保存的基线。
 const shell=document.querySelector('.main-container');
 if(shell){shell.inert=true;shell.setAttribute('aria-busy','true');}
 if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',()=>setTimeout(init,100));else setTimeout(init,100);
})();

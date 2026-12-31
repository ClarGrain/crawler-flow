/* Server-scoped collaboration and additional non-destructive canvas tools. */
(function(){
 'use strict';
 function parse(xml){
  const doc=new DOMParser().parseFromString(xml,'application/xml');
  if(doc.querySelector('parsererror')||doc.documentElement.tagName!=='mxGraphModel')throw Error('无效流程 XML');
  return doc;
 }
 function stable(value){
  if(Array.isArray(value))return value.map(stable);
  if(value&&typeof value==='object')return Object.fromEntries(Object.keys(value).sort().map(k=>[k,stable(value[k])]));
  return value;
 }
 function canonical(node){
  if(node.nodeType===3)return node.textContent.trim();
  if(node.nodeType!==1)return '';
  const attributes=[...node.attributes].map(a=>[a.name,a.value]).sort((a,b)=>a[0].localeCompare(b[0]));
  let text=null;
  if(node.tagName==='JsonProperty'){
   const properties=JSON.parse(node.textContent);
   // Editor forms materialize empty optional values. Treat these like missing keys for version comparison.
   for(const key of Object.keys(properties))if(properties[key]==null||properties[key]===''||(Array.isArray(properties[key])&&!properties[key].length))delete properties[key];
   text=JSON.stringify(stable(properties));
  }
  return JSON.stringify([node.tagName,attributes,text??[...node.childNodes].map(canonical).filter(Boolean)]);
 }
 function signatures(xml){
  return new Map([...parse(xml).querySelectorAll('root > mxCell')].map(cell=>[cell.getAttribute('id'),canonical(cell)]));
 }
 function merge(base,local,remote,choices={}){
  const sa=signatures(base),sb=signatures(local),sc=signatures(remote);
  const raw=xml=>new Map([...parse(xml).querySelectorAll('root > mxCell')].map(c=>[c.getAttribute('id'),c.outerHTML]));
  const a=raw(base),b=raw(local),c=raw(remote);
  const doc=parse(remote),root=doc.querySelector('root'),conflicts=[];
  root.replaceChildren();
  for(const id of new Set([...a.keys(),...b.keys(),...c.keys()])){
   let value;
   if(sb.get(id)===sa.get(id))value=c.get(id);
   else if(sc.get(id)===sa.get(id)||sb.get(id)===sc.get(id))value=b.get(id);
   else{
    conflicts.push(id);
    if(!choices[id])continue;
    value=choices[id]==='local'?b.get(id):c.get(id);
   }
   if(value)root.append(doc.importNode(parse('<mxGraphModel><root>'+value+'</root></mxGraphModel>').querySelector('mxCell'),true));
  }
  return {xml:new XMLSerializer().serializeToString(doc),conflicts};
 }
 window.gfEditorMerge=merge;
 function boot(){
  if(!window.gfEditorWorkbench||!window.editor){setTimeout(boot,150);return;}
  const graph=editor.graph,model=graph.getModel(),baseLocal=window.gfEditorImport?.baseXml||editor.getXML();
  let baseXml=baseLocal,revision=null,ready=false,busy=false,sessionOwner=null,draftRequest=0;
  const state=document.getElementById('gf-editor-save-state');
  const id=()=>new URLSearchParams(location.search).get('id')||window.flowId||'new';
  async function api(path,body,signal){
   const r=await fetch('/crawler/editor/'+path,body?{signal,method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}:{});
   const j=await r.json();
   if(!r.ok||j.code!==1)throw Error(j.message||'请求失败');
   return j.data;
  }
  const msg=text=>layui.layer.msg(text);
  function tool(label,action){
   const button=document.createElement('button');button.type='button';button.className='ew-tool';button.textContent=label;button.onclick=action;
   document.querySelector('.toolbar-container ul').append(button);return button;
  }
  function modal(title){
   const dialog=document.createElement('dialog');dialog.className='ec-dialog';
   const h=document.createElement('h2');h.textContent=title;
   const body=document.createElement('div'),foot=document.createElement('footer'),cancel=document.createElement('button');
   cancel.type='button';cancel.textContent='关闭';cancel.onclick=()=>dialog.close();
   foot.append(cancel);dialog.append(h,body,foot);document.body.append(dialog);dialog.onclose=()=>dialog.remove();
   return {dialog,body,foot};
  }
  function load(xml){
   editor.setXML(xml);graph.clearSelection();editor.onSelectedCell();gfEditorWorkbench.markChanged();
  }
  async function chooseMerge(remote){
   const local=editor.getXML(),result=merge(baseXml,local,remote.xml);
   if(!result.conflicts.length){
    if(await cfConfirm('检测到另一端的修改，已能自动合并互不重叠的节点。将合并结果载入草稿？')){
     load(result.xml);baseXml=remote.xml;revision=remote.revision;return true;
    }
    return false;
   }
   const box=modal('保存冲突 · 选择保留的节点版本');
   const note=document.createElement('p');note.textContent='远端不会被直接覆盖。每个冲突节点都需选择版本，载入合并草稿后再次保存。';box.body.append(note);
   const choices={};
   for(const nodeId of result.conflicts){
    const label=document.createElement('label'),select=document.createElement('select');
    select.append(new Option('请选择',''),new Option('保留本地节点','local'),new Option('保留远端节点','remote'));
    select.onchange=()=>choices[nodeId]=select.value;label.append('节点 '+nodeId,select);box.body.append(label);
   }
   const apply=document.createElement('button');apply.textContent='合并到草稿';
   apply.onclick=()=>{
    if(result.conflicts.some(key=>!choices[key]))return msg('请逐一选择所有冲突节点');
    load(merge(baseXml,local,remote.xml,choices).xml);baseXml=remote.xml;revision=remote.revision;box.dialog.close();
   };
   box.foot.append(apply);box.dialog.showModal();return false;
  }
  async function checkIdentity(){
   const response=await fetch('/auth/me',{signal:AbortSignal.timeout(4000)});
   const user=await response.json();
   if(!response.ok||(!user.username&&user.authEnabled!==false))throw Error('登录状态不可用，请刷新后再保存');
   const owner=JSON.stringify([user.tenantId||'default',user.username||'local']);
   if(sessionOwner&&owner!==sessionOwner)throw Error('账号或工作空间已经切换，请刷新后操作；本页修改仍保留');
   sessionOwner=owner;
  }
  async function initialize(){
   try{
    await checkIdentity();
    if(id()!=='new'){
     const remote=await api('revision?id='+encodeURIComponent(id()));
     // The loading request may race with a collaborator; keep the actual loaded graph as merge ancestor.
     baseXml=baseLocal;
     revision=remote.revision;
     if(JSON.stringify([...signatures(baseLocal)])!==JSON.stringify([...signatures(remote.xml)])){
      baseXml=baseLocal;revision=null;
     }else baseXml=remote.xml;
    }
    ready=true;
   }catch(e){ready=false;msg('协作版本读取失败，请重试保存');}
  }
  async function save(){
   if(busy)return false;
   busy=true;
   gfEditorWorkbench.setExternalSaving?.(true);
   state.textContent='保存中…';
   const saveButton=document.querySelector('.btn-save');
   saveButton?.setAttribute('aria-disabled','true');
   try{
    await checkIdentity();
    if(!ready)await initialize();
    if(!ready)throw Error('协作版本读取失败，修改已保留，请重试');
    if(id()!=='new'&&!revision){
     const remote=await api('revision?id='+encodeURIComponent(id()));
     await chooseMerge(remote);gfEditorWorkbench.markExternalSaveError('检测到保存冲突，原稿已保留');return false;
    }
    const previousId=id(),xml=editor.getXML(),name=model.getRoot().data?.get('flowName')||'未命名流程';
    const data=await api('save',{id:id()==='new'?null:id(),name,xml,revision});
    if(data.conflict){await chooseMerge(data);gfEditorWorkbench.markExternalSaveError('检测到保存冲突，原稿已保留');return false;}
    window.flowId=data.id;revision=data.revision;baseXml=xml;
    const url=new URL(location.href);url.searchParams.set('id',data.id);url.searchParams.delete('draft');history.replaceState(null,'',url);
    gfEditorWorkbench.acceptSaved?.(xml,previousId);state.textContent='已保存';msg('协作保存成功');
    return true;
   }catch(e){gfEditorWorkbench.markExternalSaveError('保存失败，修改已保留');msg(e.message);return false;}
   finally{busy=false;gfEditorWorkbench.setExternalSaving?.(false);saveButton?.removeAttribute('aria-disabled');}
  }
  window.Save=window.gfEditorSave=save;
  gfEditorWorkbench.save=save;
  function insertAfter(source,shape,title,props,x,y,condition){
   const geo=model.getGeometry(source);
   const cell=graph.insertVertex(graph.getDefaultParent(),null,title,geo.x+x,geo.y+y,64,64,shape);
   cell.data=new JsonProperty(Object.assign({shape},props));
   const edge=graph.insertEdge(graph.getDefaultParent(),null,'',source,cell);
   edge.data=new JsonProperty({condition:condition||''});
   return cell;
  }
  tool('生成判断分支',()=>{
   const source=graph.getSelectionCell();
   if(!source?.data||source.data.get('shape')!=='condition')return msg('请选中条件判断节点');
   const name=source.data.get('condition-target')||'conditionResult';
   model.beginUpdate();
   try{
    insertAfter(source,'variable','条件为真',{'variable-name':['branch'],'variable-value':['true']},190,-75,'$'+'{'+name+'}');
    insertAfter(source,'variable','条件为假',{'variable-name':['branch'],'variable-value':['false']},190,75,'$'+'{!'+name+'}');
   }finally{model.endUpdate();}
   msg('已按判断结果生成两条互斥分支，可在下游继续连接');
  });
  tool('生成分页循环',async()=>{
   const source=graph.getSelectionCell();
   if(!source?.data||source.data.get('shape')!=='pagination')return msg('请选中分页与遍历节点');
   const name=source.data.get('pages-target')||'pages';
   const url=await cfPrompt('列表 URL，使用 {page} 标记页码','https://example.com/list?page={page}');
   if(!url)return;
   if(!url.includes('{page}'))return msg('URL 需要包含 {page}');
   model.beginUpdate();
   try{
    const request=insertAfter(source,'request','按页请求',{url:url.replaceAll('{page}','$'+'{'+name+'[pageIndex]}'),method:'GET',loopVariableName:'pageIndex',loopCount:'$'+'{list.length('+name+')}'},190,0);
    graph.setSelectionCell(request);
   }finally{model.endUpdate();}
   msg('已生成循环请求，请检查分页范围和地址后试跑');
  });
  tool('同步草稿',async()=>{
   const draftId=id(),request=++draftRequest;
   try{
    await checkIdentity();
    const data=await api('draft?key='+encodeURIComponent(draftId));
    if(request!==draftRequest||draftId!==id())return;
    const box=modal('跨端草稿');
    const p=document.createElement('p');p.textContent=data.xml?'服务器已有当前账号的草稿，可恢复或手动覆盖。':'当前账号还没有服务器草稿。';box.body.append(p);
    if(data.xml){
     const restore=document.createElement('button');restore.textContent='恢复服务器草稿';
     restore.onclick=async()=>{
      if(draftId!==id())return msg('流程编号已变化，请重新打开同步草稿');
      if(!await gfEditorCanLeave())return;
      try{
       await checkIdentity();
       let remote;
       if(id()!=='new')remote=await api('revision?id='+encodeURIComponent(id()));
       if(draftId!==id())throw Error('流程编号已变化，请重新打开同步草稿');
       load(data.xml);box.dialog.close();
       if(remote&&data.revision!==remote.revision){
        baseXml=data.baseXml||'<mxGraphModel><root/></mxGraphModel>';revision=null;
        await chooseMerge(remote);
       }else if(remote){baseXml=data.baseXml||remote.xml;revision=remote.revision;}
      }catch(e){msg(e.message);}
     };box.foot.append(restore);
    }
    const upload=document.createElement('button');upload.textContent='上传本页草稿';
    upload.onclick=async()=>{
     if(draftId!==id())return msg('流程编号已变化，请重新打开同步草稿');
     if(data.xml&&!await cfConfirm('以当前草稿替换服务器草稿？'))return;
     upload.disabled=true;
     try{await checkIdentity();if(draftId!==id())throw Error('流程编号已变化，请重新读取');await api('draft',{key:draftId,xml:editor.getXML(),revision,baseXml,draftRevision:data.draftRevision||''});box.dialog.close();msg('草稿已保存到当前账号，可在其他设备恢复');}
     catch(e){msg(e.message);upload.disabled=false;}
    };box.foot.append(upload);box.dialog.showModal();
   }catch(e){msg(e.message);}
  });
  tool('纵向布局',()=>{
   gfEditorWorkbench.layout();
   const nodes=graph.getChildVertices(graph.getDefaultParent());model.beginUpdate();
   try{for(const cell of nodes){const geo=model.getGeometry(cell).clone();[geo.x,geo.y]=[geo.y,geo.x];model.setGeometry(cell,geo);}}
   finally{model.endUpdate();}
  });
  // Group metadata does not change model parentage, so execution graph semantics remain identical.
  const overlays=document.createElement('div');overlays.className='ec-groups';document.querySelector('.main-container').append(overlays);
  function groups(){return model.getRoot().data?.get('editor-groups')||[];}
  function drawGroups(){
   overlays.replaceChildren();
   for(const group of groups()){
    const cells=group.ids.map(key=>model.getCell(key)).filter(Boolean);
    if(!cells.length)continue;
    const box=document.createElement('div');box.className='ec-group';
    const label=document.createElement('button');label.textContent=(group.collapsed?'▸ ':'▾ ')+group.name;
    label.onclick=()=>{
     group.collapsed=!group.collapsed;
     model.beginUpdate();try{
      for(const cell of cells)model.setVisible(cell,!group.collapsed);
      model.getRoot().data.set('editor-groups',groups());model.execute(new mxValueChange(model,model.getRoot(),model.getRoot().value));
     }finally{model.endUpdate();}drawGroups();
    };
    const remove=document.createElement('button');remove.textContent='解除';
    remove.onclick=()=>{
     model.beginUpdate();try{cells.forEach(cell=>model.setVisible(cell,true));model.getRoot().data.set('editor-groups',groups().filter(g=>g!==group));}finally{model.endUpdate();}
     drawGroups();gfEditorWorkbench.markChanged();
    };
    box.append(label,remove);overlays.append(box);
   }
  }
  tool('折叠分组',async()=>{
   const cells=graph.getSelectionCells().filter(c=>c.isVertex());
   if(cells.length<2)return msg('请先框选至少两个节点');
   if(groups().some(g=>g.ids.some(id=>cells.some(c=>c.id===id))))return msg('节点已经属于分组，请先解除旧分组');
   const name=await cfPrompt('分组名称','节点组');if(!name?.trim())return;
   const list=groups();list.push({name:name.slice(0,40),ids:cells.map(c=>c.id),collapsed:false});
   model.getRoot().data.set('editor-groups',list);drawGroups();gfEditorWorkbench.markChanged();
  });
  const replay=executionId=>window.gfOpenExecutionReplay({graph,model,flowId:id(),executionId});
  tool('正式运行轨迹',()=>replay());
  const requestedExecution=new URLSearchParams(location.search).get('executionId');
  if(requestedExecution&&/^[A-Za-z0-9_-]{1,128}$/.test(requestedExecution)){
   if(id()==='new'){
    fetch('/crawler/executions/'+encodeURIComponent(requestedExecution)).then(r=>r.json()).then(async bean=>{
     if(bean.code!==1||!bean.data?.flowId)throw Error('此执行不关联已保存流程');
     if(!await gfEditorCanLeave())return;
     const url=new URL(location.href);url.searchParams.set('id',bean.data.flowId);location.replace(url);
    }).catch(e=>msg(e.message));
   }else replay(requestedExecution);
  }
  tool('连通检查',async()=>{
   const network=await cfConfirm('将向最多 5 个固定公网 URL 发送 HEAD 请求，不携带凭据。是否检查连通性？');
   try{
    const data=await api('preflight',{xml:editor.getXML(),network}),box=modal('连通检查结果');
    if(!data.checks.length&&!data.expressions?.length)box.body.textContent='当前流程没有固定请求地址，表达式语法检查通过';
    for(const issue of data.expressions||[]){
     const b=document.createElement('button');b.textContent='节点 '+issue.nodeId+' · '+issue.field+' · '+issue.message;
     b.onclick=()=>{const c=model.getCell(issue.nodeId);if(c){graph.setSelectionCell(c);graph.scrollCellToVisible(c);}};
     box.body.append(b);
    }
    data.checks.forEach(row=>{const p=document.createElement('p');p.textContent='节点 '+row.nodeId+' · '+row.status+(row.httpStatus?' · HTTP '+row.httpStatus:'')+(row.message?' · '+row.message:'');box.body.append(p);});
    box.dialog.showModal();
   }catch(e){msg(e.message);}
  });
  const nativeLoad=document.getElementById('ew-load-url');
  if(nativeLoad){
   const picker=document.getElementById('ew-picker'),urlInput=document.getElementById('ew-source-url');
   const html=document.getElementById('ew-html'),note=document.getElementById('ew-pick-note');
   const dynamic=document.createElement('button');dynamic.type='button';dynamic.textContent='JS 动态页面采样';nativeLoad.after(dynamic);
   const label=document.createElement('label'),wait=document.createElement('input'),status=document.createElement('p');
   label.textContent='动态页面等待条件（可选）';wait.id='ew-wait-for';wait.maxLength=256;wait.placeholder='CSS 选择器，例如 .product-list';
   label.append(wait);status.id='ew-sample-mode';status.setAttribute('role','status');
   urlInput.closest('label').after(label,status);

   let pending=null, sample={mode:'manual',url:'',waitFor:''};
   function stale(){
    return sample.mode!=='manual' && (sample.url!==urlInput.value.trim() ||
     (sample.mode==='dynamic' && sample.waitFor!==wait.value.trim()));
   }
   function describe(){
    status.textContent=stale()?'地址或等待条件已变化，请重新采样。':
     sample.mode==='dynamic'?'JS 动态样本 · 将生成浏览器渲染节点，保留等待条件。':
     sample.mode==='static'?'静态样本 · 使用 HTTP 请求。':'';
    status.hidden=!status.textContent;
   }
   window.gfPickerSource=()=>({...sample,dynamic:sample.mode==='dynamic'});
   window.gfSetPickerSample=(mode,url,waitFor='')=>{
    sample={mode,url,waitFor};window.gfResetPickerFields?.();describe();
   };
   function cancel(){
    if(!pending)return;
    pending.abort();pending=null;dynamic.disabled=nativeLoad.disabled=false;
    note.textContent='动态采样已取消。';
   }
   picker.addEventListener('close',cancel);
   [wait,urlInput].forEach(input=>input.addEventListener('input',()=>{cancel();describe();}));
   html.addEventListener('input',()=>{cancel();window.gfSetPickerSample('manual','');});
   document.getElementById('ew-use-debug').addEventListener('click',cancel,true);
   document.getElementById('ew-create').addEventListener('click',event=>{
    if(pending || nativeLoad.disabled || stale()){
     event.stopImmediatePropagation();describe();
     note.textContent=stale()?status.textContent:'请等待页面采样完成。';
    }
   },true);
   describe();
   dynamic.onclick=async()=>{
    if(nativeLoad.disabled)return;
    const url=urlInput.value.trim(),waitFor=wait.value.trim();
    try{
     const parsed=new URL(url);
     if(!/^https?:$/.test(parsed.protocol)||parsed.username||parsed.password)throw Error();
    }catch(e){note.textContent='请填写不含账号密码的 HTTP 或 HTTPS 公网 URL。';return;}
    if(!await cfConfirm('用服务器浏览器访问公开 URL 并执行该网页脚本？不携带个人凭据，采样结果仅静态预览。'))return;
    if(!picker.open||urlInput.value.trim()!==url||wait.value.trim()!==waitFor||nativeLoad.disabled)return;
    const request=new AbortController();pending=request;
    dynamic.disabled=nativeLoad.disabled=true;note.textContent='正在使用浏览器渲染公开页面…';
    try{
     const data=await api('render-preview',waitFor?{url,waitFor}:{url},request.signal);
     if(pending!==request||!picker.open)return;
     if(data.driver!=='playwright'||data.status>=400)throw Error('未成功渲染页面，请检查网址及浏览器驱动。');
     const fragment=String(data.highlightHtml||'').slice(0,60000);
     const template=document.createElement('template');template.innerHTML=fragment;
     const clean=template.content.querySelector('.gf-hl')?.innerHTML??fragment;
     if(!clean.trim())throw Error('页面内容为空，请检查等待条件。');
     html.value=clean;window.gfSetPickerSample('dynamic',url,waitFor);
     document.getElementById('ew-preview').click();
     if(data.truncated)note.textContent='预览样本已截断。生成后请试跑，核对完整页面结果。';
    }catch(e){if(pending===request)note.textContent='动态采样失败。'+e.message;}
    finally{if(pending===request){pending=null;dynamic.disabled=nativeLoad.disabled=false;}}
   };
  }
  initialize().then(drawGroups);
 }
 setTimeout(boot,250);
})();

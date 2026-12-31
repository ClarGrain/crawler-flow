/* 版本节点级对比。恢复只生成编辑草稿，须显式保存才更新正式流程。 */
(function(){
 'use strict';
 function text(tag,value){const e=document.createElement(tag);e.textContent=value;return e;}
 function parse(xml){const d=new DOMParser().parseFromString(xml,'text/xml');if(d.querySelector('parsererror'))throw Error('流程 XML 无法解析');return d;}
 function nodes(doc){return new Map(Array.from(doc.querySelectorAll('mxCell[vertex="1"]')).map(n=>[n.id,n]));}
 function props(node){let p={};try{p=JSON.parse(node.querySelector('JsonProperty')?.textContent||'{}');}catch(e){}return Object.assign({value:node.getAttribute('value'),style:node.getAttribute('style')},p);}
 function repr(v,key){if(/password|cookie|token|secret|authorization|credential|api.?key/i.test(key))return v?'••••（隐藏）':'—';return v==null?'—':typeof v==='string'?v:JSON.stringify(v);}
 let sequence=0;
 const original=window.diff;
 window.diff=function(v){
  if(original)original(v);
  const seq=++sequence, query=new URLSearchParams(location.search),id=query.get('id');
  let root=document.getElementById('ew-node-diff');
  if(!root){root=document.createElement('section');root.id='ew-node-diff';document.getElementById('diff-card').append(root);}root.replaceChildren(text('p','正在读取节点差异…'));
  Promise.all([fetch('/crawler/version?id='+encodeURIComponent(id)+'&version='+v).then(r=>{if(!r.ok)throw Error('版本读取失败');return r.json();}),fetch('/crawler/xml?id='+encodeURIComponent(id)).then(r=>{if(!r.ok)throw Error('当前流程读取失败');return r.text();})]).then(([old,currentXML])=>{
   if(seq!==sequence)return;
   const oldDoc=parse(old.xml),current=parse(currentXML),a=nodes(oldDoc),b=nodes(current);
   root.replaceChildren(text('h3','节点和配置差异'));
   root.append(text('p','绿色为新增，红色为删除，黄色为修改。恢复配置会先打开编辑草稿，检查后再保存。'));
   const grid=document.createElement('div');grid.className='ew-version-grid';root.append(grid);
   for(const [title,own,other,removed] of [['v'+v,a,b,true],['当前版本',b,a,false]]){
    const board=document.createElement('div');board.className='ew-version-board';board.append(text('h4',title));grid.append(board);
    [...own].slice(0,120).forEach(([key,node])=>{const peer=other.get(key),data=props(node);const status=!peer?(removed?'removed':'added'):JSON.stringify(data)!==JSON.stringify(props(peer))?'modified':'same';const box=text('div',node.getAttribute('value')||key);box.className='ew-version-node';box.dataset.change=status;box.append(text('small',(data.shape||data.style||'节点')+' · #'+key));
     const incoming=Array.from((removed?oldDoc:current).querySelectorAll('mxCell[edge="1"]')).filter(e=>e.getAttribute('target')===key).map(e=>e.getAttribute('source'));
     if(incoming.length)box.append(text('small','上游 '+incoming.join('、')));board.append(box);});
    if(own.size>120)board.append(text('p','仅展示前 120 个节点，完整定义保留在流程 XML 中。'));
   }
   let changed=0;
   for(const [key,oldNode] of a){const now=b.get(key);if(!now)continue;const ap=props(oldNode),bp=props(now),keys=[...new Set([...Object.keys(ap),...Object.keys(bp)])].filter(k=>JSON.stringify(ap[k])!==JSON.stringify(bp[k]));if(!keys.length)continue;changed++;
    root.append(text('h4',(now.getAttribute('value')||key)+' 的配置变化'));
    const table=document.createElement('table');table.className='ew-version-fields';const h=table.createTHead().insertRow();for(const k of ['字段','历史值','当前值'])h.append(text('th',k));
    for(const field of keys){const row=table.createTBody().insertRow();for(const val of [field,repr(ap[field],field),repr(bp[field],field)])row.append(text('td',String(val).slice(0,600)));}root.append(table);
    const button=text('button','在编辑器中恢复此节点配置');button.type='button';button.className='ew-version-restore';button.onclick=async()=>{
     if(!await cfConfirm('将历史节点配置载入编辑草稿，当前位置与连线保持不变。确认继续？'))return;
     const draft=parse(currentXML),target=nodes(draft).get(key);target.setAttribute('value',oldNode.getAttribute('value')||'');target.setAttribute('style',oldNode.getAttribute('style')||'');
     target.querySelectorAll('JsonProperty').forEach(p=>p.remove());const property=oldNode.querySelector('JsonProperty');if(property)target.append(draft.importNode(property,true));
     let currentName=query.get('name')||'';try{currentName=JSON.parse(current.querySelector('mxCell[id="0"] > JsonProperty')?.textContent||'{}').flowName||currentName;}catch(e){}
     let owner=null;try{const response=await fetch('/auth/me');const user=await response.json();if(response.ok&&(user.username||user.authEnabled===false))owner=JSON.stringify([user.tenantId||'default',user.username||'local']);}catch(e){}
     const token=crypto.getRandomValues(new Uint32Array(3)).join('-');
     sessionStorage.setItem('gf-import-'+token,JSON.stringify({xml:new XMLSerializer().serializeToString(draft),name:currentName,sourceId:id,baseXml:currentXML,owner}));
     location.href='editor.html?id='+encodeURIComponent(id)+'&draft='+token;
    };root.append(button);
   }
   if(!changed)root.append(text('p','现存节点的配置没有变化。'));
  }).catch(e=>{if(seq===sequence)root.replaceChildren(text('p','读取节点差异失败，请重试。'+e.message));});
 };
})();

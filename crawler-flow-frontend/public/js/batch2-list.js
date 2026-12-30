/* 第二批列表页注入：参数化运行 + 小样本试跑弹窗（独立文件，不改 crawlerList.html 内联逻辑） */
(function(){
  function esc(v){return String(v==null?'':v).replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c];});}
  /* 给每行操作区加「参数运行」按钮（表格重渲染后自动补） */
  function addButtons(){
    document.querySelectorAll('.btn-run').forEach(function(btn){
      if(btn.closest('.gf-flow-actions') || btn.parentNode.querySelector('.btn-param-run'))return;
      var b=document.createElement('a');
      b.className='layui-btn layui-btn-sm layui-btn-normal btn-param-run';
      b.textContent='参数运行'; b.setAttribute('data-id',btn.getAttribute('data-id'));
      btn.parentNode.insertBefore(b,btn.nextSibling);
    });
  }
  new MutationObserver(addButtons).observe(document.body,{childList:true,subtree:true});
  addButtons();

  document.addEventListener('click',function(e){
    var btn=e.target.closest?e.target.closest('.btn-param-run'):null;
    if(!btn)return;
    var id=btn.getAttribute('data-id');
    var layer=layui.layer;
    var idx=layer.open({type:1,title:'参数化运行 / 小样本试跑',area:[Math.min(560,window.innerWidth-24)+'px','auto'],content:
      '<div class="gf-param-dialog" style="padding:22px 24px;font-size:13px">'+
      '<div id="gf-pr-schema"></div>'+
      '<div id="gf-pr-history" style="margin-bottom:10px"></div>'+
      '<label style="font-weight:600">运行参数（每行 key=value，或粘贴 JSON 对象；覆盖同名流程变量）</label>'+
      '<textarea id="gf-pr-params" rows="5" style="width:100%;box-sizing:border-box;border:1px solid var(--gf-border);border-radius:8px;padding:8px;margin:6px 0 12px" placeholder="keyword=手机&#10;page=1"></textarea>'+
      '<div style="display:flex;gap:14px;align-items:center;flex-wrap:wrap">'+
      '<label>限量 limit <input id="gf-pr-limit" type="number" min="0" step="1" value="0" style="width:80px;border:1px solid var(--gf-border);border-radius:6px;padding:5px">（0=不限，循环与输出截断）</label>'+
      '<label><input id="gf-pr-trial" type="checkbox"> 小样本试跑（1–10 条，默认 10 条，同步看结果）</label></div>'+
      '<label style="font-weight:600;display:block;margin-top:12px">robots 提示（可选，填目标 URL 检查）</label>'+
      '<div style="display:flex;gap:8px;margin-top:6px"><input id="gf-pr-robots-url" placeholder="https://example.com/list" style="flex:1;min-width:0;border:1px solid var(--gf-border);border-radius:8px;padding:7px">'+
      '<button type="button" class="layui-btn layui-btn-primary layui-btn-sm" id="gf-pr-robots-btn">检查</button></div>'+
      '<div id="gf-pr-robots" style="color:var(--gf-muted);margin-top:6px"></div>'+
      '<div id="gf-pr-result" style="margin-top:12px"></div>'+
      '<div style="margin-top:16px;text-align:right"><button type="button" class="layui-btn layui-btn-primary" id="gf-pr-cancel">取消</button> '+
      '<button type="button" class="layui-btn layui-btn-normal" id="gf-pr-run">开始运行</button></div></div>'});
    function $(i){return document.getElementById(i);}
    /* 参数 schema 表单 */
    fetch('crawler/param-schema?id='+encodeURIComponent(id)).then(function(r){return r.json();}).then(function(resp){
      var schema=resp.data||[]; if(!schema.length)return;
      $('gf-pr-schema').innerHTML='<label style="font-weight:600">流程参数（schema）</label>'+schema.map(function(f){
        return '<div style="display:flex;gap:8px;align-items:center;margin:6px 0"><span style="width:130px;flex-shrink:0;overflow-wrap:anywhere">'+esc(f.name)+(f.required?' *':'')+
        (f.description?'<br><span style="color:var(--gf-muted);font-size:12px">'+esc(f.description)+'</span>':'')+'</span>'+
        '<input type="'+(f.sensitive?'password':'text')+'" class="gf-pr-schema-input" data-name="'+esc(f.name)+'" value="'+esc(f.sensitive||f.default==null?'':f.default)+'" placeholder="'+esc(f.type)+'" style="flex:1;min-width:0;border:1px solid var(--gf-border);border-radius:8px;padding:7px"></div>';
      }).join('');
    }).catch(function(){});
    /* 历史原参数重跑 */
    fetch('crawler/run-history?flowId='+encodeURIComponent(id)).then(function(r){return r.json();}).then(function(resp){
      var rows=resp.data||[]; if(!rows.length)return;
      $('gf-pr-history').innerHTML='<label style="font-weight:600">历史原参数</label><div style="display:flex;gap:8px;margin-top:6px;flex-wrap:wrap">'+
        '<select id="gf-pr-history-sel" aria-label="历史原参数" style="flex:1 1 180px;max-width:100%;text-overflow:ellipsis;min-width:0;border:1px solid var(--gf-border);border-radius:8px;padding:7px">'+
        rows.map(function(h){return '<option value="'+esc(h.id)+'">'+esc(String(h.createdate||h.createDate||''))+' limit='+esc(h.runlimit!=null?h.runlimit:h.runLimit)+' '+esc(h.paramsjson||h.paramsJson||'')+'</option>';}).join('')+
        '</select><button type="button" class="layui-btn layui-btn-primary layui-btn-sm" id="gf-pr-rerun" style="flex-shrink:0;margin-left:0">原参数重跑</button></div>'+
        '<details id="gf-pr-history-details" style="margin-top:6px"><summary>查看完整参数</summary><pre style="white-space:pre-wrap;overflow-wrap:anywhere;margin-top:6px"></pre></details>';
      function showHistoryParams(){
        var history=rows.find(function(h){return String(h.id)===$('gf-pr-history-sel').value;});
        $('gf-pr-history-details').querySelector('pre').textContent=history?(history.paramsjson||history.paramsJson||'{}'):'';
        $('gf-pr-rerun').disabled=!!(history&&history.requiresParameters);
        $('gf-pr-rerun').title=history&&history.requiresParameters?'历史含敏感参数，请重新填写运行表单':'';
      }
      $('gf-pr-history-sel').onchange=showHistoryParams;
      showHistoryParams();
      $('gf-pr-rerun').onclick=function(){
        $('gf-pr-result').textContent='按历史原参数重跑中…';
        fetch('crawler/run-rerun',{method:'POST',headers:{'Content-Type':'application/json'},
          body:JSON.stringify({historyId:$('gf-pr-history-sel').value,async:false})})
        .then(function(r){return r.json();}).then(function(resp2){
          $('gf-pr-result').innerHTML=resp2.code===1
            ? '<b>重跑完成</b>：输出 '+(resp2.data.outputCount!=null?resp2.data.outputCount:'-')+' 条'
            : '<span style="color:var(--gf-danger)">重跑失败：'+esc(resp2.message)+'</span>';
        });
      };
    }).catch(function(){});
    var formalLimit=$('gf-pr-limit').value;
    $('gf-pr-trial').onchange=function(){
      var limit=$('gf-pr-limit');
      if(this.checked){
        formalLimit=limit.value;
        limit.min='1'; limit.max='10'; limit.value='10';
      }else{
        limit.min='0'; limit.removeAttribute('max'); limit.value=formalLimit;
      }
    };
    $('gf-pr-cancel').onclick=function(){layer.close(idx);};
    $('gf-pr-robots-btn').onclick=function(){
      var url=$('gf-pr-robots-url').value.trim(); if(!url)return;
      $('gf-pr-robots').textContent='检查中…';
      fetch('crawler/robots/check?url='+encodeURIComponent(url)).then(function(r){return r.json();}).then(function(resp){
        var d=resp.data||{};
        $('gf-pr-robots').innerHTML=(d.allowed?'✓ ':'⚠ ')+esc(d.hint||resp.message||'');
        $('gf-pr-robots').style.color=d.allowed?'var(--gf-success)':'var(--gf-warning)';
      }).catch(function(err){$('gf-pr-robots').textContent='检查失败: '+err.message;});
    };
    $('gf-pr-run').onclick=function(){
      var raw=$('gf-pr-params').value.trim(), params={};
      try{
        if(raw.startsWith('{')) params=JSON.parse(raw);
        else raw.split(/\r?\n/).forEach(function(line){
          var i=line.indexOf('='); if(i>0)params[line.slice(0,i).trim()]=line.slice(i+1).trim();
        });
      }catch(err){layer.msg('参数解析失败：'+err.message);return;}
      document.querySelectorAll('.gf-pr-schema-input').forEach(function(inp){
        if(inp.value.trim()!=='')params[inp.getAttribute('data-name')]=inp.value.trim();
      });
      var trial=$('gf-pr-trial').checked;
      var limitText=$('gf-pr-limit').value.trim(), limit=Number(limitText);
      if(limitText==='' || !Number.isSafeInteger(limit) || limit<(trial?1:0) || (trial && limit>10)){
        var limitError=trial?'小样本试跑限量必须是 1 到 10 的整数':'正式运行限量必须是非负整数（0 为不限）';
        $('gf-pr-result').textContent=limitError; layer.msg(limitError); return;
      }
      var body={id:id,params:params,limit:limit,trial:trial,async:!trial};
      $('gf-pr-result').textContent=trial?'试跑中…':'提交中…';
      fetch('crawler/run-params',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
      .then(function(r){return r.json();}).then(function(resp){
        if(resp.code!==1){$('gf-pr-result').innerHTML='<span style="color:var(--gf-danger)">运行失败：'+esc(resp.message)+'</span>';return;}
        var d=resp.data;
        if(d.async){layer.msg('已在后台运行，可在运行记录查看');layer.close(idx);return;}
        var html='<b>试跑完成</b>：输出 '+d.outputCount+' 条，耗时 '+d.durationMs+'ms（limit='+d.limit+'）';
        (d.outputs||[]).slice(0,10).forEach(function(o){
          html+='<div class="gf-param-output" style="border:1px solid var(--gf-border);border-radius:8px;padding:10px 12px;margin-top:10px"><b>'+esc(o.nodeName||'')+'</b><pre style="white-space:pre-wrap;word-break:break-all;margin:4px 0 0;color:var(--gf-ink-2)">'+esc(JSON.stringify(o.values,null,1))+'</pre></div>';
        });
        if(d.trialId)html+='<div id="gf-pr-trial-note" style="margin-top:10px">试跑结果保存在临时集中，转正式后才进入数据中心。</div><div style="margin-top:10px"><button type="button" class="layui-btn layui-btn-normal layui-btn-sm" id="gf-pr-promote">试跑临时集转正式</button></div>';
        $('gf-pr-result').innerHTML=html;
        var pb=$('gf-pr-promote');
        if(pb)pb.onclick=function(){
          if(pb.disabled)return;
          pb.disabled=true; pb.textContent='转正式中…';
          fetch('crawler/trials/promote?trialId='+encodeURIComponent(d.trialId),{method:'POST'})
          .then(function(r){return r.json();}).then(function(r2){
            if(r2.code!==1)throw new Error(r2.message||'请稍后重试');
            pb.textContent='已转正式';
            $('gf-pr-trial-note').textContent='已转正式数据集，可在数据中心查看。';
            layer.msg('已转正式数据集');
          }).catch(function(err){
            pb.disabled=false; pb.textContent='试跑临时集转正式';
            layer.msg('转正式失败：'+err.message);
          });
        };
      }).catch(function(err){$('gf-pr-result').textContent='请求失败: '+err.message;});
    };
  });

  /* 导入预览：拦截导入按钮，先预览（schemaVersion/节点/凭据引用/敏感警告）确认后再导入 */
  document.addEventListener('click',function(e){
    var btn=e.target.closest?e.target.closest('#btn-import'):null;
    if(!btn)return;
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    var input=document.createElement('input'); input.type='file'; input.accept='.json,application/json';
    input.onchange=function(){
      var file=input.files&&input.files[0]; if(!file)return;
      var reader=new FileReader();
      reader.onload=function(){
        var text=String(reader.result||''), data;
        try{ data=JSON.parse(text); }catch(err){ layui.layer.msg('导入失败：文件不是合法 JSON'); return; }
        fetch('crawler/import/preview',{method:'POST',headers:{'Content-Type':'application/json'},body:text})
        .then(function(r){return r.json();}).then(function(resp){
          if(resp.code!==1){layui.layer.msg('预览失败：'+resp.message);return;}
          var d=resp.data;
          var html='<div style="padding:16px 20px;font-size:13px;line-height:1.8">'+
            '<div><b>'+esc(d.name||'(无名称)')+'</b> · schemaVersion='+d.schemaVersion+' · 节点 '+d.nodeCount+' 个</div>'+
            '<div>节点构成：'+esc(Object.keys(d.shapes||{}).map(function(k){return k+'×'+d.shapes[k];}).join('、')||'-')+'</div>'+
            '<div>cron：'+esc(d.cron||'(无)')+(d.cronValid?'':' <span style="color:var(--gf-danger)">不合法</span>')+'</div>'+
            '<div>凭据引用：'+((d.credentialRefs||[]).length?(d.credentialRefs.map(function(r){
              return esc(r.ref)+(r.exists?' ✓':' <span style="color:var(--gf-warning)">不存在，需先创建</span>');}).join('、')):'无')+'</div>'+
            ((d.warnings||[]).length?'<div style="color:var(--gf-warning)">⚠ '+d.warnings.map(esc).join('<br>⚠ ')+'</div>':'')+
            '</div>';
          layui.layer.open({type:1,title:'导入预览',area:[Math.min(560,window.innerWidth-24)+'px','auto'],content:html,btn:['确认导入','取消'],
            yes:function(idx){
              fetch('crawler/import',{method:'POST',headers:{'Content-Type':'application/json'},body:text})
              .then(function(r){return r.json();}).then(function(){
                layui.layer.close(idx); layui.layer.msg('导入成功（停用状态）');
                setTimeout(function(){location.reload();},700);
              }).catch(function(err){layui.layer.msg('导入失败：'+err.message);});
            }});
        }).catch(function(err){layui.layer.msg('预览失败：'+err.message);});
      };
      reader.readAsText(file);
    };
    input.click();
  },true);
})();

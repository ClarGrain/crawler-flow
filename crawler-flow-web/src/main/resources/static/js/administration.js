(function(){
    'use strict';
    const $=id=>document.getElementById(id);
    const labels={edit:'编辑与导入',run:'运行、暂停与取消',schedule:'调度启停',remove:'移入回收站与恢复',
        export:'导出和下载',source:'配置数据源',credential:'凭据与代理',rule:'告警规则及指派策略',
        resolve:'处理告警',quality:'配置质量规则',ai:'使用 AI 工具',platform:'平台写操作',trace:'查看请求日志及脱敏响应'};
    function node(tag,text,cls){
        const el=document.createElement(tag);
        el.textContent=text;
        if(cls)el.className=cls;
        return el;
    }
    async function request(path,body){
        const resp=await fetch('/auth/'+path,body?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}:{});
        const r=await resp.json();
        if(!resp.ok||r.code!==1)throw Error(r.message||'请求失败');
        return r.data;
    }
    const mount=$('operations');
    function message(text,ok=false){
        $('op-msg').className=ok?'op-ok':'op-error';
        $('op-msg').textContent=text;
    }
    if(mount.dataset.page==='users'){
        const matrix=$('matrix');
        let roles;
        const names={editor:'编辑',operator:'运营',viewer:'只读'};
        function draw(key){
            matrix.replaceChildren(node('span','功能权限'),...roles.map(r=>node('span',names[r.role])));
            for(const [k,label] of Object.entries(labels)){
                matrix.appendChild(node('span',label));
                for(const role of roles){
                    const input=node('input','');
                    input.type='checkbox';
                    input.name=role.role;
                    input.value=k;
                    input.disabled=!role.allowed.includes(k);
                    input.checked=role[key].includes(k);
                    input.setAttribute('aria-label',names[role.role]+' · '+label);
                    const wrap=node('label','');
                    if(input.disabled)wrap.title='超出该角色的可授权范围';
                    wrap.append(input);matrix.append(wrap);
                }
            }
        }
        $('matrix-open').onclick=async()=>{
            if(!$('role-panel').hidden){$('role-panel').hidden=true;return;}
            try{
                roles=await request('users/permissions');
                draw('grants');$('role-panel').hidden=false;
                $('role-panel').scrollIntoView({block:'nearest'});
            }catch(err){message(err.message);}
        };
        $('matrix-reset').onclick=()=>{draw('defaults');message('已填入默认值，保存后生效。',true);};
        $('matrix-save').onclick=async()=>{
            const values=Object.fromEntries(roles.map(r=>[r.role,Array.from(matrix.querySelectorAll('input[name="'+r.role+'"]:checked'),b=>b.value)]));
            $('matrix-save').disabled=true;
            try{
                roles=await request('users/permissions',values);draw('grants');
                message('权限已保存，下一次请求生效。已打开的页面刷新后更新操作入口。',true);
            }catch(e){message(e.message);}
            finally{$('matrix-save').disabled=false;}
        };
    } else {
        let current=1;
        async function show(){
            try{
                const rows=await request('audit/changes?'+new URLSearchParams({page:current,keyword:$('op-query').value.trim()}));
                const list=$('op-diffs');
                list.replaceChildren();message('');
                for(const r of rows){
                    const section=node('article','','op-panel');
                    const head=node('div','','op-stack');
                    head.append(node('strong',r.action),node('span',r.actor,'ws-meta'),node('span',r.subject_id,'op-path'),
                        node('span',new Date(r.created_at).toLocaleString(),'ws-meta op-right'));
                    if(r.action==='保存编排'||r.action==='回滚'){
                        const review=node('a','查看版本差异');
                        review.href='versions.html?id='+encodeURIComponent(r.subject_id);
                        head.append(review);
                    }
                    section.append(head);
                    const grid=node('div','','op-diff');
                    for(const [key,items] of Object.entries(JSON.parse(r.changes))){
                        const format=x=>x==null?'—':Array.isArray(x)?x.map(a=>labels[a]||a).join('、')||'无':String(x);
                        grid.append(node('b',key),node('span',format(items[0]),'before'),node('span','→'),node('span',format(items[1]),'after'));
                    }
                    section.append(grid);list.append(section);
                }
                if(!rows.length) list.append(node('div','没有匹配的变更','ws-empty'));
                $('op-prev').disabled=current===1;
                $('op-next').disabled=rows.length<40;
                $('op-page').textContent='第 '+current+' 页';
            }catch(e){message(e.message);}
        }
        $('op-find').onclick=()=>{current=1;show();};
        $('op-prev').onclick=()=>{current--;show();};
        $('op-next').onclick=()=>{current++;show();};
        $('diff-open').onclick=()=>{
            $('change-panel').hidden=!$('change-panel').hidden;
            if(!$('change-panel').hidden)show();
        };
    }
})();

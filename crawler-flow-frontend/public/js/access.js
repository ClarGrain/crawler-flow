/* 仅控制入口可用性，操作必须同时通过服务端能力校验。 */
(function(){
    'use strict';
    const page=location.pathname.split('/').pop();
    const restrictions={
        'crawlerList.html':{
            edit:'#btn-import,a[href="editor.html"],#flow-batch,.btn-organize,.btn-copy,.btn-edit-cron',
            remove:'.btn-remove',run:'.btn-run,.btn-param-run',schedule:'.layui-form-switch',export:'.btn-export'
        },
        'dashboard.html':{edit:'a[href="editor.html"]'},
        'editor.html':{edit:'.btn-save,.btn-test,.btn-debug-node',run:'.btn-test,.btn-debug-node',ai:'.btn-ai-generate'},
        'datasources.html':{source:'a[href="datasource-edit.html"],.btn-remove,.btn-edit'},
        'templates.html':{edit:'[data-import],[data-preview]'},
        'versions.html':{edit:'[onclick^="rollback"]'},
        'history.html':{run:'#gf-batch-resume,.gf-resume-btn,.gf-resume-queue-btn,.gf-resume-restart-btn'},
        'trash.html':{remove:'#panel button:not(.purge)'},
        'ai.html':{ai:'#cfg-save,#gen-run,#sel-run,#clean-run,#diag-run',edit:'#gen-save,#gen-edit,#gen-plan'},
        'data-center.html':{quality:'#dc-save-server-rule',rule:'#dc-save-change',export:'#dc-export,#dc-export-all'},
        'tasks.html':{run:'#tasks button'},
        'alerts.html':{rule:'#gf-new-rule,.gf-rule-edit,.gf-rule-remove,[data-alert-resend],#route-edit',
            resolve:'.gf-record-ack,[data-alert-resolve],[data-assign]'}
    };
    const rules=restrictions[page]||{};
    rules.run=[rules.run,'.gf-promote-trial'].filter(Boolean).join(',');
    rules.export=[rules.export,'a[download]'].filter(Boolean).join(',');
    fetch('/auth/me').then(r=>r.json()).then(user=>{
        if(user.authEnabled===false || user.role==='admin' || user.permissions?.includes('trace'))
            document.documentElement.classList.add('gf-can-trace');
        if(!user.role||user.role==='admin')return;
        const permissions=user.permissions || (user.role==='viewer'?[]:user.role==='operator'?['run','schedule','resolve']:Object.keys(rules));
        const selector=Object.keys(rules).filter(k=>!permissions.includes(k)).map(k=>rules[k]).join(',');
        if(!selector)return;
        const note=user.role==='viewer'?'当前账号只读':'当前角色未获此项权限，请联系管理员';
        function restrict(){
            document.querySelectorAll(selector).forEach(button=>{
                if(button.dataset.restricted)return;
                button.dataset.restricted='true';
                button.title=note;
                button.setAttribute('aria-disabled','true');
                if('disabled' in button)button.disabled=true;
                button.style.opacity='.48';
                button.style.cursor='not-allowed';
            });
        }
        restrict();
        new MutationObserver(restrict).observe(document.body,{childList:true,subtree:true});
        document.addEventListener('click',e=>{
            if(!e.target.closest(selector))return;
            e.stopImmediatePropagation();e.preventDefault();
            if(window.layui?.layer)layui.layer.msg(note);
        },true);
    }).catch(()=>{ /* 会话失效由工作台处理 */ });
})();

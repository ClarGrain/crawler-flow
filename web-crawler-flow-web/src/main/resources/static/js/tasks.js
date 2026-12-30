(function() {
    'use strict';
    var busy=false,viewer=false,timer;
    var states= {
        QUEUED:'排队中',RUNNING:'运行中',PAUSED:'已暂停',CANCELLED:'已取消',FAILED:'失败',SUCCESS:'成功',PARTIALLY_SUCCEEDED:'部分成功'
    };
    function el(id) {
        return document.getElementById(id);
    }
    function textCell(row,value) {
        var c=row.insertCell();
        c.textContent=value==null?'—':value;
        return c;
    }
    async function refresh() {
        if(busy||document.hidden)return;
        busy=true;
        try {
            var r=await fetch('/crawler/executions/tasks');
            if(r.status===401) {
                location.href='/login.html';
                return;
            }
            var j=await r.json();
            if(!r.ok||j.code!==1)throw Error(j.message||'任务加载失败');
            var d=j.data;
            el('active').textContent=d.active;
            el('queued').textContent=d.queued;
            el('concurrency').textContent=d.cluster?.enabled?d.cluster.limit:d.maxConcurrent;
            el('capacity').textContent=d.queueCapacity;
            el('queue-policy').textContent='集群运行中 '+(d.cluster?.active??d.totalActive??d.active)+' 个 · 正式执行超时限制 '+(d.taskTimeoutMs>0?d.taskTimeoutMs+' 毫秒':'未开启') + ' · 排队参数 '+(d.queuePayloadProtection==='ENCRYPTED'?'加密持久化':'仅在内存，重启不可恢复')+(d.queuePayloadErrors?' · 有 '+d.queuePayloadErrors+' 条参数无法解密，请核对集群密钥':'');
            el('scheduler').textContent='自动调度'+(d.schedulerEnabled?'已开启':'已关闭')+' · 时区 '+d.timezone+' · 错过执行'+(d.misfirePolicy==='fire-once'?'补跑一次':'跳过');
            el('error').textContent='';
            el('tasks').replaceChildren();
            d.items.forEach(function(t) {
                var row=el('tasks').insertRow();
                row.dataset.executionId=t.executionId;
                textCell(row,t.flowName);
                textCell(row,(states[t.state]||t.state)+(t.state==='QUEUED'&&t.queuePosition?' #'+t.queuePosition:'')+' · '+(t.admissionLimited===false?'其他入口':t.triggerType==='SCHEDULED'?'定时':'手动'));
                if(t.timeoutRequested)row.title='已超过时间限制，正在请求引擎取消';
                textCell(row,t.nodeName);
                textCell(row,t.completedNodes);
                textCell(row,t.outputCount);
                textCell(row,Math.max(0,Math.round((Date.now()-(t.startedAt||t.queuedAt))/1000))+' 秒');
                var a=textCell(row,'');
                if(!viewer) {
                    var actions=t.state==='QUEUED'?['prioritize','cancel']:(['RUNNING','PAUSED'].includes(t.state)?[t.state==='PAUSED'?'unpause':'pause','cancel']:[]);
                    actions.forEach(function(action) {
                        var b=document.createElement('button');
                        b.type='button';
                        b.className='layui-btn layui-btn-sm';
                        b.textContent= {
                            prioritize:'置顶',pause:'暂停',unpause:'恢复',cancel:'取消'
                        }
                        [action];
                        b.onclick=async function() {
                            b.disabled=true;
                            try {
                                var target=action==='prioritize'?'/crawler/workspace/prioritize?id='+encodeURIComponent(t.executionId):'/crawler/executions/'+encodeURIComponent(t.executionId)+'/'+action;
                                var r=await fetch(target, {
                                    method:'POST'
                                }
                                );
                                var j=await r.json();
                                if(!r.ok||j.code!==1)throw Error(j.message||'操作失败');
                                await refresh();
                            }
                            catch(e) {
                                el('error').textContent=e.message;
                            }
                            finally {
                                b.disabled=false;
                            }
                        }
                        ;
                        a.append(b);
                    }
                    );
                }
                else a.textContent='只读';
            }
            );
            if(!d.items.length) {
                var c=el('tasks').insertRow().insertCell();
                c.colSpan=7;
                c.textContent='当前没有运行或排队任务';
            }
        }
        catch(e) {
            el('error').textContent=e.message;
        }
        finally {
            busy=false;
        }
    }
    el('refresh').onclick=refresh;
    fetch('/auth/me').then(function(r) {
        return r.json();
    }
    ).then(function(u) {
        viewer=u.role==='viewer';
        return refresh();
    }
    ).catch(refresh);
    timer=setInterval(refresh,3000);
    addEventListener('pagehide',function() {
        clearInterval(timer);
    }
    );
    document.addEventListener('visibilitychange',refresh);
})();

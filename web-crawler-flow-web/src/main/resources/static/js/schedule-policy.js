(function(){
'use strict';
const id=new URLSearchParams(location.search).get('id');if(!id)return;
const form=document.createElement('form');form.className='gf-card';form.style.cssText='padding:16px;margin:18px;display:grid;gap:12px;color:var(--gf-ink)';
form.innerHTML='<h3>此流程的时区与日历</h3><label>时区 <input class="layui-input" name="timezone" placeholder="Asia/Shanghai" required></label><label>工作日 <input class="layui-input" name="weekdays" placeholder="1,2,3,4,5,6,7" required></label><label>跳过日期 <textarea class="layui-textarea" name="excludedDates" placeholder="2027-01-01,2027-01-02"></textarea></label><label>额外工作日 <textarea class="layui-textarea" name="includedDates" placeholder="包含日期优先于工作日和跳过日期"></textarea></label><label>错过触发 <select name="misfirePolicy" class="layui-select"><option value="skip">跳过</option><option value="fire-once">恢复后补跑一次</option></select></label><p>工作日以1至7表示周一至周日。日历为明确配置，不自动推测国家节假日。</p><p role="status"></p><button class="layui-btn" type="submit">保存此流程日历</button>';
document.body.append(form);
const status=form.querySelector('[role=status]'),button=form.querySelector('button');
async function request(data){
 const r=await fetch('/crawler/workspace/schedule-policy?id='+encodeURIComponent(id),data?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)}:{});
 const j=await r.json();if(!r.ok||j.code!==1)throw Error(j.message||'读取失败');return j.data;
}
request().then(d=>{for(const [k,v]of Object.entries(d))if(form.elements[k])form.elements[k].value=v;if(d.nextTimes?.length)status.textContent='最近实际触发 '+d.nextTimes.map(t=>new Date(t).toLocaleString('zh-CN',{timeZone:d.timezone})).join(' · ');}).catch(e=>status.textContent=e.message);
form.onsubmit=async e=>{e.preventDefault();button.disabled=true;try{await request(Object.fromEntries(new FormData(form)));status.textContent='日历已保存，已启用的调度也已刷新。';}catch(e){status.textContent=e.message;}finally{button.disabled=false;}};
})();

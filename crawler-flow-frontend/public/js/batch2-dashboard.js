/* 第二批：仪表盘/告警中心凭据到期提醒横幅（独立注入；无到期项时不显示） */
(function(){
  function esc(v){return String(v==null?'':v).replace(/[&<>"]/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c];});}
  fetch('crawler/credentials/expiry').then(function(r){return r.json();}).then(function(resp){
    var d=resp.data||{};
    if(!d.expiredCount&&!d.expiringCount)return;
    var page=document.querySelector('.gf-page'); if(!page)return;
    var banner=document.createElement('div');
    banner.style.cssText='padding:14px 17px;margin:0 0 18px;border-radius:9px;background:var(--gf-warning-soft);color:var(--gf-warning);border:1px solid color-mix(in srgb,var(--gf-warning) 30%,var(--gf-border));border-left:3px solid var(--gf-warning);font-size:13px;line-height:1.8';
    banner.innerHTML='<b>⚠ 登录凭据到期提醒</b>：'+
      (d.expiredCount?'已过期 <b style="color:var(--gf-danger)">'+d.expiredCount+'</b> 个；':'')+
      (d.expiringCount?d.warnDays+' 天内到期 <b>'+d.expiringCount+'</b> 个；':'')+
      (d.items||[]).map(function(c){return esc(c.name)+'（'+esc(c.expiresAt)+(c.expiryStatus==='expired'?'，已过期':'，剩余 '+c.daysLeft+' 天')+'）';}).join('、')+
      ' <a href="credentials.html" style="color:var(--gf-accent);font-weight:600">去更新登录态 →</a>';
    var head=page.querySelector('.gf-page-head');
    if(head&&head.nextSibling)page.insertBefore(banner,head.nextSibling);else page.insertBefore(banner,page.firstChild);
  }).catch(function(){});
})();

/* 非阻塞的工作台弹窗。取消、Esc 或页面离开始终返回安全的否定结果。 */
(function(){
 'use strict';
 let active=null;
 function show(kind,message,value){
  const cancelValue=kind==='prompt'?null:false;
  // 一次只处理一项确认，重复触发不能批准另一项操作。
  if(active)return Promise.resolve(cancelValue);
  return new Promise(resolve=>{
   const previous=document.activeElement;
   const dialog=document.createElement('dialog');dialog.className='cf-editor-dialog';
   dialog.setAttribute('aria-labelledby','cf-editor-dialog-title');dialog.setAttribute('aria-describedby','cf-editor-dialog-message');
   const form=document.createElement('form');form.method='dialog';
   const title=document.createElement('h2');title.id='cf-editor-dialog-title';title.textContent=kind==='prompt'?'填写信息':kind==='alert'?'操作提示':'确认操作';
   const content=document.createElement('p');content.id='cf-editor-dialog-message';content.textContent=String(message??'');
   const input=kind==='prompt'?document.createElement('input'):null;
   if(input){input.type='text';input.value=String(value??'');input.setAttribute('aria-label',String(message??''));input.autocomplete='off';}
   const footer=document.createElement('footer'),ok=document.createElement('button');ok.type='submit';ok.className='cf-editor-dialog-primary';ok.textContent=kind==='alert'?'知道了':'确认';
   let cancel=null;
   if(kind!=='alert'){cancel=document.createElement('button');cancel.type='button';cancel.textContent='取消';footer.append(cancel);}
   footer.append(ok);form.append(title,content);if(input)form.append(input);form.append(footer);dialog.append(form);document.body.append(dialog);
   function finish(result){
    if(active!==finish)return;
    active=null;window.removeEventListener('pagehide',onPagehide);dialog.removeEventListener('close',onClose);
    if(dialog.open)dialog.close();dialog.remove();
    if(previous?.isConnected&&typeof previous.focus==='function')previous.focus({preventScroll:true});
    resolve(result);
   }
   const onPagehide=()=>finish(cancelValue),onClose=()=>finish(cancelValue);
   active=finish;
   form.onsubmit=e=>{e.preventDefault();finish(input?input.value:true)};
   if(cancel)cancel.onclick=()=>finish(cancelValue);
   dialog.addEventListener('cancel',e=>{e.preventDefault();finish(cancelValue)});
   dialog.addEventListener('close',onClose);
   window.addEventListener('pagehide',onPagehide);
   try{dialog.showModal();(input||cancel||ok).focus();if(input)input.select();}
   catch(e){finish(cancelValue);}
  });
 }
 window.cfConfirm=message=>show('confirm',message);
 window.cfAlert=message=>show('alert',message);
 window.cfPrompt=(message,value='')=>show('prompt',message,value);
})();

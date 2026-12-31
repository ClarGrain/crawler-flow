import {Modal} from '@douyinfe/semi-ui';
import {IconAlertTriangle,IconInfoCircle} from '@douyinfe/semi-icons';

type DialogOptions={title?:string;okText?:string;danger?:boolean};
// Native confirm blocked every other browser interaction. Keep that safety property:
// never queue a second destructive request while the first dialog is on screen.
let active=false;
export function confirmDialog(message:string,options:DialogOptions={}):Promise<boolean>{
 return show(message,options,true);
}
export async function alertDialog(message:string,title='操作提示'):Promise<void>{
 await show(message,{title},false);
}
function show(message:string,options:DialogOptions,hasCancel:boolean):Promise<boolean>{
 if(active)return Promise.resolve(false);
 active=true;
 return new Promise(resolve=>{
  let accepted=false;
  const finish=()=>{active=false;resolve(accepted)};
  try{
   Modal.confirm({
    title:options.title??'操作确认',content:<div className="cf-dialog-message">{message}</div>,
    icon:hasCancel?<IconAlertTriangle/>:<IconInfoCircle/>,hasCancel,
    okText:options.okText??'确定',cancelText:'取消',className:'cf-operation-dialog',
    centered:true,width:'min(460px, calc(100vw - 28px))',zIndex:3000,
    maskClosable:false,closeOnEsc:true,closable:false,okType:options.danger?'danger':'primary',
    onOk:()=>{accepted=true},onCancel:()=>{accepted=false},afterClose:finish,
   });
  }catch{finish()}
 });
}

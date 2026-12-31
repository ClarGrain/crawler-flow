import {useCallback,useEffect,useRef,useState,type ReactNode} from 'react';
import {Banner,Button,Card,Empty,Spin,Tag,Typography} from '@douyinfe/semi-ui';
import {IconRefresh} from '@douyinfe/semi-icons';
import {api} from '../../services/api';
import {errorMessage} from '../../services/operational';
import {useAuthStore} from '../../stores/auth';
import './workbench.css';
export type Row = Record<string,any>;
export async function request<T=any>(path:string, params?:Row, signal?:AbortSignal):Promise<T>{
 const {data}=await api.get(path,{params,signal});
 if(data&&typeof data==='object'&&'code' in data&&data.code!==1)throw Error(data.message||'请求失败');
 return data&&typeof data==='object'&&'code' in data&&'data' in data?data.data:data;
}
export async function mutate<T=any>(path:string, body?:unknown, params?:Row):Promise<T>{
 const {data}=await api.post(path,body,{params,timeout:120000});
 if(data&&typeof data==='object'&&(('code' in data&&data.code!==1)||('ok' in data&&data.ok!==true)))throw Error(data.message||'操作失败');
 return data&&typeof data==='object'&&'code' in data&&'data' in data?data.data:data;
}
export function form<T=any>(path:string, body:Row={}):Promise<T>{return mutate(path,new URLSearchParams(Object.entries(body).map(([k,v])=>[k,String(v??'')])));}
export function useResource<T=any>(path:string|undefined,params:Row={},interval=0){
 const [data,setData]=useState<T>(),[error,setError]=useState(''),[loading,setLoading]=useState(false),[revision,setRevision]=useState(0);
 const key=JSON.stringify(params);const previous=useRef('');
 const reload=useCallback(()=>setRevision(x=>x+1),[]);
 useEffect(()=>{
  if(!path){setData(undefined);setLoading(false);return}
  const c=new AbortController();const scope=path+key;
  if(previous.current!==scope){setData(undefined);previous.current=scope;}
  setError('');setLoading(true);
  request<T>(path,JSON.parse(key),c.signal).then(v=>{if(!c.signal.aborted)setData(v)}).catch(e=>{if(!c.signal.aborted)setError(errorMessage(e));}).finally(()=>{if(!c.signal.aborted)setLoading(false)});
  return()=>c.abort();
 },[path,key,revision]);
 useEffect(()=>{if(!interval)return;const t=setInterval(()=>{if(!document.hidden&&!loading)reload()},interval);return()=>clearInterval(t)},[interval,loading,reload]);
 return {data,error,loading,reload};
}
export function useOperation(reload?:()=>void){
 const [busy,setBusy]=useState(''),[error,setError]=useState(''),[message,setMessage]=useState('');const lock=useRef(false);
 const run=async<T,>(name:string,fn:()=>Promise<T>,success='操作成功'):Promise<T|undefined>=>{
  if(lock.current)return;lock.current=true;setBusy(name);setError('');setMessage('');
  try{const result=await fn();setMessage(success);reload?.();return result;}catch(e){setError(errorMessage(e));}finally{lock.current=false;setBusy('')}
 };
 return {run,busy,error,message,clear:()=>{setError('');setMessage('')}};
}
export function useCan(permission:string){const user=useAuthStore(s=>s.user);return user?.authEnabled===false||user?.role==='admin'||user?.permissions?.includes(permission)===true}
export function useAdmin(){const user=useAuthStore(s=>s.user);return user?.authEnabled===false||user?.role==='admin'}
export function Page({title,description,children,actions}:{title:string;description?:string;children:ReactNode;actions?:ReactNode}){
 return <section className="cf-complete-page"><header className="cf-complete-header"><div><Typography.Title heading={3}>{title}</Typography.Title>{description&&<p>{description}</p>}</div><div className="cf-complete-actions">{actions}</div></header>{children}</section>
}
export function Panel({title,children,actions}:{title?:string;children:ReactNode;actions?:ReactNode}){
 return <Card className="cf-complete-panel" title={title} headerExtraContent={actions}>{children}</Card>
}
export function Refresh({onClick,loading}:{onClick:()=>void;loading?:boolean}){return <Button icon={<IconRefresh/>} onClick={onClick} loading={loading}>刷新</Button>}
export function Status({error,message,loading}:{error?:string;message?:string;loading?:boolean}){return <>{error&&<Banner type="danger" description={error} closeIcon={null}/>} {message&&<Banner type="success" description={message} closeIcon={null}/>} {loading&&<Spin tip="正在读取…"/>}</>}
function displayText(v:unknown){return v==null||v===''?'—':typeof v==='boolean'?(v?'是':'否'):typeof v==='object'?JSON.stringify(v):String(v)}
// Identifiers, URLs and JSON must not squeeze neighboring time/status columns into individual characters.
// The disclosure keeps the whole original value readable/selectable on touch as well as with a mouse.
export function Cell({v}:{v:unknown}){
 const text=displayText(v),long=text.length>48||/[\r\n]/.test(text);
 return long?<details className="cf-cell-detail"><summary title={text}><span>{text}</span><small>全文</small></summary><div className="cf-cell-expanded">{text}</div></details>:<span className="cf-cell-value" title={text}>{text}</span>
}
function renderValue(value:ReactNode){return typeof value==='string'||typeof value==='number'?<Cell v={value}/>:value}
export function Grid({rows,columns,rowKey='id',empty='暂无数据'}:{rows?:Row[];columns:{key:string;label:string;render?:(r:Row)=>ReactNode}[];rowKey?:string;empty?:string}){
 return <div className="cf-complete-table-wrap"><table className="cf-complete-table"><thead><tr>{columns.map(c=><th key={c.key}>{c.label}</th>)}</tr></thead><tbody>{rows?.length?rows.map((r,i)=><tr key={r[rowKey]??i}>{columns.map(c=><td key={c.key}>{c.render?renderValue(c.render(r)):<Cell v={r[c.key]}/>}</td>)}</tr>):<tr><td colSpan={columns.length}><Empty description={empty}/></td></tr>}</tbody></table></div>
}
export function Fields({children}:{children:ReactNode}){return <div className="cf-complete-fields">{children}</div>}
export function Field({label,children,help}:{label:string;children:ReactNode;help?:string}){return <label className="cf-complete-field"><span>{label}</span>{children}{help&&<small>{help}</small>}</label>}
export function TextInput({value,onChange,placeholder,type='text',required=false,disabled=false}:{value:string;onChange:(s:string)=>void;placeholder?:string;type?:string;required?:boolean;disabled?:boolean}){return <input value={value} onChange={e=>onChange(e.target.value)} placeholder={placeholder} type={type} required={required} disabled={disabled} autoComplete="off"/>}
export function Choice({value,onChange,options,disabled=false}:{value:string;onChange:(s:string)=>void;options:{value:string,label:string}[];disabled?:boolean}){return <select value={value} onChange={e=>onChange(e.target.value)} disabled={disabled}>{options.map(o=><option value={o.value} key={o.value}>{o.label}</option>)}</select>}
export function TextArea({value,onChange,rows=4,placeholder}:{value:string;onChange:(s:string)=>void;rows?:number;placeholder?:string}){return <textarea value={value} onChange={e=>onChange(e.target.value)} rows={rows} placeholder={placeholder}/>}
export function Code({value}:{value:unknown}){return <pre className="cf-complete-code">{typeof value==='string'?value:JSON.stringify(value,null,2)}</pre>}
export function MetricValue({value,className=''}:{value:ReactNode;className?:string}){
 const text=typeof value==='number'||typeof value==='string'?String(value):undefined;
 const number=text!=null&&/^[-+¥]?\s*\d[\d,.]*(?:\s*(?:%|ms|s|B|KB|MB|GB|TB|行|次|秒|分钟|元))?$/i.test(text);
 const kind=number&&text!.length<=12?'number':'compact';
 const name='cf-metric-value cf-metric-'+kind+(className?' '+className:'');
 const label=<strong className={name} title={text}>{value}</strong>;
 return text&&text.length>32?<details className="cf-metric-detail"><summary>{label}<small>全文</small></summary><div className="cf-cell-expanded">{text}</div></details>:label
}
export function Metrics({items}:{items:{label:string,value:ReactNode,detail?:ReactNode}[]}){return <div className="cf-complete-metrics">{items.map(x=><article key={x.label}><span>{x.label}</span><MetricValue value={x.value}/>{x.detail&&<small>{x.detail}</small>}</article>)}</div>}
export function StateTag({enabled}:{enabled:boolean}){return <Tag color={enabled?'green':'grey'}>{enabled?'已启用':'已停用'}</Tag>}
export const fmtTime=(v:unknown)=>v?String(v).replace('T',' ').slice(0,19):'—';
export const enabled=(v:unknown)=>v===true||String(v)==='1';
export const confirmAction=(message:string)=>window.confirm(message);
export function TextButton({children,onClick,disabled,danger}:{children:ReactNode;onClick:()=>void;disabled?:boolean;danger?:boolean}){return <Button size="small" theme="borderless" type={danger?'danger':'primary'} onClick={onClick} disabled={disabled}>{children}</Button>}
export function Json({value,onChange}:{value:string;onChange:(v:string)=>void}){return <TextArea value={value} onChange={onChange} rows={7}/>}

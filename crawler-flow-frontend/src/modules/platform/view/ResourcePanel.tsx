import { useEffect, useState } from 'react';
import { Banner, Button, Card, Input, Spin, Table, Typography } from '@douyinfe/semi-ui';
import { api } from '../../../services/api';
export async function readResource(url:string, signal?:AbortSignal):Promise<unknown> {
 const {data}=await api.get(url,{signal});
 if(data && typeof data==='object' && 'code' in data && data.code!==1) throw Error(data.message||'请求失败');
 return data && typeof data==='object' && 'data' in data ? data.data : data;
}
export const display=(value:unknown):string=>value==null?'—':typeof value==='object'?JSON.stringify(value):String(value);
export function ResourcePanel({title,url,fields,search=true}:{title:string;url:string;fields?:string[];search?:boolean}) {
 const [data,setData]=useState<unknown>(null),[error,setError]=useState(''),[loading,setLoading]=useState(false),[revision,setRevision]=useState(0),[query,setQuery]=useState('');
 useEffect(()=>{const controller=new AbortController();setLoading(true);setError('');setData(null);readResource(url,controller.signal).then(setData).catch(e=>{if(!controller.signal.aborted)setError(e.message||'读取失败');}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});return()=>controller.abort();},[url,revision]);
 const rows:Record<string,unknown>[]=Array.isArray(data)?data.map((v,i)=>typeof v==='object'&&v!==null?{...v,_key:i}:{value:v,_key:i}):data&&typeof data==='object'?Object.entries(data).filter(([key])=>!fields||fields.includes(key)).map(([key,value])=>({_key:key,字段:key,值:value})):data==null?[]:[{_key:0,值:data}];
 const keys=Array.isArray(data)?fields||Array.from(new Set(rows.flatMap(r=>Object.keys(r)))).filter(k=>k!=='_key'):['字段','值'];
 const filtered=rows.filter(r=>display(r).toLowerCase().includes(query.toLowerCase()));
 return <Card title={title} headerExtraContent={<Button loading={loading} onClick={()=>setRevision(x=>x+1)}>刷新</Button>} style={{marginBottom:16}}>
 {search&&<Input aria-label={`${title}搜索`} placeholder="筛选当前结果" value={query} onChange={setQuery} showClear style={{marginBottom:12}}/>}
 {error?<Banner type="danger" description={error}/>:loading?<Spin tip="正在读取"/>:<Table rowKey="_key" dataSource={filtered} columns={keys.map(key=>({title:key,dataIndex:key,render:(v:unknown)=><span style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}}>{display(v)}</span>}))} pagination={{pageSize:10}} empty="暂无数据" scroll={{x:800}}/>}
 </Card>;
}
export function PageHeader({title,legacy,description}:{title:string;legacy:string;description?:string}) {return <div style={{marginBottom:20}}><Typography.Title heading={3}>{title}</Typography.Title><Typography.Paragraph>{description||'只读数据视图；高级编辑与执行操作请使用完整界面。'}</Typography.Paragraph><a href={`/${legacy}.html`}>打开完整旧版界面</a></div>;}

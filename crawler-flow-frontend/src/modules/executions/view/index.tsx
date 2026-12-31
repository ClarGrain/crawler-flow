import {useCallback,useEffect,useRef,useState} from 'react';
import {Banner,Button,Card,Input,Modal,Select,Spin,Table,Tag} from '@douyinfe/semi-ui';
import {api} from '../../../services/api';
import {read,post,canRun,errorMessage,statusColor,statusLabels,triggerLabels,duration,num,rate} from '../../../services/operational';
import '../../operational.css';
import ExecutionDetail from './ExecutionDetail';
import {useNavigate,useLocation} from 'react-router-dom';
type Run={id:string;flowId?:string;flowName:string;status:string;startTime?:string;durationMs?:number;triggerType?:string;outputCount?:number;storageStatus?:string;savedCount?:number;hasCheckpoint?:boolean;failureCategory?:string;errorMessage?:string};
type Page={content:Run[];totalElements:number;code?:number;message?:string};
type Stats={total?:number;successRate?:number;avgDurationMs?:number;failed?:number;byFailureCategory?:{category:string;label:string;count:number}[]};
type Filters={keyword:string;status:string;triggerType:string;from:string;to:string;minDuration:string;maxDuration:string;minOutput:string;maxOutput:string;failureCategory:string};
type Preflight={id:string;flowName?:string;eligible:boolean;message?:string};
type Result={id:string;error?:string;response?:{code:number;message?:string;data?:{success?:boolean;leaseLost?:boolean;checkpointConsumed?:boolean;outputCount?:number;error?:string;errors?:string[];executionId?:string}}};
type Report={id:string;flowName?:string;status:string;message?:string;newExecutionId?:string};
const categories:Record<string,string>={OUTPUT_STORAGE:'结果保存失败',LOGIN_EXPIRED:'登录失效',BLOCKED_RATE_LIMIT:'被封/限流',SELECTOR_BROKEN:'选择器失效',NETWORK:'网络',OTHER:'其他'};
const initial:Filters={keyword:'',status:'',triggerType:'',from:'',to:'',minDuration:'',maxDuration:'',minOutput:'',maxOutput:'',failureCategory:''};
const opts=(x:Record<string,string>,all:string)=>[{label:all,value:''},...Object.entries(x).map(([value,label])=>({value,label}))];
const validDate=(s:string)=>{if(!s)return true;if(!/^\d{4}-\d{2}-\d{2}$/.test(s)||s.startsWith('0000'))return false;const d=new Date(s+'T00:00:00Z');return !isNaN(d.getTime())&&d.toISOString().slice(0,10)===s};
const resultLink=(id:string)=><a href={'/app/executions?executionId='+encodeURIComponent(id)} className="cf-native-link">{id}</a>;
const PAGE_SIZE=20;
export default function ExecutionsView(){
 const nav=useNavigate(),location=useLocation();const detailId=new URLSearchParams(location.search).get('executionId')||'';function openDetail(id:string){nav('/app/executions?executionId='+encodeURIComponent(id))}
 const flowId=new URLSearchParams(location.search).get('flowId')||'';
 const [form,setForm]=useState<Filters>(initial);const [applied,setApplied]=useState<Filters>(initial);const [page,setPage]=useState(1);const [data,setData]=useState<Page>();const [stats,setStats]=useState<Stats>();
 const [busy,setBusy]=useState(false);const [error,setError]=useState('');const [statsError,setStatsError]=useState('');const [allowed,setAllowed]=useState(false);const [selected,setSelected]=useState<string[]>([]);
 const [batch,setBatch]=useState(false);const [checking,setChecking]=useState(false);const [checks,setChecks]=useState<Preflight[]>([]);const [report,setReport]=useState<Report[]>([]);const [batchError,setBatchError]=useState('');const [running,setRunning]=useState(false);const [confirmRun,setConfirmRun]=useState(false);
 const req=useRef<AbortController>();const mounted=useRef(false);const [detail,setDetail]=useState<Run>();const [detailData,setDetailData]=useState<Run>();const [detailError,setDetailError]=useState('');
 const load=useCallback(async(f:Filters,p:number)=>{
   req.current?.abort();const ctrl=new AbortController();req.current=ctrl;setBusy(true);setError('');
   try{const params={...Object.fromEntries(Object.entries(f).filter(([,v])=>v!=='')),page:p,limit:PAGE_SIZE,flowId:flowId||undefined};const {data:d}=await api.get<Page>('/crawler/executions',{params,signal:ctrl.signal,timeout:15000});if(d.code===0)throw new Error(d.message||'读取失败');if(!ctrl.signal.aborted)setData(d)}
   catch(e){if(!ctrl.signal.aborted){setData(undefined);setError(errorMessage(e))}}
   finally{if(!ctrl.signal.aborted)setBusy(false)}
 },[flowId]);
 const loadStats=useCallback((signal?:AbortSignal)=>{setStatsError('');return read<Stats>('/crawler/executions/stats',{days:7},signal).then(d=>{if(!signal?.aborted)setStats(d)}).catch(e=>{if(!signal?.aborted)setStatsError(errorMessage(e))})},[]);
 useEffect(()=>{mounted.current=true;const c=new AbortController();void canRun(c.signal).then(v=>{if(!c.signal.aborted)setAllowed(v)}).catch(()=>{});void loadStats(c.signal);return()=>{mounted.current=false;c.abort();req.current?.abort()}},[loadStats]);
 useEffect(()=>{void load(applied,page)},[applied,page,load]);
 useEffect(()=>{if(!detail)return;const c=new AbortController();setDetailData(undefined);setDetailError('');void read<Run>('/crawler/executions/'+encodeURIComponent(detail.id),undefined,c.signal).then(d=>{if(!c.signal.aborted)setDetailData(d)}).catch(e=>{if(!c.signal.aborted)setDetailError(errorMessage(e))});return()=>c.abort()},[detail]);
 function search(f=form){if(!validDate(f.from)||!validDate(f.to)||(f.from&&f.to&&f.from>f.to)){setError('请填写有效的 YYYY-MM-DD 日期，开始日期不得晚于结束日期。');return}for(const [min,max] of [['minDuration','maxDuration'],['minOutput','maxOutput']] as const){if([f[min],f[max]].some(v=>v!==''&&(!/^\d+$/.test(v)||!Number.isSafeInteger(Number(v))))||(f[min]!==''&&f[max]!==''&&Number(f[min])>Number(f[max]))){setError('耗时或输出行数范围无效，请填写非负整数且最小值不超过最大值。');return}}setApplied({...f});setPage(1)}
 const change=(k:keyof Filters,v:string)=>setForm(f=>({...f,[k]:v}));
 async function preflight(ids:string[]){
  if(!ids.length||ids.length>500)return;setBatch(true);setChecks([]);setReport([]);setChecking(true);setBatchError('');
  try{const list=await post<Preflight[]>('/crawler/executions/resume-selected/preflight',{ids});if(mounted.current){setChecks(list);setReport(list.map(x=>({id:x.id,flowName:x.flowName,status:x.eligible?'待确认':'不符合条件',message:x.message})))}}
  catch(e){if(mounted.current)setBatchError(errorMessage(e))}
  finally{if(mounted.current)setChecking(false)}
 }
 async function execute(){
  if(running)return;const ids=checks.filter(x=>x.eligible).map(x=>x.id);if(!ids.length)return;
  setConfirmRun(false);setRunning(true);setChecks([]);setBatchError('');
  try{const results=await post<Result[]>('/crawler/executions/resume-selected',{ids,mode:'from_failure'});if(!mounted.current)return;
   const byId=new Map(results.map(x=>[x.id,x]));setReport(prev=>prev.map(item=>{if(item.status!=='待确认')return item;const r=byId.get(item.id);const d=r?.response?.data;const ok=r?.response?.code===1&&d?.success===true&&!d.leaseLost&&d.checkpointConsumed!==false;return {...item,status:ok?'续跑成功':r?'续跑未确认完成':'状态待核对',message:ok?'完成，输出 '+(d?.outputCount??0)+' 行':r?.error||d?.error||d?.errors?.join('；')||r?.response?.message||'请检查结果后重试',newExecutionId:d?.executionId}}));void load(applied,page)}
  catch(e){if(mounted.current){setBatchError('请求未确认完成，请核对最新检查点和运行记录；不会自动重试。'+errorMessage(e));setReport(prev=>prev.map(r=>r.status==='待确认'?{...r,status:'状态待核对'}:r))}}
  finally{if(mounted.current)setRunning(false)}
 }
 function saveReport(){const url=URL.createObjectURL(new Blob([JSON.stringify(report,null,2)],{type:'application/json;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='crawler-resume-report.json';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
 const cols=[{title:'流程',dataIndex:'flowName',render:(v:string,r:Run)=><strong>{v||r.flowId}</strong>},{title:'输出',dataIndex:'outputCount',render:(v:number,r:Run)=><div>{num(v)} 行 <div className="cf-native-muted">{({SAVED:'已保存',TEMP:'临时试跑',FAILED:'保存失败',QUARANTINED:'未通过验收',TRUNCATED:'部分保存',EMPTY:'无输出',UNAVAILABLE:'历史明细不可用',LEGACY_TRIAL:'存量试跑待核查'} as Record<string,string>)[r.storageStatus||'']||r.storageStatus||''}</div></div>},
 {title:'状态',dataIndex:'status',render:(s:string)=><Tag color={statusColor(s)}>{statusLabels[s]||s}</Tag>},{title:'触发方式',dataIndex:'triggerType',render:(v:string)=>triggerLabels[v]||v||'—'},{title:'开始时间',dataIndex:'startTime'},{title:'耗时',dataIndex:'durationMs',render:(v:number)=>duration(v)},
 {title:'失败归因',render:(_:unknown,r:Run)=><span style={{color:'var(--semi-color-danger)'}}>{r.failureCategory?'【'+(categories[r.failureCategory]||r.failureCategory)+'】':''}{r.errorMessage||''}</span>},
 {title:'操作',render:(_:unknown,r:Run)=><div className="cf-native-actions"><Button size="small" onClick={()=>openDetail(r.id)}>详情</Button>{allowed&&r.hasCheckpoint&&<Button size="small" onClick={()=>preflight([r.id])}>续跑预检</Button>}<a className="cf-native-link" href={'/app/executions?executionId='+encodeURIComponent(r.id)}>完整结果 ↗</a></div>}];
 return <div className="cf-native-page"><div className="cf-native-head"><div><h1 className="cf-native-title">运行记录</h1><p className="cf-native-sub">历史执行、失败归因、筛选与安全批量续跑{flowId&&<> · 已按流程筛选 <a href="/app/executions">清除流程范围</a></>}</p></div><div className="cf-native-actions"><Button loading={busy} onClick={()=>{void load(applied,page);void loadStats()}}>刷新</Button></div></div>
 {statsError&&<Banner type="warning" description={'统计读取失败：'+statsError} closeIcon={null}/>}
 <div className="cf-native-metrics">{[['近 7 日执行',num(stats?.total)],['成功率',rate(stats?.successRate)],['失败次数',num(stats?.failed)],['平均耗时',duration(stats?.avgDurationMs)]].map(([k,v])=><Card key={k}><div className="cf-native-metric-label">{k}</div><strong className="cf-native-number">{v}</strong></Card>)}</div>
 <Card title="筛选记录"><form onSubmit={e=>{e.preventDefault();search()}} className="cf-native-filter">
 <label>流程名称<Input value={form.keyword} placeholder="搜索流程" onChange={v=>change('keyword',v)}/></label>
 <label>执行状态<Select style={{width:155}} optionList={opts(statusLabels,'全部状态')} value={form.status} onChange={v=>change('status',String(v??''))}/></label>
 <label>触发方式<Select style={{width:155}} optionList={opts(triggerLabels,'全部触发')} value={form.triggerType} onChange={v=>change('triggerType',String(v??''))}/></label>
 {([['from','开始日期'],['to','结束日期']] as const).map(([k,label])=><label key={k}>{label}<input type="date" className="cf-native-date" min="0001-01-01" max="9999-12-31" value={form[k]} onChange={e=>change(k,e.target.value)}/></label>)}
 {([['minDuration','最短耗时 ms'],['maxDuration','最长耗时 ms'],['minOutput','最少输出行'],['maxOutput','最多输出行']] as const).map(([k,label])=><label key={k}>{label}<input className="cf-native-date" style={{width:130,minWidth:0}} type="number" min="0" step="1" value={form[k]} onChange={e=>change(k,e.target.value)}/></label>)}
 <Button htmlType="submit" theme="solid">查询</Button><Button onClick={()=>{setForm(initial);search(initial)}}>重置</Button></form>
 <div className="cf-native-actions" style={{marginTop:16}}><span className="cf-native-muted">失败归因：</span>{stats?.byFailureCategory?.map(c=><Button theme={form.failureCategory===c.category?'solid':'light'} size="small" key={c.category} onClick={()=>{const f={...form,failureCategory:form.failureCategory===c.category?'':c.category};setForm(f);search(f)}}>{c.label||categories[c.category]||c.category} {c.count}</Button>)}</div></Card>
 {error&&<Banner type="warning" description={error} closeIcon={null}/>}
 <Card title="执行列表" headerExtraContent={<span className="cf-native-muted">已选 {selected.length} 条（跨页保留，最多 500 条）</span>}>
 <div className="cf-native-actions" style={{marginBottom:12}}><Button size="small" onClick={()=>setSelected(s=>Array.from(new Set([...s,...(data?.content??[]).map(r=>r.id)])).slice(0,500))}>选中当前页</Button><Button size="small" onClick={()=>setSelected([])}>清空选择</Button>{allowed&&<Button size="small" theme="solid" disabled={!selected.length} onClick={()=>preflight(selected)}>续跑已选记录</Button>}<Button size="small" disabled={busy} onClick={async()=>{try{const all:string[]=[];for(let p=1;p<=3;p++){const {data:r}=await api.get<Page>('/crawler/executions',{params:{...Object.fromEntries(Object.entries(applied).filter(([,v])=>v!=='')),page:p,limit:200,flowId:flowId||undefined}});if(r.totalElements>500)throw Error('最多选择 500 条，请缩小筛选范围');all.push(...r.content.map(x=>x.id));if(all.length>=r.totalElements)break;}setSelected(all)}catch(e){setError(errorMessage(e))}}}>跨页选择当前筛选</Button></div>
 <Spin spinning={busy}><div className="cf-native-table"><Table rowKey="id" columns={cols} dataSource={data?.content??[]} pagination={false} rowSelection={{selectedRowKeys:selected,onChange:keys=>setSelected(prev=>{const visible=new Set((data?.content??[]).map(r=>r.id));return Array.from(new Set([...prev.filter(k=>!visible.has(k)),...(keys??[]).map(String)])).slice(0,500)})}} empty={<div className="cf-native-empty">没有匹配的运行记录</div>}/></div></Spin>
 <div className="cf-native-actions" style={{marginTop:14}}><Button disabled={page<=1||busy} onClick={()=>setPage(p=>p-1)}>上一页</Button><span className="cf-native-muted">第 {page} 页 · 共 {data?.totalElements??'—'} 条</span><Button disabled={busy||!data||page*PAGE_SIZE>=data.totalElements} onClick={()=>setPage(p=>p+1)}>下一页</Button></div></Card>
 {detailId&&<ExecutionDetail key={detailId} id={detailId} onClose={()=>nav('/app/executions')}/>}
 <Modal title="运行详情" visible={!!detail} onCancel={()=>setDetail(undefined)} footer={<Button onClick={()=>setDetail(undefined)}>关闭</Button>} width={660}>{detailError&&<Banner type="warning" description={detailError} closeIcon={null}/>}<Spin spinning={!detailData&&!detailError}><dl>{Object.entries(detailData||detail||{}).filter(([k,v])=>['id','flowName','status','triggerType','startTime','durationMs','outputCount','storageStatus','savedCount','errorMessage'].includes(k)&&v!=null).map(([k,v])=><div key={k} className="cf-native-actions"><dt className="cf-native-muted" style={{minWidth:110}}>{({id:'执行编号',flowName:'流程名称',status:'状态',triggerType:'触发方式',startTime:'开始时间',durationMs:'耗时(ms)',outputCount:'输出行数',storageStatus:'存储状态',savedCount:'已保存行',errorMessage:'错误'} as Record<string,string>)[k]}</dt><dd style={{margin:0,overflowWrap:'anywhere'}}>{k==='status'?statusLabels[String(v)]||String(v):k==='triggerType'?triggerLabels[String(v)]||String(v):String(v)}</dd></div>)}</dl></Spin>{detail&&<p><a href={'/app/executions?executionId='+encodeURIComponent(detail.id)} className="cf-native-link">打开完整执行结果与日志 ↗</a></p>}</Modal>
 <Modal title="批量续跑预检与结果" visible={batch} onCancel={()=>{if(!checking&&!running)setBatch(false)}} closable={!checking&&!running} maskClosable={!checking&&!running} width="min(900px, 95vw)" footer={<div className="cf-native-actions"><Button disabled={checking||running} onClick={()=>setBatch(false)}>关闭</Button><Button disabled={!report.length||running} onClick={saveReport}>导出报告</Button>{checks.some(c=>c.eligible)&&<Button theme="solid" disabled={running||checking} onClick={()=>setConfirmRun(true)}>确认续跑 {checks.filter(c=>c.eligible).length} 条</Button>}{!checks.length&&!running&&report.some(r=>r.status!=='续跑成功')&&<Button onClick={()=>preflight(report.filter(r=>r.status!=='续跑成功').map(r=>r.id))}>重新预检未成功项</Button>}</div>}>
 <Spin spinning={checking||running}><p className="cf-native-sub">{checking?'正在只读检查记录，不占用检查点。':running?'正在提交续跑，请勿重复提交。':'共 '+report.length+' 条 · 可续跑 '+checks.filter(c=>c.eligible).length+' 条。实际执行时会重新校验。'}</p>{batchError&&<Banner type="warning" description={batchError} closeIcon={null}/>}<div className="cf-native-table"><Table rowKey="id" dataSource={report} pagination={{pageSize:15}} columns={[{title:'原执行记录',dataIndex:'id',render:(id:string)=>resultLink(id)},{title:'流程',dataIndex:'flowName'},{title:'预检 / 结果',dataIndex:'status'},{title:'原因',dataIndex:'message'},{title:'新执行记录',dataIndex:'newExecutionId',render:(id?:string)=>id?resultLink(id):'—'}]}/></div></Spin></Modal>
 <Modal title="确认真实续跑" visible={confirmRun} onCancel={()=>setConfirmRun(false)} onOk={execute} okText="确认执行"><p>将真实续跑 {checks.filter(c=>c.eligible).length} 条通过预检的任务。请确认后执行。</p></Modal>
 </div>
}

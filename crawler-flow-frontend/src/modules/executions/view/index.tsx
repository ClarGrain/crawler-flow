import {useCallback,useEffect,useMemo,useRef,useState} from 'react';
import {Banner,Button,Card,Input,Modal,Select,Spin,Table,Tag} from '@douyinfe/semi-ui';
import {api} from '../../../services/api';
import {read,post,canRun,errorMessage,statusColor,statusLabels,triggerLabels,duration,num,rate,storageSummary} from '../../../services/operational';
import '../../operational.css';
import ExecutionDetail from './ExecutionDetail';
import {Cell,useCan} from '../../shared/workbench';
import {useNavigate,useLocation} from 'react-router-dom';
type Run={id:string;flowId?:string;flowName:string;status:string;startTime?:string;durationMs?:number;triggerType?:string;outputCount?:number;storageStatus?:string;savedCount?:number;hasCheckpoint?:boolean;failureCategory?:string;errorMessage?:string};
type Page={content:Run[];totalElements:number;code?:number;message?:string};
type Stats={total?:number;successRate?:number;avgDurationMs?:number;failed?:number;byFailureCategory?:{category:string;label:string;count:number}[]};
type Filters={keyword:string;status:string;triggerType:string;from:string;to:string;minDuration:string;maxDuration:string;minOutput:string;maxOutput:string;failureCategory:string};
type Preflight={id:string;flowName?:string;eligible:boolean;message?:string};
type Result={id:string;error?:string;response?:{code:number;message?:string;data?:{success?:boolean;leaseLost?:boolean;checkpointConsumed?:boolean;outputCount?:number;error?:string;errors?:string[];executionId?:string}}};
type Report={id:string;flowName?:string;status:string;message?:string;newExecutionId?:string};
const categories:Record<string,string>={DATA_QUALITY:'数据质量验收未通过',OUTPUT_STORAGE:'结果保存失败',LOGIN_EXPIRED:'登录失效',BLOCKED_RATE_LIMIT:'被封/限流',SELECTOR_BROKEN:'选择器失效',NETWORK:'网络',OTHER:'其他'};
const initial:Filters={keyword:'',status:'',triggerType:'',from:'',to:'',minDuration:'',maxDuration:'',minOutput:'',maxOutput:'',failureCategory:''};
const opts=(x:Record<string,string>,all:string)=>[{label:all,value:''},...Object.entries(x).map(([value,label])=>({value,label}))];
const validDate=(s:string)=>{if(!s)return true;if(!/^\d{4}-\d{2}-\d{2}$/.test(s)||s.startsWith('0000'))return false;const d=new Date(s+'T00:00:00Z');return !isNaN(d.getTime())&&d.toISOString().slice(0,10)===s};
const inProgress=['RUNNING','QUEUED','PAUSED'];
const filtersFromSearch=(query:URLSearchParams)=>Object.fromEntries(Object.keys(initial).map(k=>[k,query.get(k)??''])) as Filters;
function invalidFilters(f:Filters){
 if(!validDate(f.from)||!validDate(f.to)||(f.from&&f.to&&f.from>f.to))return '请填写有效的 YYYY-MM-DD 日期，开始日期不得晚于结束日期。';
 for(const [min,max] of [['minDuration','maxDuration'],['minOutput','maxOutput']] as const){
  if([f[min],f[max]].some(v=>v!==''&&(!/^\d+$/.test(v)||!Number.isSafeInteger(Number(v))||(min==='minOutput'&&Number(v)>2147483647)))||(f[min]!==''&&f[max]!==''&&Number(f[min])>Number(f[max])))return '耗时或输出行数范围无效，请填写非负整数且最小值不超过最大值。';
 }
 return '';
}
const PAGE_SIZE=20;
function trialLimit(run:Run){
 const match=run.triggerType==='TEST'&&run.errorMessage?.match(/已达单次运行请求总量上限\s*(\d+)，安全试跑停止抓取（试跑硬上限不可调高）/);
 return match?Number(match[1]):null;
}
function failureLabel(run:Run){return run.failureCategory?(categories[run.failureCategory]||run.failureCategory):'未分类'}
export default function ExecutionsView(){
 const nav=useNavigate(),location=useLocation(),query=new URLSearchParams(location.search);
 const detailId=query.get('executionId')||(/^#execution=([a-f0-9]{32})$/i.exec(location.hash)?.[1]??'');
 const flowId=query.get('flowId')||'',filterKey=JSON.stringify(filtersFromSearch(query)),applied=useMemo(()=>JSON.parse(filterKey) as Filters,[filterKey]);
 const rawPage=Number(query.get('page')??1),page=Number.isSafeInteger(rawPage)&&rawPage>0?rawPage:1;
 function changeQuery(update:(q:URLSearchParams)=>void,replace=false){const next=new URLSearchParams(location.search);update(next);nav({pathname:location.pathname,search:next.toString()?'?'+next.toString():'',hash:''},{replace})}
 const canTrace=useCan('trace');
 function openDetail(id:string,tab=''){changeQuery(q=>{q.set('executionId',id);if(tab)q.set('detailTab',tab);else q.delete('detailTab')})}
 function closeDetail(){changeQuery(q=>{q.delete('executionId');q.delete('detailTab')},true)}
 function resultLink(id:string){const q=new URLSearchParams(location.search);q.set('executionId',id);return <a href={'/app/executions?'+q.toString()} className="cf-native-link" title={id}>{id}</a>}
 function setPage(p:number){changeQuery(q=>{if(p>1)q.set('page',String(p));else q.delete('page')},true)}
 const [form,setForm]=useState<Filters>(applied);const [data,setData]=useState<Page>();const [stats,setStats]=useState<Stats>();
 const [busy,setBusy]=useState(false);const [error,setError]=useState('');const [statsError,setStatsError]=useState('');const [allowed,setAllowed]=useState(false);const [selected,setSelected]=useState<string[]>([]);
 const [failureDetail,setFailureDetail]=useState<Run>();const [copyStatus,setCopyStatus]=useState('');
 const [batch,setBatch]=useState(false);const [checking,setChecking]=useState(false);const [checks,setChecks]=useState<Preflight[]>([]);const [report,setReport]=useState<Report[]>([]);const [batchError,setBatchError]=useState('');const [running,setRunning]=useState(false);const [confirmRun,setConfirmRun]=useState(false);
 const req=useRef<AbortController>();const mounted=useRef(false),loadedScope=useRef('');
 const load=useCallback(async(f:Filters,p:number)=>{
   req.current?.abort();const ctrl=new AbortController();req.current=ctrl;
   const invalid=invalidFilters(f),scope=JSON.stringify([flowId,f,p]);
   if(loadedScope.current!==scope){setData(undefined);loadedScope.current=scope}
   if(invalid){setBusy(false);setError(invalid);return}
   setBusy(true);setError('');
   try{const params={...Object.fromEntries(Object.entries(f).filter(([,v])=>v!=='')),page:p,limit:PAGE_SIZE,flowId:flowId||undefined};const {data:d}=await api.get<Page>('/crawler/executions',{params,signal:ctrl.signal,timeout:15000});if(d.code===0||!Array.isArray(d.content)||typeof d.totalElements!=='number')throw new Error(d.message||'运行记录响应无效');if(!ctrl.signal.aborted)setData(d)}
   catch(e){if(!ctrl.signal.aborted)setError(errorMessage(e))}
   finally{if(!ctrl.signal.aborted)setBusy(false)}
 },[flowId]);
 const loadStats=useCallback((signal?:AbortSignal)=>{setStatsError('');return read<Stats>('/crawler/executions/stats',{days:7,...(flowId?{flowId}:{})},signal).then(d=>{if(!signal?.aborted)setStats(d)}).catch(e=>{if(!signal?.aborted)setStatsError(errorMessage(e))})},[flowId]);
 useEffect(()=>{mounted.current=true;const c=new AbortController();void canRun(c.signal).then(v=>{if(!c.signal.aborted)setAllowed(v)}).catch(()=>{});return()=>{mounted.current=false;c.abort();req.current?.abort()}},[]);
 useEffect(()=>{setStats(undefined);const c=new AbortController();void loadStats(c.signal);return()=>c.abort()},[loadStats]);
 useEffect(()=>{setForm(applied)},[applied]);
 useEffect(()=>{setSelected([])},[applied,flowId]); // reset selections only when the filter changes
 useEffect(()=>{void load(applied,page);return()=>req.current?.abort()},[applied,page,load]);
 const hasActive=data?.content?.some(r=>inProgress.includes(r.status))||inProgress.includes(applied.status);
 useEffect(()=>{if(!hasActive)return;const timer=setInterval(()=>{if(!document.hidden&&!busy)void load(applied,page)},3000);return()=>clearInterval(timer)},[hasActive,busy,applied,page,load]);
 function search(f=form){const invalid=invalidFilters(f);if(invalid){setError(invalid);return}if(JSON.stringify(f)===filterKey&&page===1){void load(f,1);return}changeQuery(q=>{for(const [k,v] of Object.entries(f)){if(v)q.set(k,v);else q.delete(k)}q.delete('page')},true)}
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
 const cols=[
 {title:'流程',dataIndex:'flowName',width:224,render:(v:string,r:Run)=><strong className="cf-record-name" title={v||r.flowId||'未命名流程'}>{v||r.flowId||'未命名流程'}</strong>},
 {title:'输出结果',dataIndex:'outputCount',width:176,render:(v:number,r:Run)=><div className="cf-execution-output-cell"><Button className="cf-execution-result-link" size="small" theme="borderless" onClick={()=>openDetail(r.id,'outputs')}>查看结果 <span>{num(v)} 行</span></Button><div className="cf-native-muted">{storageSummary(r.storageStatus,r.savedCount)}</div></div>},
 {title:'状态',dataIndex:'status',width:88,render:(s:string)=><Tag color={statusColor(s)}>{statusLabels[s]||s}</Tag>},
 {title:'触发方式',dataIndex:'triggerType',width:110,render:(v:string)=>triggerLabels[v]||v||'—'},
 {title:'开始时间',dataIndex:'startTime',width:180,render:(v:string)=><time className="cf-inline-value" title={v}>{v||'—'}</time>},
 {title:'耗时',dataIndex:'durationMs',width:104,render:(v:number)=><span className="cf-inline-value">{duration(v)}</span>},
 {title:'失败归因',key:'failure',width:232,render:(_:unknown,r:Run)=>{
  if(!r.failureCategory&&!r.errorMessage)return <span className="cf-native-muted">—</span>;
  const limit=trialLimit(r);
  return <div className="cf-execution-failure"><span className="cf-record-error" title={r.errorMessage||failureLabel(r)}>{limit!=null?'安全试跑 · 请求达到 '+limit+' 次上限':r.failureCategory?'【'+failureLabel(r)+'】'+(r.errorMessage||''):r.errorMessage}</span>{r.errorMessage&&<Button size="small" theme="borderless" onClick={()=>{setCopyStatus('');setFailureDetail(r)}}>查看失败详情</Button>}</div>
 }},
 {title:'操作',key:'actions',width:188,render:(_:unknown,r:Run)=><div className="cf-native-actions"><Button size="small" onClick={()=>openDetail(r.id,'overview')}>详情</Button>{canTrace&&<Button size="small" theme="borderless" onClick={()=>openDetail(r.id,'requests')}>请求日志</Button>}{allowed&&r.hasCheckpoint&&<Button size="small" onClick={()=>preflight([r.id])}>续跑预检</Button>}<Button size="small" theme="borderless" onClick={()=>openDetail(r.id,'progress')}>节点与明细</Button></div>}
 ];
 return <div className="cf-native-page"><div className="cf-native-head"><div><h1 className="cf-native-title">运行记录</h1><p className="cf-native-sub">历史执行、失败归因、筛选与安全批量续跑{flowId&&<> · 已按流程筛选 <Button size="small" theme="borderless" onClick={()=>changeQuery(q=>{q.delete('flowId');q.delete('page')},true)}>清除流程范围</Button></>}</p></div><div className="cf-native-actions"><Button loading={busy} onClick={()=>{void load(applied,page);void loadStats()}}>刷新</Button></div></div>
 {statsError&&<Banner type="warning" description={'统计读取失败：'+statsError} closeIcon={null}/>}
 <div className="cf-native-metrics">{[[flowId?'当前流程 · 近 7 日执行':'近 7 日执行',num(stats?.total)],['成功率',rate(stats?.successRate)],['失败次数',num(stats?.failed)],['平均耗时',duration(stats?.avgDurationMs)]].map(([k,v])=><Card key={k}><div className="cf-native-metric-label">{k}</div><strong className="cf-native-number">{v}</strong></Card>)}</div>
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
 <Spin spinning={busy}><div className="cf-native-table cf-fixed-record-table cf-execution-list"><Table rowKey="id" columns={cols} dataSource={data?.content??[]} pagination={false} rowSelection={{width:44,selectedRowKeys:selected,onChange:keys=>setSelected(prev=>{const visible=new Set((data?.content??[]).map(r=>r.id));return Array.from(new Set([...prev.filter(k=>!visible.has(k)),...(keys??[]).map(String)])).slice(0,500)})}} empty={<div className="cf-native-empty">没有匹配的运行记录</div>}/></div></Spin>
 <div className="cf-native-actions" style={{marginTop:14}}><Button disabled={page<=1||busy} onClick={()=>setPage(page-1)}>上一页</Button><span className="cf-native-muted">第 {page} 页 · 共 {data?.totalElements??'—'} 条</span><Button disabled={busy||!data||page*PAGE_SIZE>=data.totalElements} onClick={()=>setPage(page+1)}>下一页</Button></div></Card>
 {detailId&&<ExecutionDetail key={detailId} id={detailId} initialTab={query.get('detailTab')??'outputs'} onClose={closeDetail} onTabChange={tab=>changeQuery(q=>{q.set('executionId',detailId);q.set('detailTab',tab)},true)}/>}
 <Modal title="批量续跑预检与结果" visible={batch} onCancel={()=>{if(!checking&&!running)setBatch(false)}} closable={!checking&&!running} maskClosable={!checking&&!running} width="min(900px, 95vw)" footer={<div className="cf-native-actions"><Button disabled={checking||running} onClick={()=>setBatch(false)}>关闭</Button><Button disabled={!report.length||running} onClick={saveReport}>导出报告</Button>{checks.some(c=>c.eligible)&&<Button theme="solid" disabled={running||checking} onClick={()=>setConfirmRun(true)}>确认续跑 {checks.filter(c=>c.eligible).length} 条</Button>}{!checks.length&&!running&&report.some(r=>r.status!=='续跑成功')&&<Button onClick={()=>preflight(report.filter(r=>r.status!=='续跑成功').map(r=>r.id))}>重新预检未成功项</Button>}</div>}>
 <Spin spinning={checking||running}><p className="cf-native-sub">{checking?'正在只读检查记录，不占用检查点。':running?'正在提交续跑，请勿重复提交。':'共 '+report.length+' 条 · 可续跑 '+checks.filter(c=>c.eligible).length+' 条。实际执行时会重新校验。'}</p>{batchError&&<Banner type="warning" description={batchError} closeIcon={null}/>}<div className="cf-native-table cf-fixed-record-table cf-execution-batch"><Table rowKey="id" dataSource={report} pagination={{pageSize:15}} columns={[{title:'原执行记录',dataIndex:'id',width:145,render:(id:string)=>resultLink(id)},{title:'流程',dataIndex:'flowName',width:180,render:(v:string)=><strong className="cf-record-name" title={v}>{v||'—'}</strong>},{title:'预检 / 结果',dataIndex:'status',width:125,render:(v:string)=><Cell v={v}/>},{title:'原因',dataIndex:'message',width:280,render:(v:string)=><Cell v={v}/>},{title:'新执行记录',dataIndex:'newExecutionId',width:145,render:(id?:string)=>id?resultLink(id):'—'}]}/></div></Spin></Modal>

 <Modal title="失败归因详情" visible={!!failureDetail} onCancel={()=>setFailureDetail(undefined)} width="min(700px, 94vw)" footer={<div className="cf-native-actions">{copyStatus&&<span role="status" className="cf-native-muted">{copyStatus}</span>}<Button disabled={!failureDetail?.errorMessage} onClick={async()=>{try{await navigator.clipboard.writeText(failureDetail?.errorMessage||'');setCopyStatus('已复制错误')}catch{setCopyStatus('复制失败，请选择原文手动复制。')}}}>复制错误</Button><Button theme="solid" onClick={()=>setFailureDetail(undefined)}>关闭</Button></div>}>
 {failureDetail&&<div className="cf-execution-failure-detail"><div className="cf-native-actions"><Tag color={statusColor(failureDetail.status)}>{statusLabels[failureDetail.status]||failureDetail.status}</Tag><Tag>{failureLabel(failureDetail)}</Tag><span className="cf-native-muted">{triggerLabels[failureDetail.triggerType||'']||failureDetail.triggerType||'—'}</span></div><p className="cf-native-sub">{failureDetail.flowName||failureDetail.flowId||'未命名流程'}</p>{trialLimit(failureDetail)!=null&&<Banner type="warning" closeIcon={null} description={'此记录包含安全试跑的 '+trialLimit(failureDetail)+' 次请求上限提示。硬上限不可调高；需要完整数据时，请在确认影响后使用正式运行。'}/>}<pre className="cf-native-pre">{failureDetail.errorMessage||'暂无错误原文'}</pre></div>}
 </Modal>
 <Modal title="确认真实续跑" visible={confirmRun} onCancel={()=>setConfirmRun(false)} onOk={execute} okText="确认执行"><p>将真实续跑 {checks.filter(c=>c.eligible).length} 条通过预检的任务。请确认后执行。</p></Modal>
 </div>
}

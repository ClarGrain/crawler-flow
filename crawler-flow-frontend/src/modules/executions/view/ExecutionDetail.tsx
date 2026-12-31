import {useEffect,useRef,useState} from 'react';
import {Button,Tag,Modal} from '@douyinfe/semi-ui';
import {useNavigate} from 'react-router-dom';
import {Panel,Grid,Metrics,Code,Status,Refresh,TextButton,useResource,useOperation,useCan,useAdmin,mutate,fmtTime,type Row} from '../../shared/workbench';
import {duration,statusColor,statusLabels,storageSummary,triggerLabels} from '../../../services/operational';

const active=(s:string)=>['RUNNING','QUEUED','PAUSED'].includes(s);
function parse(raw:unknown){if(typeof raw!=='string')return raw;try{return JSON.parse(raw)}catch{return raw}}
const percent=(v:unknown)=>typeof v==='number'&&Number.isFinite(v)?(v<=1?v*100:v).toFixed(1)+'%':'—';
function QualityReport({raw}:{raw:unknown}){
 const quality=parse(raw);
 if(!quality||typeof quality!=='object')return raw?<Code value={raw}/>:<p>暂无质量报告。</p>;
 const fields=Array.isArray(quality.fields)?quality.fields:[];
 return <><Metrics items={[{label:'输出行数',value:quality.rowCount??'—'},{label:'字段数',value:quality.fieldCount??fields.length},{label:'重复率',value:percent(quality.duplicateRate)}]}/>
  <Grid rows={fields} rowKey="name" columns={[{key:'name',label:'字段'},{key:'emptyRate',label:'空值率',render:r=>percent(r.emptyRate)},{key:'distinctCount',label:'不同值'},{key:'topValues',label:'Top 值',render:r=>Array.isArray(r.topValues)?r.topValues.map((t:Row,i:number)=><div key={i} style={{overflowWrap:'anywhere'}}>{String(t.value??'(空)')} ×{t.count??'—'}</div>):'—'}]} empty="无字段级质量数据"/>
  <details><summary>原始质量报告 JSON</summary><Code value={quality}/></details></>;
}

export default function ExecutionDetail({id,onClose,initialTab='outputs'}:{id:string;onClose:()=>void;initialTab?:string}){
 const base='/crawler/executions/'+encodeURIComponent(id),record=useResource<Row>(base,{},2500),nav=useNavigate(),canTrace=useCan('trace'),canExport=useCan('export'),canRun=useCan('run'),admin=useAdmin();
 const op=useOperation(record.reload);
 const [tab,setTab]=useState(initialTab==='requests'&&canTrace?'requests':'outputs'),[page,setPage]=useState(0),[cursors,setCursors]=useState<string[]>(['']),[requestPage,setRequestPage]=useState(1),[selected,setSelected]=useState(''),[legacyPage,setLegacyPage]=useState(1),[nodePage,setNodePage]=useState(1),[resume,setResume]=useState<Row|null>(null);
 const state=record.data??{},storage=state.storageStatus,ready=!!record.data&&!active(state.status),trial=storage==='TEMP',legacy=storage==='LEGACY_TRIAL';
 const output=useResource<Row>(ready&&tab==='outputs'&&!trial&&!legacy?base+'/outputs':undefined,{limit:20,cursor:cursors[page]||undefined});
 const trialRows=useResource<Row[]>(ready&&trial&&tab==='outputs'?'/crawler/trials/'+encodeURIComponent(id)+'/preview':undefined);
 const legacyRows=useResource<Row>(ready&&legacy&&tab==='outputs'?'/crawler/trials/legacy/'+encodeURIComponent(id):undefined,{page:legacyPage});
 const progress=useResource<Row>(tab==='progress'?base+'/progress':undefined,{},tab==='progress'&&active(state.status)?2000:0);
 const requests=useResource<Row>(canTrace&&tab==='requests'?base+'/requests':undefined,{page:requestPage,limit:20});
 const request=useResource<Row>(canTrace&&tab==='requests'&&selected?base+'/requests/'+encodeURIComponent(selected):undefined);
 const checkpoint=useResource<Row>(state.hasCheckpoint&&tab==='checkpoint'?base+'/checkpoint':undefined);
 const [format,setFormat]=useState('body');
 useEffect(()=>setFormat('body'),[selected]);
 useEffect(()=>{if(tab==='progress')progress.reload()},[state.status,tab]); // reload final progress once execution completes
 // Cursor snapshots exclude the current DB second. A freshly finished execution may
 // already have saved rows, but its first snapshot still excludes them. Retry without
 // changing cursors, and distinguish that transient condition from genuinely missing output.
 const retry=useRef(0);
 const delayed=page===0&&ready&&!trial&&!legacy&&!!output.data&&Number(state.savedCount??0)>Number(output.data.total??0);
 useEffect(()=>{
   if(!delayed){retry.current=0;return}
   if(retry.current>=2)return;
   const timer=setTimeout(()=>{retry.current++;output.reload()},1400);
   return()=>clearTimeout(timer);
 },[delayed,output.data,output.reload]);
 const rows:Row[]=trial?trialRows.data??[]:legacy?legacyRows.data?.rows??[]:output.data?.rows??[];
 const fields=[...new Set(rows.flatMap((r:Row)=>Object.keys(r)))];
 const rowStart=(legacy?legacyPage-1:page)*(legacy?50:20);
 const fullRefresh=()=>{retry.current=0;record.reload();output.reload();trialRows.reload();legacyRows.reload();progress.reload();requests.reload();request.reload();checkpoint.reload()};
 const dataCenter=(hash='')=>nav('/app/data-center?flowId='+encodeURIComponent(state.flowId)+(hash?'':'&executionId='+encodeURIComponent(id))+hash);
 const timingRaw=progress.data?.nodeTimings??parse(state.nodeTimingsJson),timings:Row[]=Array.isArray(timingRaw)?timingRaw:[];
 const maxTiming=Math.max(1,...timings.map(r=>Number(r.durationMs||0)));
 const controlLabels:Record<string,string>={pause:'暂停',unpause:'恢复',cancel:'取消执行'};
 const requestRows=requests.data?.rows??[];
 const exportCap=Number(state.savedCount??output.data?.total??0)>10000;
 return <Modal title={'执行详情 · '+(state.flowName??id)} visible onCancel={onClose} width="min(1120px, 95vw)" footer={<Button onClick={onClose}>关闭</Button>}><div className="cf-complete-page">
  <Status error={record.error||op.error} message={op.message} loading={record.loading&&!record.data}/>
  <div className="cf-complete-actions">
    <Tag color={statusColor(state.status)}>{statusLabels[state.status]??state.status??'读取中'}</Tag>
    {storageSummary(storage,state.savedCount)&&<Tag>{storageSummary(storage,state.savedCount)}</Tag>}
    <Refresh onClick={fullRefresh}/>
    {state.flowId&&<><Button onClick={()=>nav('/app/editor?id='+encodeURIComponent(state.flowId)+'&executionId='+encodeURIComponent(id))}>画布回放</Button><Button onClick={()=>dataCenter()}>数据中心</Button></>}
    {canRun&&active(state.status)&&(state.status==='QUEUED'?['cancel']:state.status==='PAUSED'?['unpause','cancel']:['pause','cancel']).map(action=><Button key={action} disabled={!!op.busy} type={action==='cancel'?'danger':'primary'} onClick={()=>{if(confirm('确认'+controlLabels[action]+'此任务？'))void op.run(action,()=>mutate(base+'/'+action),action==='cancel'?'已发送取消请求':'操作已受理')}}>{controlLabels[action]}</Button>)}
  </div>
  <Metrics items={[{label:'输出行数',value:state.outputCount??'—'},{label:trial||legacy?'正式已保存':'已保存',value:state.savedCount??'—'},{label:'运行耗时',value:duration(state.durationMs)},{label:'触发方式',value:triggerLabels[state.triggerType]??state.triggerType??'—'},{label:'开始时间',value:fmtTime(state.startTime)},{label:'结束时间',value:fmtTime(state.endTime??state.finishTime)}]}/>
  {state.errorMessage&&<Status error={(state.failureCategory?'失败归因 '+state.failureCategory+'：':'')+state.errorMessage}/>}
  <div className="cf-complete-actions">{[['outputs','输出结果'],['progress','节点与增量明细'],...(canTrace?[['requests','请求日志']]:[]),...(state.hasCheckpoint?[['checkpoint','断点续跑']]:[]),['quality','质量报告']].map(([key,label])=><Button key={key} theme={tab===key?'solid':'light'} onClick={()=>setTab(key)}>{label}</Button>)}</div>
  {tab==='outputs'&&<Panel title="输出明细">
   {!ready?<p>{record.data?'任务排队或运行中，将自动更新状态。':'正在读取执行详情。'}</p>:<>
   <Status error={output.error||trialRows.error||legacyRows.error} loading={output.loading||trialRows.loading||legacyRows.loading}/>
   {trial&&<><Tag color="orange">临时试跑，尚未进入正式数据中心</Tag>{canRun&&<Button disabled={!!op.busy} onClick={()=>{if(confirm('验收并转为正式数据？'))void op.run('promote',()=>mutate('/crawler/trials/promote',undefined,{trialId:id}),'已转正式数据集')}}>转正式数据集</Button>}</>}
   {legacy&&<><Tag color="orange">存量试跑（待管理员核查）</Tag><p>原始行 {legacyRows.data?.savedRows??'—'} / 记录输出 {legacyRows.data?.expectedRows??'—'}</p>{legacyRows.data&&!legacyRows.data.eligible&&<p>原始数据与记录不一致、执行未成功或超出保存上限，暂不可恢复。原始明细仍可查看。</p>}
    {admin&&<Button disabled={!legacyRows.data?.eligible||!!op.busy||legacyRows.loading} onClick={()=>{if(confirm('确认恢复 '+legacyRows.data?.savedRows+' 行原始结果为正式数据？原行不会重写。'))void op.run('restore',()=>mutate('/crawler/trials/legacy/'+encodeURIComponent(id)+'/restore',{confirm:true,expectedRows:legacyRows.data?.savedRows}),'已恢复正式数据')}}>管理员确认恢复</Button>}</>}
   {storage==='QUARANTINED'&&state.flowId&&<Button onClick={()=>dataCenter('#quality')}>查看质量验收与隔离记录</Button>}
   <Grid rows={rows.map((r:Row,i:number)=>({rowNo:rowStart+i+1,data:r}))} rowKey="rowNo" columns={[{key:'rowNo',label:'序号'},...fields.map((key,i)=>({key:'field_'+i,label:key,render:(r:Row)=>{const value=r.data[key],t=value==null?'—':typeof value==='object'?JSON.stringify(value,null,2):String(value);return t.length>140?<details><summary>{t.slice(0,80)}…</summary>{t}</details>:t}}))]} empty={output.loading||trialRows.loading||legacyRows.loading||delayed?'输出明细快照正在读取，可稍后刷新':state.outputCount>0?'本次运行有输出，但明细未保存、已清理或受当前存储策略限制；可刷新重试':'本次运行无输出'}/>
   {legacy?<div className="cf-complete-actions"><span>第 {legacyPage} 页，共 {legacyRows.data?.savedRows??'—'} 行</span><Button disabled={legacyPage===1||legacyRows.loading} onClick={()=>setLegacyPage(p=>p-1)}>上一页</Button><Button disabled={legacyRows.loading||legacyPage*50>=(legacyRows.data?.savedRows??0)} onClick={()=>setLegacyPage(p=>p+1)}>下一页</Button></div>:!trial&&<><div className="cf-complete-actions"><span>快照共 {output.data?.total??'—'} 行 · 第 {page+1} 页{rows.length?'（'+(rowStart+1)+'–'+(rowStart+rows.length)+' 行）':''}</span>
    <Button disabled={page===0||output.loading} onClick={()=>setPage(p=>p-1)}>上一页</Button><Button disabled={output.loading||!output.data?.nextCursor} onClick={()=>{setCursors(c=>{const n=[...c];n[page+1]=output.data?.nextCursor??'';return n});setPage(p=>p+1)}}>下一页</Button>
    {canExport&&rows.length>0&&<><a href={base+'/outputs.csv'}>下载 CSV</a><a href={base+'/outputs.jsonl'}>下载 JSONL</a><a href={base+'/outputs?limit=100'} target="_blank" rel="noopener noreferrer">输出 JSON（前100行）</a></>}</div>
    {canExport&&exportCap&&<p>此下载接口最多导出 10,000 行。需要全部数据请在数据中心使用异步导出。</p>}</>}
  </>}</Panel>}
  {tab==='progress'&&<Panel title="执行节点与增量快照">
   <Status error={progress.error} loading={progress.loading&&!progress.data}/>
   <p>{statusLabels[progress.data?.state]??progress.data?.state??state.status} · 已输出 {progress.data?.outputCount??state.outputCount??'—'} 行</p>
   {progress.data?.nodeName&&<p>当前节点：{progress.data.nodeName}</p>}
   <Metrics items={[{label:'已完成节点',value:progress.data?.completedNodes??'—'},{label:'成功节点次数',value:progress.data?.successCount??'—'},{label:'失败节点次数',value:progress.data?.failureCount??'—'}]}/>
   <Grid rows={timings.slice((nodePage-1)*50,nodePage*50)} columns={[{key:'nodeName',label:'节点',render:r=>r.nodeName??r.name??r.nodeId},{key:'status',label:'状态',render:r=>statusLabels[r.status]??r.status},{key:'durationMs',label:'耗时瀑布',render:r=><><progress max={maxTiming} value={r.durationMs??0}/> {duration(r.durationMs)}</>}]}/>
   <div className="cf-complete-actions">节点记录共 {timings.length} 次 · 第 {nodePage} / {Math.max(1,Math.ceil(timings.length/50))} 页 <Button disabled={nodePage===1} onClick={()=>setNodePage(p=>p-1)}>上一页</Button><Button disabled={nodePage*50>=timings.length} onClick={()=>setNodePage(p=>p+1)}>下一页</Button></div>
   {progress.data?.loops!=null&&<details><summary>循环进度</summary><Code value={progress.data.loops}/></details>}
   <h4>前 {progress.data?.previewLimit??100} 行增量预览</h4><Code value={progress.data?.preview??[]}/>
   {state.snapshotHtml&&<details open><summary>失败页面快照（响应 HTML 截断，纯文本）</summary><Code value={state.snapshotHtml}/></details>}
  </Panel>}
  {tab==='requests'&&canTrace&&<Panel title="请求日志（脱敏、不会执行捕获脚本）">
   <Status error={requests.error||request.error} loading={requests.loading&&!requests.data}/>
   <Grid rows={requestRows} columns={[{key:'method',label:'方法'},{key:'statusCode',label:'HTTP 状态'},{key:'nodeName',label:'节点',render:r=>(r.nodeName??r.nodeId??'—')+' · 第 '+(r.attempt??'—')+' 次'},{key:'url',label:'请求地址'},{key:'startedAt',label:'开始时间',render:r=>fmtTime(r.startedAt)},{key:'durationMs',label:'耗时',render:r=>duration(r.durationMs)},{key:'errorMessage',label:'错误'},{key:'actions',label:'操作',render:r=><TextButton onClick={()=>setSelected(r.id)}>详情</TextButton>}]}/>
   <div className="cf-complete-actions">共 {requests.data?.total??'—'} 条 · 第 {requestPage} 页 <Button disabled={requestPage===1} onClick={()=>{setSelected('');setRequestPage(n=>n-1)}}>上一页</Button><Button disabled={requestPage*20>=(requests.data?.total??0)} onClick={()=>{setSelected('');setRequestPage(n=>n+1)}}>下一页</Button></div>
   {request.data&&<><p>{request.data.method} {request.data.url} · {request.data.statusCode} · {duration(request.data.durationMs)}</p><p>{request.data.nodeName??request.data.nodeId} · {request.data.nodeShape??''} · 第 {request.data.attempt??'—'} 次 · {fmtTime(request.data.startedAt)}</p>
    {request.data.errorMessage&&<Status error={request.data.errorMessage}/>}
    <div className="cf-complete-actions"><Button onClick={()=>setFormat('body')} theme={format==='body'?'solid':'light'}>响应正文</Button><Button onClick={()=>setFormat('json')} theme={format==='json'?'solid':'light'}>格式化 JSON</Button></div>
    <Code value={format==='json'?parse(request.data.responseBody):request.data.responseBody??'无响应正文'}/>{Number(request.data.bodyTruncated)>0&&<p>响应内容已截断。</p>}</>}
  </Panel>}
  {tab==='checkpoint'&&<Panel title="检查点"><Status error={checkpoint.error}/>{checkpoint.data&&<Code value={checkpoint.data}/>}<div className="cf-complete-actions">{canRun&&[['from_failure','断点续跑'],['retry_failed_queue','重跑失败队列'],['restart','完整重跑']].map(([mode,label])=><Button key={mode} disabled={!!op.busy||!checkpoint.data||checkpoint.data.status&&checkpoint.data.status!=='READY'} onClick={()=>{if(!confirm(label+'可能重新执行外部操作，确认继续？'))return;void op.run('resume',async()=>{const r=await mutate<Row>(base+'/resume',{mode});setResume(r);checkpoint.reload();if(r.success!==true||r.leaseLost||r.checkpointConsumed===false)throw Error(r.error||'续跑尚未确认成功，请核对记录');return r},'续跑完成')}}>{label}</Button>)}</div>{resume&&<Code value={resume}/>}</Panel>}
  {tab==='quality'&&<Panel title="执行质量报告"><QualityReport raw={state.qualityJson}/></Panel>}
 </div></Modal>
}

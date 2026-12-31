import {confirmDialog} from '../../../services/dialog';
import {useEffect,useRef,useState,type ReactNode} from 'react';
import {Button,Tag,SideSheet} from '@douyinfe/semi-ui';
import {useNavigate} from 'react-router-dom';
import {Grid,Code,Status,useResource,useOperation,useCan,useAdmin,mutate,fmtTime,type Row} from '../../shared/workbench';
import {duration,num,statusColor,statusLabels,storageSummary,triggerLabels} from '../../../services/operational';

import './execution-detail.css';
const titles:Record<string,string>={overview:'概览',outputs:'输出结果',progress:'节点与增量明细',requests:'请求日志',quality:'质量报告',checkpoint:'检查点与续跑'};
const failureNames:Record<string,string>={DATA_QUALITY:'数据质量验收未通过',OUTPUT_STORAGE:'结果保存失败',LOGIN_EXPIRED:'登录失效',BLOCKED_RATE_LIMIT:'被封/限流',SELECTOR_BROKEN:'选择器失效',NETWORK:'网络',OTHER:'其他'};
function CopyText({text,label='复制全文'}:{text:string;label?:string}){
 const [message,setMessage]=useState('');
 useEffect(()=>setMessage(''),[text]);
 return <><Button size="small" theme="borderless" disabled={!text} onClick={async()=>{try{await navigator.clipboard.writeText(text);setMessage('已复制')}catch{setMessage('复制失败，请选择原文手动复制。')}}}>{label}</Button>{message&&<small role="status">{message}</small>}</>
}
function Summary({items}:{items:[string,ReactNode][]}){return <dl className="cf-run-summary">{items.map(([label,value])=><div key={label}><dt>{label}</dt><dd>{value??'—'}</dd></div>)}</dl>}
function Section({title,note,children}:{title:string;note?:string;children:ReactNode}){return <section className="cf-run-section"><header><h3>{title}</h3>{note&&<span>{note}</span>}</header>{children}</section>}
function Waterfall({timings,page,setPage}:{timings:Row[];page:number;setPage:(n:number)=>void}){
 const groups=new Map<string,{name:string;rows:Row[];total:number;failed:number}>();
 timings.forEach((row,index)=>{const name=String(row.nodeName??row.name??row.nodeId??'节点'),key=String(row.nodeId??row.nodeName??row.name??index);const group=groups.get(key)??{name,rows:[],total:0,failed:0};group.rows.push({...row,iteration:index+1});group.total+=Math.max(0,Number(row.durationMs)||0);if(row.status==='FAILED')group.failed++;groups.set(key,group)});
 const list=[...groups.values()],max=Math.max(1,...list.map(g=>g.total)),pages=Math.max(1,Math.ceil(list.length/50)),current=Math.min(page,pages);
 const graph=(g:typeof list[number])=><div className="cf-run-waterfall-row"><span title={g.name}>{g.name} {g.rows.length>1&&<small>×{g.rows.length}</small>}</span><div className="cf-run-track"><i className={g.failed?'bad':''} style={{width:Math.max(1,g.total/max*100)+'%'}}/></div><time>{duration(g.total)}</time></div>;
 return <div className="cf-run-waterfall" aria-label="节点耗时瀑布">{!list.length?<p className="cf-run-muted">暂无节点耗时记录。</p>:<><p className="cf-run-muted">{list.length} 个节点 · {timings.length} 次节点执行（重复执行已分组）</p>{list.slice((current-1)*50,current*50).map((g,i)=>g.rows.length>1?<details key={i}><summary>{graph(g)}</summary><div className="cf-run-group-summary">平均 {duration(Math.round(g.total/g.rows.length))} · 失败 {g.failed} 次 · 首次 {duration(g.rows[0].durationMs)} · 末次 {duration(g.rows.at(-1)?.durationMs)}</div><div className="cf-run-group-rows"><table><thead><tr><th>原执行顺序</th><th>状态</th><th>耗时</th></tr></thead><tbody>{g.rows.map(row=><tr key={row.iteration}><td>{row.iteration}</td><td>{statusLabels[row.status]??row.status??'—'}</td><td>{duration(row.durationMs)}</td></tr>)}</tbody></table></div></details>:<div key={i}>{graph(g)}</div>)}{pages>1&&<div className="cf-run-pager"><span>第 {current} / {pages} 页</span><Button size="small" disabled={current<=1} onClick={()=>setPage(current-1)}>上一页</Button><Button size="small" disabled={current>=pages} onClick={()=>setPage(current+1)}>下一页</Button></div>}</>}</div>
}
const active=(s:string)=>['RUNNING','QUEUED','PAUSED'].includes(s);
function parse(raw:unknown){if(typeof raw!=='string')return raw;try{return JSON.parse(raw)}catch{return raw}}
const percent=(v:unknown)=>typeof v==='number'&&Number.isFinite(v)?(v<=1?v*100:v).toFixed(1)+'%':'—';
function QualityReport({raw}:{raw:unknown}){
 const quality=parse(raw);
 if(!quality||typeof quality!=='object')return raw?<Code value={raw}/>:<p>暂无质量报告。</p>;
 const fields=Array.isArray(quality.fields)?quality.fields:[];
 return <><div className="cf-run-quality-metrics">{[['输出行数',num(quality.rowCount)],['字段数',num(quality.fieldCount??fields.length)],['重复率',percent(quality.duplicateRate)]].map(([label,value])=><div key={label}><span>{label}</span><strong>{value}</strong></div>)}</div>
  <div className="cf-run-quality-table"><table aria-label="字段质量"><thead><tr><th>字段</th><th>空值率</th><th>不同值</th><th>Top 值</th></tr></thead><tbody>{fields.length?fields.map((r:Row,i:number)=>{const rate=typeof r.emptyRate==='number'?Math.max(0,Math.min(100,r.emptyRate<=1?r.emptyRate*100:r.emptyRate)):0;return <tr key={r.name??i}><td><b>{r.name??'—'}</b></td><td><div className="cf-run-empty-rate"><div className="cf-run-track"><i className={rate>=50?'bad':rate>=10?'warn':'good'} style={{width:rate+'%'}}/></div><span>{percent(r.emptyRate)}</span></div></td><td>{r.distinctCount??'—'}</td><td>{Array.isArray(r.topValues)?r.topValues.map((t:Row,j:number)=><span key={j} className="cf-run-top-chip" title={String(t.value??'(空)')}>{String(t.value??'(空)')} ×{t.count??'—'}</span>):'—'}</td></tr>}):<tr><td colSpan={4}>无字段级质量数据</td></tr>}</tbody></table></div>
  <details><summary>原始质量报告 JSON</summary><Code value={quality}/></details></>;
}

export default function ExecutionDetail({id,onClose,initialTab='outputs',onTabChange}:{id:string;onClose:()=>void;initialTab?:string;onTabChange:(tab:string)=>void}){
 const base='/crawler/executions/'+encodeURIComponent(id),record=useResource<Row>(base,{},2500),nav=useNavigate(),canTrace=useCan('trace'),canExport=useCan('export'),canRun=useCan('run'),admin=useAdmin();
 const op=useOperation(record.reload);
 const tab=Object.prototype.hasOwnProperty.call(titles,initialTab)&&(initialTab!=='requests'||canTrace)?initialTab:'outputs';
 const [page,setPage]=useState(0),[cursors,setCursors]=useState<string[]>(['']),[requestPage,setRequestPage]=useState(1),[selected,setSelected]=useState(''),[legacyPage,setLegacyPage]=useState(1),[nodePage,setNodePage]=useState(1),[resume,setResume]=useState<Row|null>(null);
 const state=record.data??{},storage=state.storageStatus,ready=!!record.data&&!active(state.status),trial=storage==='TEMP',legacy=storage==='LEGACY_TRIAL';
 const output=useResource<Row>(ready&&tab==='outputs'&&!trial&&!legacy?base+'/outputs':undefined,{limit:20,cursor:cursors[page]||undefined});
 const trialRows=useResource<Row[]>(ready&&trial&&tab==='outputs'?'/crawler/trials/'+encodeURIComponent(id)+'/preview':undefined);
 const legacyRows=useResource<Row>(ready&&legacy&&tab==='outputs'?'/crawler/trials/legacy/'+encodeURIComponent(id):undefined,{page:legacyPage});
 const progress=useResource<Row>(tab==='progress'?base+'/progress':undefined,{},tab==='progress'&&active(state.status)?2000:0);
 const requests=useResource<Row>(canTrace&&tab==='requests'?base+'/requests':undefined,{page:requestPage,limit:20});
 const request=useResource<Row>(canTrace&&tab==='requests'&&selected?base+'/requests/'+encodeURIComponent(selected):undefined);
 const checkpoint=useResource<Row>(state.hasCheckpoint&&(tab==='checkpoint'||tab==='overview')?base+'/checkpoint':undefined);
 const [format,setFormat]=useState('body'),[progressUpdated,setProgressUpdated]=useState('');
 useEffect(()=>{if(progress.data?.state)setProgressUpdated(new Date().toLocaleString('zh-CN',{hour12:false}))},[progress.data]);
 useEffect(()=>{if(tab==='requests'&&!requests.loading&&Array.isArray(requests.data?.rows)&&!requests.data.rows.some((r:Row)=>r.id===selected))setSelected(requests.data.rows[0]?.id??'')},[tab,requests.data,requests.loading,selected]);
 useEffect(()=>{setFormat('body')},[selected]);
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
 const timingRaw=(tab==='progress'?progress.data?.nodeTimings:undefined)??parse(state.nodeTimingsJson),timings:Row[]=Array.isArray(timingRaw)?timingRaw:timingRaw&&typeof timingRaw==='object'?Object.values(timingRaw):[];
 const controlLabels:Record<string,string>={pause:'暂停',unpause:'恢复',cancel:'取消执行'};
 const requestRows:Row[]=Array.isArray(requests.data?.rows)?requests.data.rows:[];
 const exportCap=Number(state.savedCount??output.data?.total??0)>10000;
 const status=statusLabels[state.status]??state.status??'读取中',storageText=storageSummary(storage,state.savedCount);
 const downloadable=canExport&&ready&&!trial&&!legacy&&(Number(state.savedCount??0)>0||Number(output.data?.total??0)>0);
 const exports=downloadable?<><a className="cf-run-link-button" href={base+'/outputs.csv'} download>下载 CSV</a><a className="cf-run-link-button" href={base+'/outputs.jsonl'} download>下载 JSONL</a><a className="cf-run-link-button" href={base+'/outputs?limit=100'} target="_blank" rel="noopener noreferrer">输出 JSON（前100行）</a></>:null;
 const error=state.errorMessage?<div className="cf-run-error"><div className="cf-run-toolbar"><b>失败归因：{failureNames[state.failureCategory]??state.failureCategory??'其他'}</b><CopyText text={state.errorMessage} label="复制错误"/></div><div className="cf-run-error-text">{state.errorMessage}</div></div>:null;
 const snapshot=state.snapshotHtml?<Section title="失败页面快照" note="响应 HTML 截断，仅显示文本，脚本不会执行"><div className="cf-run-snapshot"><Code value={state.snapshotHtml}/></div></Section>:null;
 const controls=canRun&&active(state.status)&&(state.status==='QUEUED'?['cancel']:state.status==='PAUSED'?['unpause','cancel']:['pause','cancel']).map(action=><Button key={action} size="small" disabled={!!op.busy} type={action==='cancel'?'danger':'primary'} onClick={async ()=>{if((await confirmDialog('确认'+controlLabels[action]+'此任务？')))void op.run(action,()=>mutate(base+'/'+action),action==='cancel'?'已发送取消请求':'操作已受理')}}>{controlLabels[action]}</Button>);
 const replay=()=>nav('/app/editor?id='+encodeURIComponent(state.flowId)+'&executionId='+encodeURIComponent(id));
 const switchTab=(name:string)=>{if(name!==tab)onTabChange(name)};
 const scrollPane=useRef<HTMLDivElement>(null);
 useEffect(()=>{setNodePage(1);scrollPane.current?.scrollTo(0,0)},[tab]);
 const checkpointReady=!!checkpoint.data&&checkpoint.data.status==='READY'&&(!checkpoint.data.leaseUntil||!(new Date(checkpoint.data.leaseUntil).valueOf()>Date.now()));
 const resumeControls=canRun&&state.hasCheckpoint&&[['from_failure','断点续跑'],['retry_failed_queue','重跑失败队列'],['restart','从头重跑']].map(([mode,label])=><Button size="small" key={mode} disabled={!!op.busy||!checkpointReady} onClick={async ()=>{if(!(await confirmDialog(label+'可能重新执行外部操作，确认继续？')))return;void op.run('resume',async()=>{const r=await mutate<Row>(base+'/resume',{mode});setResume(r);checkpoint.reload();if(r.success!==true||r.leaseLost||r.checkpointConsumed===false)throw Error(r.error||'续跑尚未确认成功，请核对记录');return r},'续跑完成')}}>{label}</Button>);
 const resumeResult=resume?<div><p>续跑输出 {resume.outputCount??'—'} 行</p>{resume.executionId&&<Button onClick={()=>nav('/app/executions?executionId='+encodeURIComponent(resume.executionId)+'&detailTab=overview')}>查看新执行记录</Button>}<details><summary>完整续跑结果</summary><Code value={resume}/></details></div>:null;
 const notices=<Status error={record.error||op.error} message={op.message} loading={record.loading&&!record.data}/>;
 const overviewFields=<Summary items={[['状态',<Tag color={statusColor(state.status)}>{status}</Tag>],['触发方式',triggerLabels[state.triggerType]??state.triggerType??'—'],['开始时间',<time className="cf-run-nowrap-time">{fmtTime(state.startTime)}</time>],['结束时间',<time className="cf-run-nowrap-time">{fmtTime(state.endTime??state.finishTime)}</time>],['耗时',duration(state.durationMs)],['输出行数',num(state.outputCount)],['正式已保存',num(state.savedCount)],['保存状态',storageText||'—']]}/>;
 const outputPaging=legacy?<div className="cf-run-output-pager"><span>第 {legacyPage} 页，共 {legacyRows.data?.savedRows??'—'} 行</span><Button disabled={legacyPage===1||legacyRows.loading} onClick={()=>setLegacyPage(p=>p-1)}>上一页</Button><Button disabled={legacyRows.loading||legacyPage*50>=(legacyRows.data?.savedRows??0)} onClick={()=>setLegacyPage(p=>p+1)}>下一页</Button></div>:!trial?<div className="cf-run-output-pager"><span>快照共 {output.data?.total??'—'} 行 · 第 {page+1} 页{rows.length?'（'+(rowStart+1)+'–'+(rowStart+rows.length)+' 行）':''}</span>
    <Button disabled={page===0||output.loading} onClick={()=>setPage(p=>p-1)}>上一页</Button><Button disabled={output.loading||!output.data?.nextCursor} onClick={()=>{setCursors(c=>{const n=[...c];n[page+1]=output.data?.nextCursor??'';return n});setPage(p=>p+1)}}>下一页</Button>
    </div>:null;
 const tabList=['overview','outputs','progress',...(canTrace?['requests']:[]),'quality',...(state.hasCheckpoint||tab==='checkpoint'?['checkpoint']:[])];
 return <SideSheet visible placement="right" width="min(1360px,96vw)" className="cf-run-drawer" title={<div className="cf-run-title"><strong title={state.flowName??id}>{state.flowName??'运行详情'}</strong><small className="cf-run-title-meta"><span title={id}>运行记录 #{id}</span>{state.startTime&&<time>{fmtTime(state.startTime)}</time>}<Tag color={statusColor(state.status)}>{status}</Tag></small></div>} aria-label="运行详情" closeOnEsc onCancel={onClose} footer={<div className="cf-run-drawer-footer"><div className="cf-run-toolbar">{state.flowId&&<><Button size="small" onClick={replay}>在画布回放 →</Button><Button size="small" onClick={()=>dataCenter()}>数据中心</Button></>}</div><div className="cf-run-pager"><Button size="small" onClick={fullRefresh}>刷新详情</Button><Button onClick={onClose}>关闭</Button></div></div>}>
  <div className="cf-run-shell">
   <nav className="cf-run-toolbar cf-run-mode-links" aria-label="详情视图">{tabList.map(key=><Button key={key} size="small" theme={tab===key?'solid':'borderless'} aria-pressed={tab===key} onClick={()=>switchTab(key)}>{titles[key]}</Button>)}</nav>
   <div className="cf-run-pane">
   <div className="cf-run-scroll" ref={scrollPane}>
    <div className="cf-run-content">
     {notices}
     <div className="cf-run-toolbar cf-run-compact"><span>触发 {triggerLabels[state.triggerType]??state.triggerType??'—'}</span><span>耗时 <strong>{duration(state.durationMs)}</strong></span><span>输出 <strong>{num(state.outputCount)}</strong> 行</span>{storageText&&<Tag>{storageText}</Tag>}<div className="cf-run-times"><span className="cf-run-time">开始 <time>{fmtTime(state.startTime)}</time></span><span className="cf-run-time">结束 <time>{fmtTime(state.endTime??state.finishTime)}</time></span>{tab!=='overview'&&tab!=='progress'&&controls}</div></div>
     {tab==='overview'&&<div className="cf-run-overview">
  {overviewFields}{error}
  <div className="cf-run-toolbar cf-run-overview-actions"><Button size="small" theme="solid" onClick={()=>switchTab('outputs')}>查看结果</Button>{canTrace&&<Button size="small" onClick={()=>switchTab('requests')}>查看请求日志</Button>}<Button size="small" onClick={()=>switchTab('progress')}>查看节点与明细</Button><Button size="small" onClick={()=>switchTab('quality')}>查看质量报告</Button>{state.hasCheckpoint&&<Button size="small" onClick={()=>switchTab('checkpoint')}>查看检查点</Button>}{resumeControls}{controls}{exports}</div>
  {resumeResult}{exportCap&&downloadable&&<p className="cf-run-muted">直接下载最多 10,000 行，完整数据请在数据中心异步导出。</p>}
  <Section title="节点耗时瀑布"><Waterfall timings={timings} page={nodePage} setPage={setNodePage}/></Section>{snapshot}
  <Section title="数据质量" note="本次输出数据的完整性概览"><QualityReport raw={state.qualityJson}/></Section>
     </div>}
 {tab==='outputs'&&<section className="cf-run-output"><div className="cf-run-toolbar cf-run-output-head"><strong>{record.data?'共输出 '+num(state.outputCount)+' 行'+(!trial&&!legacy?'，已保存 '+num(state.savedCount)+' 行':''):'正在读取执行结果'}</strong>{exports}</div>{error}
   {!ready?<p>{record.data?'任务排队或运行中，将自动更新状态。':'正在读取执行详情。'}</p>:<>
   <Status error={output.error||trialRows.error||legacyRows.error} loading={output.loading||trialRows.loading||legacyRows.loading}/>
   {trial&&<><Tag color="orange">临时试跑，尚未进入正式数据中心</Tag>{canRun&&<Button disabled={!!op.busy} onClick={async ()=>{if((await confirmDialog('验收并转为正式数据？')))void op.run('promote',()=>mutate('/crawler/trials/promote',undefined,{trialId:id}),'已转正式数据集')}}>转正式数据集</Button>}</>}
   {legacy&&<><Tag color="orange">存量试跑（待管理员核查）</Tag><p>原始行 {legacyRows.data?.savedRows??'—'} / 记录输出 {legacyRows.data?.expectedRows??'—'}</p>{legacyRows.data&&!legacyRows.data.eligible&&<p>原始数据与记录不一致、执行未成功或超出保存上限，暂不可恢复。原始明细仍可查看。</p>}
    {admin&&<Button disabled={!legacyRows.data?.eligible||!!op.busy||legacyRows.loading} onClick={async ()=>{if((await confirmDialog('确认恢复 '+legacyRows.data?.savedRows+' 行原始结果为正式数据？原行不会重写。')))void op.run('restore',()=>mutate('/crawler/trials/legacy/'+encodeURIComponent(id)+'/restore',{confirm:true,expectedRows:legacyRows.data?.savedRows}),'已恢复正式数据')}}>管理员确认恢复</Button>}</>}
   {storage==='QUARANTINED'&&state.flowId&&<Button onClick={()=>dataCenter('#quality')}>查看质量验收与隔离记录</Button>}
   <Grid rows={rows.map((r:Row,i:number)=>({rowNo:rowStart+i+1,data:r}))} rowKey="rowNo" columns={[{key:'rowNo',label:'序号'},...fields.map((key,i)=>({key:'field_'+i,label:key,render:(r:Row)=>{const value=r.data[key],t=value==null?'—':typeof value==='object'?JSON.stringify(value,null,2):String(value);return t.length>140?<details><summary>{t.slice(0,80)}…</summary>{t}</details>:t}}))]} empty={output.loading||trialRows.loading||legacyRows.loading||delayed?'输出明细快照正在读取，可稍后刷新':state.outputCount>0?'本次运行有输出，但明细未保存、已清理或受当前存储策略限制；可刷新重试':'本次运行无输出'}/>
   {canExport&&exportCap&&<p>此下载接口最多导出 10,000 行。需要全部数据请在数据中心使用异步导出。</p>}
  </>}{state.flowId&&<Button size="small" onClick={()=>dataCenter()}>前往数据中心</Button>}</section>}
  {tab==='progress'&&<Section title="执行节点与增量快照" note={progressUpdated?'最后成功更新：'+progressUpdated:'尚未收到数据'}>
   <Status error={progress.error?progress.error+'；保留上次成功的数据。':''} loading={progress.loading&&!progress.data}/>
   <Summary items={[['状态',statusLabels[progress.data?.state]??progress.data?.state??status],['当前节点',progress.data?.nodeName??'—'],['已输出行数',num(progress.data?.outputCount??state.outputCount)],['已完成节点',num(progress.data?.completedNodes)],['成功次数',num(progress.data?.successCount)],['失败次数',num(progress.data?.failureCount)]]}/>
   <div className="cf-run-toolbar"><Button size="small" disabled={progress.loading} onClick={progress.reload}>立即重试</Button>{controls}</div>
   <Section title="节点耗时瀑布"><Waterfall timings={timings} page={nodePage} setPage={setNodePage}/></Section>
   {progress.data?.loops!=null&&<details><summary>循环进度</summary><Code value={progress.data.loops}/></details>}
   <Section title={'前 '+(progress.data?.previewLimit??100)+' 行增量预览'}><Code value={progress.data?.preview??[]}/></Section>{snapshot}
  </Section>}
  {tab==='requests'&&canTrace&&<>
   <Status error={requests.error||request.error} loading={requests.loading&&!requests.data}/>
   <p className="cf-run-muted">已脱敏 · 已记录 {requests.data?.total??'—'} 次请求 · 按时间排列</p>
   <div className="cf-run-trace">
    <aside className="cf-run-trace-side" aria-label="请求列表"><div className="cf-run-trace-list">{requestRows.length?requestRows.map(r=><button type="button" key={r.id} className="cf-run-trace-item" aria-current={selected===r.id} onClick={()=>setSelected(r.id)}><span className="cf-run-trace-status"><b>{r.method??'—'}</b><i className={Number(r.success)?'good':'bad'}>{r.statusCode??'未响应'}</i><time>{duration(r.durationMs)}</time></span><strong>{r.nodeName??r.nodeId??'节点'} · 第 {r.attempt??'—'} 次</strong><small title={r.url??'未记录 URL'}>{r.url??'未记录 URL'}</small></button>):<p className="cf-run-muted">暂无请求日志。历史运行不会补录，新任务请在请求完成后刷新。</p>}</div>
    <div className="cf-run-pager"><Button size="small" disabled={requestPage===1||requests.loading} onClick={()=>{setSelected('');setRequestPage(n=>n-1)}}>上一页</Button><span>{requestPage} / {Math.max(1,Math.ceil((requests.data?.total??0)/20))}</span><Button size="small" disabled={requests.loading||requestPage*20>=(requests.data?.total??0)} onClick={()=>{setSelected('');setRequestPage(n=>n+1)}}>下一页</Button></div></aside>
    <section className="cf-run-trace-detail" aria-label="请求详情" aria-live="polite"><Status loading={request.loading}/>{request.data&&(()=>{const row=request.data,raw=row.responseBody??'',parsed=parse(raw),json=typeof parsed==='object'&&parsed!=null,text=format==='json'&&json?JSON.stringify(parsed,null,2):format==='headers'&&row.responseHeaders?typeof row.responseHeaders==='string'?row.responseHeaders:JSON.stringify(row.responseHeaders,null,2):String(raw||'本次请求没有可显示的响应正文。');return <><div className="cf-run-trace-status"><b>{row.method??'—'}</b><i className={Number(row.success)?'good':'bad'}>{row.statusCode??'未响应'}</i><time>{duration(row.durationMs)}</time></div><div className="cf-run-url-row"><h3 className="cf-run-url" title={row.url??'未记录 URL'}>{row.url??'未记录 URL'}</h3>{row.url&&<CopyText text={row.url} label="复制 URL"/>}</div><p className="cf-run-muted cf-run-title-meta"><span>{row.nodeName??row.nodeId} · {row.nodeShape??''} · 第 {row.attempt??'—'} 次请求</span><time>{fmtTime(row.startedAt)}</time></p>{row.errorMessage&&<div className="cf-run-error">{row.errorMessage}</div>}
     <div className="cf-run-toolbar">{[['body','响应正文'],...(json?[['json','格式化 JSON']]:[]),...(row.responseHeaders?[['headers','响应头']]:[])].map(([value,label])=><Button size="small" key={value} theme={format===value?'solid':'borderless'} aria-pressed={format===value} onClick={()=>setFormat(value)}>{label}</Button>)}<CopyText text={text} label="复制响应"/></div>
     <pre className="cf-run-trace-raw" tabIndex={0}>{text}</pre><p className={Number(row.bodyTruncated)>0?'cf-run-warning':'cf-run-muted'}>{Number(row.bodyTruncated)>0?'响应已截断。':''}仅显示脱敏后的内容，页面脚本不会执行。</p>
    </>})()}{!request.data&&!request.loading&&<p className="cf-run-muted">选择左侧请求查看响应。</p>}</section>
   </div>
  </>}
  {tab==='checkpoint'&&<Section title="检查点与续跑"><Status error={checkpoint.error}/>{checkpoint.data&&<><Summary items={[['检查点状态',checkpoint.data.status],['失败节点',checkpoint.data.failedNodeName??checkpoint.data.failedNodeId],['失败归因',checkpoint.data.failureCategoryLabel??checkpoint.data.failureCategory],['HTTP 状态',checkpoint.data.statusCode??'—'],['成功次数',num(checkpoint.data.successCount)],['失败次数',num(checkpoint.data.failureCount)],['创建时间',fmtTime(checkpoint.data.createDate)],['租约截止',fmtTime(checkpoint.data.leaseUntil)]]}/>{!checkpointReady&&<p>检查点已占用、消耗或不可续跑，请先核对状态。</p>}{checkpoint.data.errorMessage&&<div className="cf-run-error">{checkpoint.data.errorMessage}</div>}{['completedNodes','loopProgress','cursor','failedQueue','snapshotHtml'].filter(k=>checkpoint.data?.[k]!=null).map(k=><details key={k}><summary>{({completedNodes:'已完成节点',loopProgress:'循环进度',cursor:'游标',failedQueue:'失败队列',snapshotHtml:'失败页面快照（纯文本）'} as Record<string,string>)[k]}</summary><Code value={checkpoint.data?.[k]}/></details>)}<details><summary>完整检查点 JSON</summary><Code value={checkpoint.data}/></details></>}<div className="cf-run-toolbar">{resumeControls}</div>{resumeResult}</Section>}
  {tab==='quality'&&<Section title="数据质量" note="本次输出数据的完整性概览"><QualityReport raw={state.qualityJson}/></Section>}
    </div>
   </div>
   {tab==='outputs'&&ready&&outputPaging&&<div className="cf-run-output-pagebar">{outputPaging}</div>}
   </div>
  </div>
 </SideSheet>
}

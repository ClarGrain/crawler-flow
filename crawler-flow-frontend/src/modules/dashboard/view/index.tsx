import { useCallback, useEffect, useRef, useState } from 'react';
import { Banner, Button, Spin, Table } from '@douyinfe/semi-ui';
import { IconRefresh, IconPlus, IconBranch } from '@douyinfe/semi-icons';
import { Link, useNavigate } from 'react-router-dom';
import { read, errorMessage, statusLabels, triggerLabels, duration, num, rate } from '../../../services/operational';
import { useAuthStore } from '../../../stores/auth';
import '../../operational.css';
import './style.css';
import Orbit from './Orbit';
import Insights from './Insights';

type Run = {id:string; flowName:string; status:string; startTime?:string; durationMs?:number; triggerType?:string; outputCount?:number; storageStatus?:string; savedCount?:number};
type Day = {date:string; total:number; success:number; failed:number};
type Dashboard = { recentExecutions?:Run[]; last7Days?:Day[]; todayTotal?:number; todaySuccessRate?:number; flowTotal?:number; flowEnabled?:number; dataSourceTotal?:number; alerts?:{openCount?:number}; failureTopFlows?:{flowName:string;failedCount:number}[]};
type Stats={total?:number;successRate?:number;avgDurationMs?:number;outputTotal?:number};
type Overview={active:number;totalActive?:number;queued:number;savedToday:number;savedMinute:number;schedulerEnabled:boolean;selectorEnabled:boolean;slow?:{name:string;duration:number}[]};
type Expiry={expiredCount?:number;expiringCount?:number;warnDays?:number;items?:{name:string;expiresAt?:string;expiryStatus?:string;daysLeft?:number}[]};
const storageLabels:Record<string,string>={FAILED:'保存失败',QUARANTINED:'未通过验收',TRUNCATED:'部分保存',UNAVAILABLE:'无明细'};
function Stat({label,value}:{label:string;value:string}){return <div><dt>{label}</dt><dd>{value}</dd></div>}
const columns=[
 {title:'流程名称',dataIndex:'flowName',width:178,render:(v:string)=><strong className="cf-record-name" title={v||'未命名流程'}>{v||'未命名流程'}</strong>},
 {title:'状态',dataIndex:'status',width:80,render:(s:string)=><span className={'cf-run-state state-'+String(s||'').toLowerCase()}>{statusLabels[s]||s||'未知'}</span>},
 {title:'开始时间',dataIndex:'startTime',width:126,render:(v?:string)=><span className="cf-dash-stamp" title={v}>{v?.slice(5)||'—'}</span>},
 {title:'耗时',dataIndex:'durationMs',width:82,render:(v:number)=>duration(v)},
 {title:'触发方式',dataIndex:'triggerType',width:86,render:(v:string)=>triggerLabels[v]||v||'—'},
 {title:'输出行数',dataIndex:'outputCount',width:148,render:(v:number,r:Run)=><div className="cf-dash-rows">{num(v)}{r.savedCount!=null&&<small>已保存 {num(r.savedCount)} 行</small>}{r.storageStatus&&storageLabels[r.storageStatus]&&<small className="cf-storage-warning">{storageLabels[r.storageStatus]}</small>}</div>},
 {title:'操作',key:'action',width:104,render:(_:unknown,r:Run)=>r.id&&<Link className="cf-native-link" to={'/app/executions?executionId='+encodeURIComponent(r.id)}>查看结果 ›</Link>},
];
function Trend({days}:{days:Day[]}){
 const max=Math.max(1,...days.map(d=>d.total));
 const totals=days.reduce((a,d)=>({total:a.total+d.total,success:a.success+d.success,failed:a.failed+d.failed}),{total:0,success:0,failed:0});
 return <>
 <div className="cf-dash-card-head"><div><small>EXECUTIONS</small><h2>执行趋势</h2></div><div className="cf-dash-legend"><span>成功</span><span>失败</span>{days.some(d=>d.total>d.success+d.failed)&&<span>其他</span>}</div></div>
 {days.length?<div className="cf-dash-chart" role="img" aria-label="近七日执行次数，按成功、失败与其他状态分组">
 {days.map(d=>{const other=Math.max(0,d.total-d.success-d.failed);return <div key={d.date} className="cf-dash-bar" title={d.date+' 共 '+num(d.total)+' 次，成功 '+num(d.success)+'，失败 '+num(d.failed)+'，其他 '+num(other)}>
 <div className="cf-dash-bar-track">{d.total>0?<div className="cf-dash-bar-stack" style={{height:(100*d.total/max)+'%'}}><b>{d.total}</b><i style={{flex:other}}/><i style={{flex:d.failed}}/><i style={{flex:d.success}}/></div>:<div className="cf-dash-bar-zero"/>}</div><span>{d.date.slice(5).replace('-','/')}</span></div>})}
 </div>:<div className="cf-native-empty">近 7 天暂无趋势数据</div>}
 <dl className="cf-dash-week"><Stat label="执行次数" value={days.length?num(totals.total):'—'}/><Stat label="成功" value={days.length?num(totals.success):'—'}/><Stat label="失败" value={days.length?num(totals.failed):'—'}/></dl>
 </>
}
export default function DashboardView(){
 const navigate=useNavigate(),user=useAuthStore(s=>s.user);
 const canEdit=user?.authEnabled===false||user?.role==='admin'||user?.permissions?.includes('edit');
 const [data,setData]=useState<Dashboard>();const [stats,setStats]=useState<Stats>();const [live,setLive]=useState<Overview>();const [expiry,setExpiry]=useState<Expiry>();
 const [error,setError]=useState('');const [updated,setUpdated]=useState('');const [busy,setBusy]=useState(false);const current=useRef<AbortController>();
 const load=useCallback(async()=>{
  current.current?.abort();const ctrl=new AbortController();current.current=ctrl;setBusy(true);setError('');
  const result=await Promise.allSettled([read<Dashboard>('/dashboard/stats',undefined,ctrl.signal),read<Stats>('/crawler/executions/stats',{days:7},ctrl.signal),read<Overview>('/crawler/workspace/overview',undefined,ctrl.signal)]);
  if(ctrl.signal.aborted)return;
  const [d,s,l]=result;if(d.status==='fulfilled')setData(d.value);if(s.status==='fulfilled')setStats(s.value);if(l.status==='fulfilled')setLive(l.value);
  const failed=result.filter(x=>x.status==='rejected');if(failed.length)setError('部分统计未更新：'+failed.map(x=>x.status==='rejected'?errorMessage(x.reason):'').join('；'));
  if(failed.length===0)setUpdated(new Date().toLocaleString('zh-CN',{month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}));setBusy(false);
 },[]);
 useEffect(()=>{void load();const id=setInterval(()=>{if(!document.hidden)void load()},15000);return()=>{clearInterval(id);current.current?.abort()}},[load]);
 useEffect(()=>{const c=new AbortController();void read<Expiry>('/crawler/credentials/expiry',undefined,c.signal).then(d=>{if(!c.signal.aborted)setExpiry(d)}).catch(()=>{});return()=>c.abort()},[]);
 const active=live?.totalActive??live?.active;
 const days=data?.last7Days??[];
 const expires=Boolean(expiry?.expiredCount||expiry?.expiringCount);
 return <div className="cf-dashboard">
 {error&&<Banner type="warning" description={error+'；保留上次成功的数据。'} closeIcon={null}/>}
 {expires&&<Banner type="warning" closeIcon={null} description={<span><strong>登录凭据到期提醒：</strong>{!!expiry?.expiredCount&&<>已过期 <b>{expiry.expiredCount}</b> 个；</>}{!!expiry?.expiringCount&&<>{expiry.warnDays==null?'近期到期':expiry.warnDays+' 天内到期'} <b>{expiry.expiringCount}</b> 个；</>}{expiry?.items?.map((item,i)=><span key={i}>{item.name}（{item.expiresAt||'—'}，{item.expiryStatus==='expired'?'已过期':item.daysLeft==null?'即将到期':'剩余 '+item.daysLeft+' 天'}） </span>)}<Link to="/app/security">去更新登录态 →</Link></span>}/>}
 <section className="cf-orbit-hero" aria-labelledby="cf-volume-heading">
  <Orbit activity={active??0}/>
  <div className="cf-dash-readout">
   <div className="cf-dash-kicker">DATA ORBIT <span/> <time>{updated||'等待同步'}</time><Button icon={<IconRefresh/>} theme="borderless" aria-label="刷新" title="刷新数据" onClick={load} loading={busy}/></div>
   <h1 id="cf-volume-heading">近 7 天输出量</h1>
   <Spin spinning={busy&&!stats}><div className="cf-dash-volume"><strong>{num(stats?.outputTotal)}</strong><span>行</span></div></Spin>
   <div className="cf-dash-today"><span>今日执行 <b>{num(data?.todayTotal)}</b> 次</span><span>成功率 <b>{rate(data?.todaySuccessRate)}</b></span></div>
   <dl className="cf-dash-telemetry"><Stat label="近 7 天执行" value={num(stats?.total)}/><Stat label="成功率" value={rate(stats?.successRate)}/><Stat label="平均耗时" value={duration(stats?.avgDurationMs)}/></dl>
   <div className="cf-dash-actions">{canEdit&&<Button icon={<IconPlus/>} theme="solid" onClick={()=>navigate('/app/editor')}>新建流程</Button>}<Button icon={<IconBranch/>} onClick={()=>navigate('/app/workflow')}>流程编排</Button></div>
  </div>
 </section>
 <section className="cf-dash-live" aria-label="实时运行状态">
  <Link to="/app/tasks" className={active&&active>0?'active':''}>运行中 {num(active)} · 排队 {num(live?.queued)}</Link>
  <Link to="/app/data-center">今日保存 {num(live?.savedToday)} 行 · 近 1 分钟 {num(live?.savedMinute)} 行</Link>
  <Link to="/app/scheduler">定时调度 {live?(live.schedulerEnabled?'已开启':'已关闭'):'—'}</Link>
  <Link to="/app/selector-health">定时检查 {live?(live.selectorEnabled?'已开启':'已关闭'):'—'}</Link>
 </section>
 <div className="cf-dash-grid">
  <aside className="cf-dash-sidecards">
   <section className="cf-dash-card cf-dash-trend" aria-label="近七日执行统计"><Trend days={days}/></section>
   <section className="cf-dash-card cf-dash-resources"><div className="cf-dash-card-head"><h2>工作空间</h2></div>
    <Link to="/app/workflow">爬虫流程<span>{num(data?.flowTotal)} 个 · {num(data?.flowEnabled)} 个启用</span></Link>
    <Link to="/app/datasource">数据源<span>{num(data?.dataSourceTotal)}</span></Link>
    <Link to="/app/alerts">未处理告警<span className={data?.alerts?.openCount?'cf-storage-warning':''}>{num(data?.alerts?.openCount)}</span></Link>
    <h3>累计失败排行</h3>{data?.failureTopFlows?.length?data.failureTopFlows.map((r,i)=><p key={i}>{r.flowName||'未命名流程'} <span>{num(r.failedCount)} 次</span></p>):<p className="cf-native-muted">暂无失败排行</p>}
    <h3>近 7 天平均耗时排行</h3>{live?.slow?.length?live.slow.map((r,i)=><p key={i}>{r.name||'未命名流程'} <span>{duration(r.duration)}</span></p>):<p className="cf-native-muted">暂无耗时排行</p>}
   </section>
  </aside>
  <section className="cf-dash-card cf-dash-recent"><div className="cf-dash-card-head"><h2>最近执行</h2><Link to="/app/executions">全部记录 →</Link></div>
   <div className="cf-native-table cf-fixed-record-table cf-dashboard-runs"><Table columns={columns} rowKey="id" dataSource={data?.recentExecutions??[]} pagination={false} empty={<div className="cf-native-empty">暂无运行记录。运行流程后，可在这里查看采集结果。</div>}/></div>
  </section>
 </div>
 <Insights/>
 </div>
}

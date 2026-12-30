import { useCallback, useEffect, useRef, useState } from 'react';
import { Banner, Button, Card, Spin, Table, Tag } from '@douyinfe/semi-ui';
import { read, errorMessage, statusLabels, statusColor, triggerLabels, duration, num, rate } from '../../../services/operational';
import '../../operational.css';
type Run = {id:string; flowName:string; status:string; startTime?:string; durationMs?:number; triggerType?:string; outputCount?:number; storageStatus?:string};
type Day = {date:string; total:number; success:number; failed:number};
type Dashboard = { recentExecutions?:Run[]; last7Days?:Day[]; todayTotal?:number; todaySuccessRate?:number; flowTotal?:number; flowEnabled?:number; dataSourceTotal?:number; alerts?:{openCount?:number}; failureTopFlows?:{flowName:string;failedCount:number}[]};
type Stats={total?:number;successRate?:number;avgDurationMs?:number;outputTotal?:number};
type Overview={active:number;totalActive?:number;queued:number;savedToday:number;savedMinute:number;schedulerEnabled:boolean;selectorEnabled:boolean;slow?:{name:string;duration:number}[]};
function Metric({label,value}:{label:string;value:string}){return <Card className="cf-native-metric" bodyStyle={{padding:18}}><div className="cf-native-metric-label">{label}</div><strong className="cf-native-number">{value}</strong></Card>}
const columns=[
 {title:'流程',dataIndex:'flowName'},
 {title:'状态',dataIndex:'status',render:(s:string)=><Tag color={statusColor(s)}>{statusLabels[s]||s}</Tag>},
 {title:'开始时间',dataIndex:'startTime'},
 {title:'耗时',dataIndex:'durationMs',render:(v:number)=>duration(v)},
 {title:'触发',dataIndex:'triggerType',render:(v:string)=>triggerLabels[v]||v||'—'},
 {title:'输出行',dataIndex:'outputCount',render:(v:number)=>num(v)},
 {title:'操作',render:(_:unknown,r:Run)=><a className="cf-native-link" href={'/history.html?view=results#execution='+encodeURIComponent(r.id)}>查看结果</a>},
];
export default function DashboardView(){
 const [data,setData]=useState<Dashboard>();const [stats,setStats]=useState<Stats>();const [live,setLive]=useState<Overview>();
 const [error,setError]=useState('');const [updated,setUpdated]=useState('');const [busy,setBusy]=useState(false);const current=useRef<AbortController>();
 const load=useCallback(async()=>{
  current.current?.abort();const ctrl=new AbortController();current.current=ctrl;setBusy(true);setError('');
  const result=await Promise.allSettled([read<Dashboard>('/dashboard/stats',undefined,ctrl.signal),read<Stats>('/crawler/executions/stats',{days:7},ctrl.signal),read<Overview>('/crawler/workspace/overview',undefined,ctrl.signal)]);
  if(ctrl.signal.aborted)return;
  const [d,s,l]=result;if(d.status==='fulfilled')setData(d.value);if(s.status==='fulfilled')setStats(s.value);if(l.status==='fulfilled')setLive(l.value);
  const failed=result.filter(x=>x.status==='rejected');if(failed.length)setError('部分统计未更新：'+failed.map(x=>x.status==='rejected'?errorMessage(x.reason):'').join('；'));
  if(failed.length===0)setUpdated(new Date().toLocaleString('zh-CN'));setBusy(false);
 },[]);
 useEffect(()=>{void load();const id=setInterval(()=>{if(!document.hidden)void load()},15000);return()=>{clearInterval(id);current.current?.abort()}},[load]);
 const days=data?.last7Days??[];const max=Math.max(1,...days.map(d=>d.total));
 return <div className="cf-native-page">
 <div className="cf-native-head"><div><h1 className="cf-native-title">仪表盘</h1><p className="cf-native-sub">流程运行概览 · 近 7 日运营指标{updated?' · 更新于 '+updated:''}</p></div><div className="cf-native-actions"><Button onClick={load} loading={busy}>刷新</Button><a className="cf-native-link" href="/dashboard.html">完整旧版仪表盘 ↗</a></div></div>
 {error&&<Banner type="warning" description={error+'；保留上次成功的数据。'} closeIcon={null}/>}
 <Spin spinning={busy&&!data&&!stats}>
 <div className="cf-native-metrics"><Metric label="近 7 日输出" value={num(stats?.outputTotal)}/><Metric label="近 7 日执行" value={num(stats?.total)}/><Metric label="成功率" value={rate(stats?.successRate)}/><Metric label="平均耗时" value={duration(stats?.avgDurationMs)}/></div>
 </Spin>
 <Card className="cf-native-card" title="实时运行" headerExtraContent={<a className="cf-native-link" href="/tasks.html">任务中心 ↗</a>}>
 <div className="cf-native-metrics">{[['运行中',num(live?.totalActive??live?.active)],['排队中',num(live?.queued)],['今日保存行数',num(live?.savedToday)],['近一分钟保存',num(live?.savedMinute)]].map(([k,v])=><div key={k}><div className="cf-native-metric-label">{k}</div><strong className="cf-native-number">{v}</strong></div>)}</div><p className="cf-native-muted">{live?'自动调度：'+(live.schedulerEnabled?'已开启':'已关闭')+' · 定时选择器检查：'+(live.selectorEnabled?'已开启':'已关闭'):'暂无实时数据'}</p></Card>
 <Card title="近 7 日执行趋势" className="cf-native-card">
 {days.length?<><div style={{display:'flex',gap:10,alignItems:'end',height:180}} role="img" aria-label="近七日执行趋势">{days.map(d=><div key={d.date} style={{flex:1,textAlign:'center',minWidth:0}}><div className="cf-native-muted">{d.total}</div><div title={d.date+' · 成功 '+d.success+' · 失败 '+d.failed+' · 其他 '+Math.max(0,d.total-d.success-d.failed)} style={{height:Math.max(2,136*d.total/max),maxWidth:38,margin:'5px auto',display:'flex',flexDirection:'column',justifyContent:'end',overflow:'hidden',borderRadius:5,background:'var(--semi-color-fill-2)'}}>{d.failed>0&&<div style={{height:(d.failed/d.total*100)+'%',background:'var(--semi-color-danger)'}}/>}{d.success>0&&<div style={{height:(d.success/d.total*100)+'%',background:'var(--semi-color-success)'}}/>}</div><span className="cf-native-muted">{d.date.slice(5)}</span></div>)}</div><div className="cf-native-actions"><Tag color="green">成功</Tag><Tag color="red">失败</Tag><Tag>其他</Tag></div></>:<div className="cf-native-empty">暂无趋势数据</div>}
 </Card>
 <div className="cf-native-metrics"><Metric label="今日执行" value={num(data?.todayTotal)}/><Metric label="今日成功率" value={rate(data?.todaySuccessRate)}/><Metric label="启用 / 全部流程" value={num(data?.flowEnabled)+' / '+num(data?.flowTotal)}/><Metric label="数据源 / 待处理告警" value={num(data?.dataSourceTotal)+' / '+num(data?.alerts?.openCount)}/></div>
 <Card title="最近执行" headerExtraContent={<a href="/history.html" className="cf-native-link">完整运行记录 ↗</a>}><div className="cf-native-table"><Table columns={columns} rowKey="id" dataSource={data?.recentExecutions??[]} pagination={false} empty={<div className="cf-native-empty">暂无运行记录</div>}/></div></Card>
 <div className="cf-native-metrics"><Card title="累计失败排行">{data?.failureTopFlows?.length?data.failureTopFlows.map(r=><p key={r.flowName}>{r.flowName} · <strong>{r.failedCount}</strong> 次</p>):<p className="cf-native-muted">暂无失败排行</p>}</Card><Card title="平均耗时排行 · 近 7 日">{live?.slow?.length?live.slow.map(r=><p key={r.name}>{r.name} · <strong>{duration(r.duration)}</strong></p>):<p className="cf-native-muted">暂无耗时排行</p>}</Card></div>
 </div>
}

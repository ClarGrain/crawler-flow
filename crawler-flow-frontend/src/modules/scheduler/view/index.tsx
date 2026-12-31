import {useEffect,useState,useRef} from 'react';
import {Banner,Button,Card,Spin,Tag,Table} from '@douyinfe/semi-ui';
import {errorMessage,read} from '../../../services/operational';
import '../../operational.css';
import {MetricValue} from '../../shared/workbench';
type Flow={id:string;name:string;cron:string;timezone?:string;enabled:string;days?:string[][];error?:string};
type Participant={id:string;name:string;localTime:string;timezone:string};
type Conflict={instant:string;participants:Participant[]};
type Coverage={timezone:string;from:string;until:string;requestedUntil:string;checkedEvents:number;complete:boolean;excludedFlows?:{name:string}[];conflictCount:number;resultsTruncated?:boolean};
type Calendar={date:string;schedulerEnabled:boolean;timezone:string;misfirePolicy:string;flows:Flow[];conflictCoverage?:Coverage;conflicts?:Conflict[]};
const plus=(s:string,n:number)=>{const d=new Date(s+'T00:00:00Z');d.setUTCDate(d.getUTCDate()+n);return d.toISOString().slice(0,10)};
const format=(s:string,z:string)=>{try{return new Date(s).toLocaleString('zh-CN',{timeZone:z==='Z'?'UTC':z})}catch{return s+'（UTC）'}};
export default function SchedulerView(){
 const [data,setData]=useState<Calendar>();const [date,setDate]=useState('');const [filter,setFilter]=useState('all');const [error,setError]=useState('');const [busy,setBusy]=useState(false);const req=useRef<AbortController>();
 const load=async(d?:string)=>{req.current?.abort();const ctrl=new AbortController();req.current=ctrl;setBusy(true);setError('');
  try {const result=await read<Calendar>('/crawler/workspace/calendar',d?{date:d}:undefined,ctrl.signal);if(!ctrl.signal.aborted){setData(result);setDate(result.date)}}
  catch(e){if(!ctrl.signal.aborted)setError(errorMessage(e))}
  finally{if(!ctrl.signal.aborted)setBusy(false)}
 };
 useEffect(()=>{void load();return()=>req.current?.abort()},[]);
 const coverage=data?.conflictCoverage;
 const conflicts=data?.conflicts??[];
 const rows=data?Array.from({length:7},(_,i)=>({day:plus(data.date,i),i})):[];const flows=(data?.flows??[]).filter(f=>filter==='all'||(filter==='enabled'?f.enabled==='1':f.enabled!=='1'));
 const columns=[{title:'日期',dataIndex:'day',width:170,render:(d:string)=><strong>{d} 周{'日一二三四五六'[new Date(d+'T00:00:00Z').getUTCDay()]}</strong>},{title:'计划触发 · 每个流程每天最多预览 6 个',render:(_:unknown,r:{i:number})=>{
  const events=flows.filter(f=>f.error||f.days?.[r.i]?.length);return events.length?<div className="cf-native-details">{events.map(f=><div key={f.id} className="cf-native-actions"><a className="cf-native-link" href={'/app/editor?id='+encodeURIComponent(f.id)} title={f.cron+' · '+(f.timezone||data?.timezone)}>{f.name}</a><Tag color={f.enabled==='1'&&data?.schedulerEnabled?'green':'grey'}>{f.enabled!=='1'?'未启用':data?.schedulerEnabled?'已启用':'全局已关'}</Tag><span className="cf-native-muted">{(f.timezone&&f.timezone!==data?.timezone?f.timezone+' ':'')}{f.error||((f.days?.[r.i]??[]).slice(0,6).join(' · ')+((f.days?.[r.i]?.length??0)>6?' …':''))}</span></div>)}</div>:<span className="cf-native-muted">当天没有计划</span>
 }}];
 return <div className="cf-native-page"><div className="cf-native-head"><div><h1 className="cf-native-title">调度日历</h1><p className="cf-native-sub">未来七天计划触发、同刻冲突与时区信息</p></div><div className="cf-native-actions"><a className="cf-native-link" href="/app/workflow">配置流程 Cron ↗</a></div></div>
 {error&&<Banner type="warning" description={'读取失败：'+error+'。目前仍显示上次成功的日历。'} closeIcon={null}/>}
 <div className="cf-native-filter"><Button disabled={busy||!data} onClick={()=>data&&load(plus(data.date,-7))}>上一周</Button><Button disabled={busy||!data} onClick={()=>data&&load(plus(data.date,7))}>下一周</Button><Button disabled={busy} onClick={()=>load()}>今天</Button><label>起始日期<input className="cf-native-date" type="date" value={date} min="0001-01-01" max="9999-12-31" onChange={e=>setDate(e.target.value)}/></label><Button theme="solid" loading={busy} disabled={!date} onClick={()=>load(date)}>查询</Button><label>计划状态<select className="cf-native-date" value={filter} onChange={e=>setFilter(e.target.value)}><option value="all">全部</option><option value="enabled">已启用</option><option value="disabled">未启用</option></select></label></div>
 <Spin spinning={busy&&!data}><div className="cf-native-metrics">{[['全局调度',data?data.schedulerEnabled?'已开启':'已关闭':'—'],['调度时区',data?.timezone||'—'],['已配置定时的流程',data?.flows.length??'—'],['错过执行时',data?data.misfirePolicy==='skip'?'跳过':'补跑一次':'—']].map(([label,v])=><Card key={label}><div className="cf-native-metric-label">{label}</div><MetricValue className="cf-native-number" value={v}/></Card>)}</div></Spin>
 {coverage&&<Card title="同刻触发冲突检查" className="cf-native-section"><p className="cf-native-muted">检查窗口（{coverage.timezone}，结束不含）：{format(coverage.from,coverage.timezone)} – {format(coverage.requestedUntil,coverage.timezone)}。检查 {coverage.checkedEvents} 个已启用流程触发事件。</p>
 {!coverage.complete&&<Banner type="warning" closeIcon={null} description={'覆盖不完整，检查至 '+format(coverage.until,coverage.timezone)+'（不含）；'+(coverage.excludedFlows?.length?'无法检查：'+coverage.excludedFlows.map(f=>f.name).join('、')+'；':'')+'未检查区间或流程不能视为无冲突。'}/>}
 {coverage.conflictCount>0?<Banner type="warning" closeIcon={null} description={'发现 '+coverage.conflictCount+' 个同刻触发时间（'+(data?.schedulerEnabled?'已启用调度':'潜在计划，全局调度已关闭')+'），请考虑并发上限和错峰。'+(coverage.resultsTruncated?' 仅展示前 '+conflicts.length+' 项。':'')}/>:coverage.complete?<Tag color="green">检查窗口内没有已启用流程的同刻触发冲突</Tag>:null}
 {conflicts.length>0&&<details className="cf-native-details"><summary>查看同刻触发明细（{conflicts.length} 项）</summary><div className="cf-native-table"><Table rowKey="instant" dataSource={conflicts} pagination={{pageSize:10}} columns={[{title:'时间（'+coverage.timezone+'）',dataIndex:'instant',render:(v:string)=><time className="cf-inline-value" title={v}>{format(v,coverage.timezone)}</time>},{title:'参与流程与本地时间',dataIndex:'participants',render:(v:Participant[])=><div className="cf-native-details">{v.map(f=><div key={f.id}><a href={'/app/editor?id='+encodeURIComponent(f.id)} className="cf-native-link">{f.name}</a> <span className="cf-native-muted"><time className="cf-inline-value" title={f.localTime}>{f.localTime.replace('T',' ')}</time> · {f.timezone}</span></div>)}</div>} ]}/></div></details>}</Card>}
 {!coverage&&data&&<Banner type="warning" description="服务端未返回冲突覆盖信息，不能判定为无冲突。" closeIcon={null}/>}
 <Card title="七日计划"><div className="cf-native-table"><Table rowKey="day" columns={columns} dataSource={rows} pagination={false} empty={<div className="cf-native-empty">暂无计划数据</div>}/></div></Card>
 </div>
}

import {useCallback,useEffect,useRef,useState} from 'react';
import {Banner,Button,Card,Modal,Spin,Table,Tag} from '@douyinfe/semi-ui';
import {canRun,read,post,errorMessage,statusColor,statusLabels,triggerLabels,num} from '../../../services/operational';
import '../../operational.css';
import {MetricValue,Cell} from '../../shared/workbench';
type Task={executionId:string;flowName:string;state:string;nodeName?:string;completedNodes?:number;outputCount?:number;startedAt?:number;queuedAt?:number;queuePosition?:number;triggerType?:string;admissionLimited?:boolean;timeoutRequested?:boolean};
type Tasks={active:number;queued:number;maxConcurrent:number;queueCapacity:number;cluster?:{enabled:boolean;active:number;limit:number};totalActive?:number;taskTimeoutMs?:number;queuePayloadProtection?:string;queuePayloadErrors?:number;schedulerEnabled:boolean;timezone:string;misfirePolicy:string;items:Task[]};
const actions:Record<string,string>={prioritize:'置顶',pause:'暂停',unpause:'恢复',cancel:'取消'};
type Pending={row:Task;action:string};
export default function TasksView(){
 const [data,setData]=useState<Tasks>();const [error,setError]=useState('');const [busy,setBusy]=useState(false);const [allowed,setAllowed]=useState(false);
 const [pending,setPending]=useState<Pending>();const [submitting,setSubmitting]=useState(false);const [actionError,setActionError]=useState('');
 const [updated,setUpdated]=useState('');const request=useRef<AbortController>();const running=useRef(false);const mounted=useRef(false);
 const load=useCallback(async()=>{if(running.current)return;running.current=true;const ctrl=new AbortController();request.current=ctrl;setBusy(true);
  try{const d=await read<Tasks>('/crawler/executions/tasks',undefined,ctrl.signal);if(!ctrl.signal.aborted){setData(d);setError('');setUpdated(new Date().toLocaleTimeString('zh-CN'))}}
  catch(e){if(!ctrl.signal.aborted)setError(errorMessage(e));}
  finally{running.current=false;if(!ctrl.signal.aborted)setBusy(false);}
 },[]);
 useEffect(()=>{mounted.current=true;const ctrl=new AbortController();void canRun(ctrl.signal).then(v=>{if(!ctrl.signal.aborted)setAllowed(v)}).catch(()=>{});void load();const t=setInterval(()=>{if(!document.hidden)void load()},3000);return()=>{mounted.current=false;ctrl.abort();request.current?.abort();running.current=false;clearInterval(t)}},[load]);
 async function perform(){
  if(!pending||submitting)return;setSubmitting(true);setActionError('');
  try{const id=encodeURIComponent(pending.row.executionId);const path=pending.action==='prioritize'?'/crawler/workspace/prioritize?id='+id:'/crawler/executions/'+id+'/'+pending.action;
    await post(path);if(mounted.current){setPending(undefined);void load()}}
  catch(e){if(mounted.current)setActionError('操作未确认完成，请核对任务最新状态后再尝试：'+errorMessage(e))}
  finally{if(mounted.current)setSubmitting(false)}
 }
 const cols=[{title:'流程名称',dataIndex:'flowName',render:(v:string,row:Task)=><Cell v={v||row.executionId}/>},
 {title:'任务状态',dataIndex:'state',render:(v:string,row:Task)=><div className="cf-native-details"><Tag color={statusColor(v)}>{statusLabels[v]||v}{v==='QUEUED'&&row.queuePosition?' #'+row.queuePosition:''}</Tag><span className="cf-native-muted">{row.admissionLimited===false?'其他入口':triggerLabels[row.triggerType||'']||'—'}{row.timeoutRequested?' · 超时取消中':''}</span></div>},
 {title:'当前节点',dataIndex:'nodeName',render:(v:string)=><Cell v={v}/>},{title:'已完成节点',dataIndex:'completedNodes'},{title:'输出行数',dataIndex:'outputCount'},
 {title:'持续时间',render:(_:unknown,r:Task)=><span className="cf-inline-value">{r.startedAt||r.queuedAt?Math.max(0,Math.round((Date.now()-(r.startedAt||r.queuedAt||Date.now()))/1000))+' 秒':'—'}</span>},
 {title:'操作',render:(_:unknown,r:Task)=><div className="cf-native-actions">{allowed&&(r.state==='QUEUED'?['prioritize','cancel']:r.state==='RUNNING'?['pause','cancel']:r.state==='PAUSED'?['unpause','cancel']:[]).map(a=><Button key={a} size="small" type={a==='cancel'?'danger':'primary'} theme="light" disabled={submitting} onClick={()=>{setActionError('');setPending({row:r,action:a})}}>{actions[a]}</Button>)}<a href={'/app/executions?executionId='+encodeURIComponent(r.executionId)+'&detailTab=overview'} className="cf-native-link">执行详情 ↗</a><a href={'/app/executions?executionId='+encodeURIComponent(r.executionId)+'&detailTab=progress'} className="cf-native-link">节点与明细</a></div>}];
 return <div className="cf-native-page"><div className="cf-native-head"><div><h1 className="cf-native-title">任务中心</h1><p className="cf-native-sub">实时任务、并发限制与调度队列 · 自动每 3 秒刷新{updated?' · '+updated:''}</p></div><div className="cf-native-actions"><Button onClick={load} loading={busy}>刷新</Button></div></div>
 {error&&<Banner type="warning" description={'读取任务失败：'+error+'；保留上次成功的数据。'} closeIcon={null}/>}
 <Spin spinning={busy&&!data}><div className="cf-native-metrics">{[['运行中',data?.active],['等待队列',data?.queued],['并发上限',data?.cluster?.enabled?data.cluster.limit:data?.maxConcurrent],['队列容量',data?.queueCapacity]].map(([label,value])=><Card key={label} className="cf-native-metric"><div className="cf-native-metric-label">{label}</div><MetricValue className="cf-native-number" value={num(value as number|undefined)}/></Card>)}</div></Spin>
 <Card title="调度与持久化策略">{data?<><div className="cf-native-actions"><Tag color={data.schedulerEnabled?'green':'grey'}>自动调度{data.schedulerEnabled?'已开启':'已关闭'}</Tag><Tag>{data.timezone}</Tag><Tag>错过执行：{data.misfirePolicy==='fire-once'?'补跑一次':'跳过'}</Tag></div><p className="cf-native-muted">集群运行中 {data.cluster?.active??data.totalActive??data.active} 个 · 正式执行超时：{data.taskTimeoutMs?data.taskTimeoutMs+' ms':'未开启'} · 排队参数：{data.queuePayloadProtection==='ENCRYPTED'?'加密持久化':'仅在内存，重启不可恢复'}</p>{Boolean(data.queuePayloadErrors)&&<Banner type="warning" description={data.queuePayloadErrors+' 条参数无法解密，请核对集群密钥。'} closeIcon={null}/>}</>:<p className="cf-native-muted">暂无策略数据</p>}</Card>
 <Card title="运行和排队任务" headerExtraContent={!allowed&&<Tag>未获得运行权限，当前只读</Tag>}><div className="cf-native-table"><Table columns={cols} rowKey="executionId" dataSource={data?.items??[]} pagination={false} empty={<div className="cf-native-empty">当前没有运行或排队任务</div>}/></div></Card>
 <Modal title={pending?actions[pending.action]+'任务':'确认操作'} visible={!!pending} onCancel={()=>{if(!submitting)setPending(undefined)}} onOk={perform} confirmLoading={submitting} okText="确认操作" cancelText="取消" closable={!submitting} maskClosable={!submitting}><p>确认{pending?actions[pending.action]:''}「{pending?.row.flowName}」？此操作将真实改变任务状态。</p>{actionError&&<Banner type="danger" description={actionError} closeIcon={null}/>}</Modal>
 </div>
}

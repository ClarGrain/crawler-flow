import {useEffect,useState} from 'react';
import {Banner,Button,Card,Empty,Input,Modal,Pagination,Select,Space,Table,Tag,Toast,Typography} from '@douyinfe/semi-ui';
import {IconRefresh,IconSearch} from '@douyinfe/semi-icons';
import {api} from '../../../services/api';
import {useResource,fmtTime,type Row} from '../../shared/workbench';
import {AlertTools} from './AlertTools';
import {useAuthStore} from '../../../stores/auth';
interface Envelope<T>{code:number;message?:string;data:T}
interface Page<T>{content:T[];totalElements:number}
interface AlertRecord{id:string;ruleId:string;ruleName:string;flowId?:string;flowName?:string;level:string;message:string;status:string;notified:string;createDate?:string}
interface Rule{id:string;name:string;flowId?:string;type:string;threshold?:number;windowMinutes?:number;minSamples?:number;cooldownMinutes?:number;webhookUrl?:string;enabled:string}
interface Summary{openCount:number;todayCount:number;latest:AlertRecord[]}
interface Delivery{attempts?:number;last_error?:string;next_retry?:string;process_note?:string;last_attempt?:string;resolved_at?:string;handled_by?:string}
const {Title,Text}=Typography;
const states:Record<string,string>={OPEN:'未处理',ACK:'已确认',RESOLVED:'已恢复'};
const types:Record<string,string>={MIN_ROWS:'最低输出行数',EMPTY_STREAK:'连续空输出',SLOW_EXECUTION:'执行过慢 (ms)',STORAGE_FAILURE:'结果保存失败',FAILURE_RATE:'失败率',CONSECUTIVE_FAILURES:'连续失败'};
function errorMessage(e:unknown){return (e as {response?:{data?:{message?:string}}}).response?.data?.message || (e instanceof Error?e.message:'请求失败');}
function unwrap<T>(r:Envelope<T>):T{if(r.code!==1)throw Error(r.message||'操作失败');return r.data;}
const text=(v:unknown)=>v==null||v===''?'—':String(v);

export default function AlertView(){
  const user=useAuthStore(s=>s.user);
  const canRule=!!user&&(!user.authEnabled||user.role==='admin'||!!user.permissions?.includes('rule'));
  const canResolve=!!user&&(!user.authEnabled||user.role==='admin'||!!user.permissions?.includes('resolve'));
  const [refresh,setRefresh]=useState(0),[summary,setSummary]=useState<Summary|null>(null),[rules,setRules]=useState<Rule[]>([]);
  const [records,setRecords]=useState<AlertRecord[]>([]),[total,setTotal]=useState(0),[page,setPage]=useState(1),[size,setSize]=useState(20);
  const [status,setStatus]=useState(''),[ruleQuery,setRuleQuery]=useState('');
  const [summaryLoading,setSummaryLoading]=useState(false),[recordsLoading,setRecordsLoading]=useState(false);
  const [summaryError,setSummaryError]=useState(''),[rulesError,setRulesError]=useState(''),[recordsError,setRecordsError]=useState('');
  const [delivery,setDelivery]=useState<AlertRecord|null>(null),[deliveryInfo,setDeliveryInfo]=useState<Delivery|null>(null);
  const [deliveryError,setDeliveryError]=useState(''),[deliveryLoading,setDeliveryLoading]=useState(false);
  const flows=useResource<Row[]>('/crawler/other'),owners=useResource<Row[]>(records.length?'/alerts/records/owners?'+new URLSearchParams(records.map(r=>['ids',String(r.id)])).toString():undefined);
  const [action,setAction]=useState<{kind:'ack'|'resolve';record:AlertRecord}|null>(null),[note,setNote]=useState(''),[saving,setSaving]=useState(false);
  useEffect(()=>{
    const c=new AbortController();setSummaryLoading(true);setSummaryError('');setRulesError('');
    const loadSummary=api.get<Envelope<Summary>>('/alerts/summary',{signal:c.signal}).then(({data})=>{if(!c.signal.aborted)setSummary(unwrap(data));})
      .catch(e=>{if(!c.signal.aborted){setSummary(null);setSummaryError(errorMessage(e));}});
    const loadRules=api.get<Envelope<Rule[]>>('/alerts/rules',{signal:c.signal}).then(({data})=>{if(!c.signal.aborted)setRules(unwrap(data));})
      .catch(e=>{if(!c.signal.aborted){setRules([]);setRulesError(errorMessage(e));}});
    Promise.all([loadSummary,loadRules]).finally(()=>{if(!c.signal.aborted)setSummaryLoading(false);});
    return ()=>c.abort();
  },[refresh]);
  useEffect(()=>{
    const c=new AbortController();setRecordsLoading(true);setRecordsError('');
    api.get<Page<AlertRecord>>('/alerts/records',{params:{status:status||undefined,page,limit:size},signal:c.signal}).then(({data})=>{
      if(c.signal.aborted)return;
      if(!Array.isArray(data?.content)||!Number.isFinite(data?.totalElements))throw Error("告警记录响应格式异常，请刷新重试");
      setRecords(data.content);setTotal(data.totalElements);
    }).catch(e=>{if(!c.signal.aborted){setRecords([]);setTotal(0);setRecordsError(errorMessage(e));}})
      .finally(()=>{if(!c.signal.aborted)setRecordsLoading(false);});
    return ()=>c.abort();
  },[status,page,size,refresh]);
  useEffect(()=>{
    if(!delivery)return;
    const c=new AbortController();setDeliveryLoading(true);setDeliveryInfo(null);setDeliveryError('');
    api.get<Envelope<Delivery>>('/alerts/records/delivery',{params:{id:delivery.id},signal:c.signal}).then(({data})=>{
      if(!c.signal.aborted)setDeliveryInfo(unwrap(data));})
      .catch(e=>{if(!c.signal.aborted)setDeliveryError(errorMessage(e));})
      .finally(()=>{if(!c.signal.aborted)setDeliveryLoading(false);});
    return ()=>c.abort();
  },[delivery]);
  function openAction(kind:'ack'|'resolve',record:AlertRecord){setAction({kind,record});setNote('');}
  async function confirmAction(){
    if(!action||!canResolve)return;
    if(action.kind==='resolve'&&!note.trim()){Toast.warning('填写处理说明后才能确认恢复');return;}
    setSaving(true);
    try{
      const params={id:action.record.id,...(action.kind==='resolve'?{note:note.trim()}: {})};
      unwrap((await api.post<Envelope<AlertRecord>>('/alerts/records/'+action.kind,null,{params})).data);
      Toast.success(action.kind==='ack'?'告警已确认':'已标记恢复');setAction(null);setPage(1);setRefresh(v=>v+1);
    }catch(e){Toast.error(errorMessage(e));}finally{setSaving(false);}
  }
  const recordColumns=[
    {title:'发生时间',dataIndex:'createDate',width:165,render:text},
    {title:'级别',dataIndex:'level',width:95,render:(v:string)=><Tag color={v==='CRITICAL'?'red':v==='WARN'?'orange':'grey'}>{v==='CRITICAL'?'严重':v==='WARN'?'警告':text(v)}</Tag>},
    {title:'规则 / 流程',dataIndex:'ruleName',width:190,render:(v:string,row:AlertRecord)=><div><Text strong>{text(v)}</Text><div><Text type="secondary">{row.flowName||'—'}</Text></div></div>},
    {title:'告警内容',dataIndex:'message',width:300,render:(v:string)=><div style={{whiteSpace:'normal',overflowWrap:'anywhere'}}>{text(v)}</div>},
    {title:'状态',dataIndex:'status',width:110,render:(v:string)=><Tag color={v==='OPEN'?'red':v==='ACK'?'orange':v==='RESOLVED'?'green':'grey'}>{states[v]||v}</Tag>},
    {title:'负责人',dataIndex:'owner',width:150,render:(_:unknown,row:AlertRecord)=>{const owner=owners.data?.find(x=>x.alert_id===row.id);return <>{owner?.assignee??'未指派'}{owner?.assigned_at&&<div><Text type="secondary">{fmtTime(owner.assigned_at)}</Text></div>}</>}},
    {title:'通知投递',dataIndex:'notified',width:110,render:(v:string)=><Tag color={v==='1'?'green':'grey'}>{v==='1'?'已通知':'未通知'}</Tag>},
    {title:'操作',dataIndex:'id',width:230,render:(_:string,row:AlertRecord)=><Space wrap>
      <Button theme="borderless" size="small" onClick={()=>setDelivery(row)}>投递详情</Button>
      {canResolve&&row.status==='OPEN'&&<Button size="small" onClick={()=>openAction('ack',row)}>确认</Button>}
      {canResolve&&row.status!=='RESOLVED'&&<Button type="primary" size="small" onClick={()=>openAction('resolve',row)}>标记恢复</Button>}
    </Space>},
  ];
  const ruleList=rules.filter(r=>!ruleQuery.trim()||[r.name,r.type,types[r.type],r.flowId].some(x=>x?.toLowerCase().includes(ruleQuery.trim().toLowerCase())));
  const ruleColumns=[
    {title:'规则名称',dataIndex:'name',width:180,render:(v:string)=><Text strong>{v}</Text>},
    {title:'适用流程',dataIndex:'flowId',width:155,render:(v:string)=>v?(flows.data?.find(r=>r.id===v)?.name??'流程 #'+v):'全部流程'},
    {title:'类型',dataIndex:'type',width:170,render:(v:string)=>types[v]||v},
    {title:'阈值',dataIndex:'threshold',width:110,render:(v:number,r:Rule)=>v==null?'—':r.type==='FAILURE_RATE'?(v<=1?v*100:v)+'%':r.type==='SLOW_EXECUTION'?v+' ms':String(v)},
    {title:'窗口 / 最少样本 / 冷却',dataIndex:'windowMinutes',width:220,render:(v:number,row:Rule)=><div>{text(v)} 分钟 / {text(row.minSamples)} 次 / {text(row.cooldownMinutes)} 分钟</div>},
    {title:'通知',dataIndex:'webhookUrl',width:100,render:(url:string)=>url?'已配置':'未配置'},
    {title:'状态',dataIndex:'enabled',width:100,render:(v:string)=><Tag color={v==='1'?'green':'grey'}>{v==='1'?'已启用':'未启用'}</Tag>},
  ];
  return <div className="space-y-4">
    <div className="flex items-start justify-between gap-4 flex-wrap">
      <div><Title heading={3} style={{margin:0}}>告警中心</Title><Text type="secondary">监控异常、跟踪告警记录、确认及恢复问题。</Text></div>
      <Button icon={<IconRefresh/>} loading={summaryLoading||recordsLoading} onClick={()=>setRefresh(v=>v+1)}>刷新</Button>
    </div>

    {summaryError&&<Banner type="danger" closeIcon={null} description={summaryError}/>}
    <div className="grid gap-3 grid-cols-2 md:grid-cols-4">
      <Card bodyStyle={{padding:'18px'}}><Text type="secondary">未处理告警</Text><Title heading={2}>{summary?summary.openCount:'—'}</Title></Card>
      <Card bodyStyle={{padding:'18px'}}><Text type="secondary">今日告警</Text><Title heading={2}>{summary?summary.todayCount:'—'}</Title></Card>
      <Card bodyStyle={{padding:'18px'}}><Text type="secondary">告警规则</Text><Title heading={2}>{rulesError?'—':rules.length}</Title></Card>
      <Card bodyStyle={{padding:'18px'}}><Text type="secondary">已启用规则</Text><Title heading={2}>{rulesError?'—':rules.filter(r=>r.enabled==='1').length}</Title></Card>
    </div>
    <Card title="告警记录" headerLine={false} headerExtraContent={<Text type="secondary">共 {total} 条</Text>}>
      <Space wrap style={{marginBottom:16}}>
        <Text type="secondary">状态筛选</Text>
        <Select style={{width:170}} value={status} onChange={v=>{setStatus(String(v||''));setPage(1);}}
          optionList={[{label:'全部',value:''},...Object.entries(states).map(([value,label])=>({label,value}))]}/>
      </Space>
      {recordsError&&<Banner type="danger" closeIcon={null} description={recordsError}/>}
      <Table columns={recordColumns} dataSource={records} rowKey="id" loading={recordsLoading} pagination={false} scroll={{x:1200}} empty={<Empty description="当前没有匹配的告警记录"/>}/>
      <div className="mt-4 flex justify-end"><Pagination total={total} currentPage={page} pageSize={size} showSizeChanger pageSizeOpts={[10,20,50,100]} onPageChange={setPage} onPageSizeChange={n=>{setSize(n);setPage(1);}}/></div>
    </Card>
    <Card title="规则列表" headerLine={false}>
      {rulesError&&<Banner type="danger" closeIcon={null} description={rulesError}/>}
      <Input value={ruleQuery} onChange={setRuleQuery} showClear prefix={<IconSearch/>} placeholder="搜索规则名称或类型" style={{maxWidth:300,marginBottom:16}}/>
      <Table columns={ruleColumns} dataSource={ruleList} rowKey="id" loading={summaryLoading} pagination={{pageSize:20}} scroll={{x:980}} empty={<Empty description="暂无匹配规则"/>}/>
    </Card>
    <AlertTools rules={rules} records={records} owners={owners}  canRule={canRule} canResolve={canResolve} onRefresh={()=>setRefresh(v=>v+1)}/>
    <Modal visible={!!delivery} title="通知投递与处理记录" width={620} onCancel={()=>setDelivery(null)} footer={<Button onClick={()=>setDelivery(null)}>关闭</Button>}>
      {deliveryLoading&&<Text type="secondary">正在读取详细记录…</Text>}
      {deliveryError&&<Banner type="danger" closeIcon={null} description={deliveryError}/>}
      {deliveryInfo&&<div className="space-y-3">
        <div>投递次数：{deliveryInfo.attempts??0}</div><div>最近投递：{text(deliveryInfo.last_attempt)}</div>
        <div>最近错误：{text(deliveryInfo.last_error)}</div><div>下次重试：{text(deliveryInfo.next_retry)}</div>
        <div>处理说明：{text(deliveryInfo.process_note)}</div><div>处理人：{text(deliveryInfo.handled_by)}</div><div>恢复时间：{text(deliveryInfo.resolved_at)}</div>
      </div>}
    </Modal>
    <Modal visible={!!action} title={action?.kind==='ack'?'确认告警':'标记恢复'} confirmLoading={saving} onCancel={()=>{if(!saving)setAction(null);}} onOk={confirmAction}>
      <div className="space-y-3">
        <Text>{action?.record.message}</Text>
        {action?.kind==='resolve'&&<Input value={note} onChange={setNote} maxLength={1000} placeholder="请填写处理说明（必填）"/>}
        <Text type="secondary">{action?.kind==='ack'?'确认表示已知悉该告警，不代表问题已经恢复。':'确认问题已恢复后再提交处理说明。'}</Text>
      </div>
    </Modal>
  </div>;
}

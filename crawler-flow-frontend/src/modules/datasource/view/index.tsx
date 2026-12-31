import {confirmDialog} from '../../../services/dialog';
import {useEffect, useMemo, useState} from 'react';
import {Banner, Button, Card, Empty, Input, Modal, Space, Table, Tag, Typography} from '@douyinfe/semi-ui';
import {IconRefresh, IconSearch} from '@douyinfe/semi-icons';
import {mutate,useOperation} from '../../shared/workbench';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
interface Source {
  id:string; name?:string; driverClassName?:string; createDate?:string;
}
interface SourceUsage {
  usageCount:number; otherTenantCount:number;
  flows:Array<{id:string;name:string;archived:boolean}>;
  health:{status:string;durationMs?:number;checkedAt?:string|number;automatic?:string;checkMinutes?:number;failureCount?:number;lastError?:string};
}
interface Envelope<T>{code:number;message?:string;data:T}
function errorMessage(error:unknown){return (error as {response?:{data?:{message?:string}}}).response?.data?.message || (error instanceof Error ? error.message : '请求失败');}
const {Title,Text}=Typography;

export default function DatasourceView(){
  const user=useAuthStore(s=>s.user);
  const canConfigure=!!user && (!user.authEnabled || user.role==='admin' || user.role==='editor'&&user.permissions?.includes('source'));
  const [sources,setSources]=useState<Source[]>([]);
  const [query,setQuery]=useState('');
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState('');
  const [refresh,setRefresh]=useState(0);
  const op=useOperation(()=>setRefresh(r=>r+1));
  const [selected,setSelected]=useState<Source|null>(null);
  const [usage,setUsage]=useState<SourceUsage|null>(null);
  const [usageError,setUsageError]=useState('');
  const [usageLoading,setUsageLoading]=useState(false);

  useEffect(()=>{
    const controller=new AbortController();
    setLoading(true);setError('');
    api.get<Source[]>('/datasource/all',{signal:controller.signal}).then(({data})=>{
      if(!controller.signal.aborted){if(!Array.isArray(data))throw Error('数据源列表响应格式异常');setSources(data);}
    }).catch(e=>{if(!controller.signal.aborted){setError(errorMessage(e));setSources([]);}})
      .finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return ()=>controller.abort();
  },[refresh]);
  useEffect(()=>{
    if(!selected)return;
    const controller=new AbortController();
    setUsage(null);setUsageLoading(true);setUsageError('');
    api.get<Envelope<SourceUsage>>('/datasource/usage',{params:{id:selected.id},signal:controller.signal}).then(({data})=>{
      if(data.code!==1)throw Error(data.message||'无法读取数据源依赖');
      if(!controller.signal.aborted)setUsage(data.data);
    }).catch(e=>{if(!controller.signal.aborted)setUsageError(errorMessage(e));})
      .finally(()=>{if(!controller.signal.aborted)setUsageLoading(false);});
    return ()=>controller.abort();
  },[selected]);
  const visible=useMemo(()=>{
    const key=query.trim().toLowerCase();
    return sources.filter(item=>!key||[item.name,item.driverClassName].some(v=>v?.toLowerCase().includes(key)));
  },[sources,query]);
  const columns=[
    {title:'数据源名称',dataIndex:'name',render:(v:string)=>v||'未命名数据源'},
    {title:'数据库驱动',dataIndex:'driverClassName',render:(v:string)=><Text code>{v||'—'}</Text>},
    {title:'创建时间',dataIndex:'createDate',width:180,render:(v:string)=>v||'—'},
    {title:'操作',dataIndex:'id',width:260,render:(_:string,row:Source)=>(
      <Space wrap>
        <Button size="small" theme="borderless" onClick={()=>setSelected(row)}>引用 / 健康</Button>
        {canConfigure && <a href={'/app/datasource-edit?id='+encodeURIComponent(row.id)}>编辑</a>}
        {canConfigure && <a href={'/app/datasource-schema?id='+encodeURIComponent(row.id)}>表结构</a>}
        {canConfigure&&<Button size="small" disabled={!!op.busy} onClick={()=>void op.run('test',()=>mutate('/datasource/test-saved',undefined,{id:row.id}),'连接检测完成')}>连接测试</Button>}
        {canConfigure&&<Button size="small" type="danger" disabled={!!op.busy} onClick={async ()=>{if((await confirmDialog('删除数据源 '+row.name+'？系统将检查引用关系。')))void op.run('remove',()=>mutate('/datasource/remove',undefined,{id:row.id}),'数据源已删除')}}>删除</Button>}
      </Space>
    )},
  ];
  return (
    <div className="space-y-4">
      <div className="flex items-start justify-between gap-4 flex-wrap">
        <div><Title heading={3} style={{margin:0}}>数据源管理</Title><Text type="secondary">查看当前租户的数据连接及其引用关系。</Text></div>
        <Space>
          <Button icon={<IconRefresh/>} onClick={()=>setRefresh(r=>r+1)} loading={loading}>刷新</Button>
          {canConfigure&&<Button theme="solid" onClick={()=>location.assign('/app/datasource-edit')}>添加数据源</Button>}
        </Space>
      </div>

      {op.error&&<Banner type="danger" description={op.error}/>} {op.message&&<Banner type="success" description={op.message}/>}
      {error&&<Banner type="danger" closeIcon={null} description={error}/>}
      <Card headerLine={false} title="连接列表" headerExtraContent={<Text type="secondary">共 {sources.length} 个数据源</Text>}>
        <div className="mb-4 flex gap-3 items-center flex-wrap">
          <Input prefix={<IconSearch/>} value={query} onChange={setQuery} showClear placeholder="搜索名称或驱动" style={{maxWidth:320}}/>
          {query&&<Text type="secondary">匹配 {visible.length} 项</Text>}
        </div>
        <Table columns={columns} dataSource={visible} rowKey="id" loading={loading}
          pagination={{pageSize:20}} scroll={{x:700}} empty={<Empty description={query?'没有匹配的数据源':'暂无数据源'}/>}/>
      </Card>
      <Modal title={selected?.name ? selected.name+' · 引用与健康':'引用与健康'} visible={!!selected}
        onCancel={()=>setSelected(null)} footer={<Button onClick={()=>setSelected(null)}>关闭</Button>} width={640}>
        {usageLoading&&<Text type="secondary">正在读取引用关系…</Text>}
        {usageError&&<Banner type="danger" closeIcon={null} description={usageError}/>}
        {usage&&!usageLoading&&<div className="space-y-3">
          <div><Text strong>连接状态：</Text><Tag color={usage.health.status==='OK'?'green':usage.health.status==='FAILED'?'red':'grey'}>{usage.health.status==='OK'?'正常':usage.health.status==='FAILED'?'异常':'未检测'}</Tag></div>
          <div>最近检测：{usage.health.checkedAt ? typeof usage.health.checkedAt==='number'?new Date(usage.health.checkedAt).toLocaleString():usage.health.checkedAt : '无'}{usage.health.durationMs!=null&&' · '+usage.health.durationMs+' ms'}</div>
          <div>自动检查：{usage.health.automatic==='1'?'已启用（每 '+(usage.health.checkMinutes??15)+' 分钟）':'未启用'}</div>
          {usage.health.failureCount!=null&&<div>连续失败：{usage.health.failureCount} 次</div>}
          {usage.health.lastError&&<Banner type="warning" closeIcon={null} description={usage.health.lastError}/>}
          <Title heading={6}>引用流程 ({usage.usageCount})</Title>
          {!usage.flows?.length&&<Text type="secondary">当前租户没有引用流程。</Text>}
          {(usage.flows||[]).map(flow=><div key={flow.id}><a href={flow.archived?'/app/trash':'/app/editor?id='+encodeURIComponent(flow.id)}>{flow.name}</a>{flow.archived&&'（回收站）'}</div>)}
          {!!usage.otherTenantCount&&<Text type="secondary">另有 {usage.otherTenantCount} 个其他租户流程引用，详情不显示。</Text>}
          {selected&&canConfigure&&<a href={'/app/datasource-schema?id='+encodeURIComponent(selected.id)}>连接检测、策略配置与表映射</a>}
        </div>}
      </Modal>
    </div>
  );
}

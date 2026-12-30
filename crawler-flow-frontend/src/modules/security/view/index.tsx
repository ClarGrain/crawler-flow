import {useEffect,useMemo,useState} from 'react';
import {Banner,Button,Card,Empty,Input,Modal,Pagination,Select,Space,Table,Tag,Typography,Toast} from '@douyinfe/semi-ui';
import {IconRefresh,IconSearch} from '@douyinfe/semi-icons';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
interface Envelope<T>{code:number;message?:string;data:T}
interface Credential{id:string;name:string;type:string;domain?:string;enabled:string;masked?:string;expiresAt?:string;expiryStatus?:string;daysLeft?:number;allowedFlows?:string;lastProbeStatus?:string;lastProbeAt?:string;probeBlocked?:boolean;keyCurrent?:boolean;remark?:string;decryptError?:string}
interface CredentialList{items:Credential[];keyConfigured:boolean;keyDevMode?:boolean;warnDays?:number}
interface UserRow{username:string;tenantId?:string;role:string;enabled:string;createDate?:string;lastLogin?:string}
interface AuditRow{username?:string;action?:string;target?:string;detail?:string;ip?:string;createDate?:string}
type Tab='credentials'|'users'|'audit';
const {Title,Text}=Typography;
const roles:Record<string,string>={admin:'管理员',editor:'编辑者',operator:'操作员',viewer:'查看者'};
const expiry:Record<string,string>={ok:'正常',expiring:'即将过期',expired:'已过期',none:'未设过期'};
function errorMessage(e:unknown){return (e as {response?:{data?:{message?:string}}}).response?.data?.message || (e instanceof Error?e.message:'请求失败');}
function unwrap<T>(response:Envelope<T>):T{if(response.code!==1)throw Error(response.message||'请求失败');return response.data;}
const text=(v:unknown)=>v===null||v===undefined||v===''?'—':String(v);

function CredentialsPanel({canEdit}:{canEdit:boolean}){
  const [items,setItems]=useState<CredentialList|null>(null);
  const [busy,setBusy]=useState(false),[error,setError]=useState(''),[refresh,setRefresh]=useState(0);
  const [query,setQuery]=useState(''),[filter,setFilter]=useState('all'),[mutation,setMutation]=useState<Credential|null>(null),[saving,setSaving]=useState(false);
  useEffect(()=>{
    const c=new AbortController();setBusy(true);setError('');
    api.get<Envelope<CredentialList>>('/crawler/credentials',{signal:c.signal}).then(r=>{if(!c.signal.aborted)setItems(unwrap(r.data));})
      .catch(e=>{if(!c.signal.aborted){setError(errorMessage(e));setItems(null);}})
      .finally(()=>{if(!c.signal.aborted)setBusy(false);});return ()=>c.abort();
  },[refresh]);
  const filtered=useMemo(()=>{
    const lower=query.toLowerCase().trim();
    return (items?.items||[]).filter(c=>(filter==='all'||filter==='disabled'&&c.enabled!=='1'||filter===c.expiryStatus&&c.enabled==='1')
      &&(!lower||[c.name,c.domain,c.type,c.allowedFlows].some(s=>s?.toLowerCase().includes(lower))));
  },[items,query,filter]);
  async function setEnabled(){
    if(!mutation||!canEdit)return;
    setSaving(true);
    try{
      unwrap((await api.post<Envelope<Credential>>('/crawler/credentials/enable',null,{params:{id:mutation.id,enabled:mutation.enabled==='1'?'0':'1'}})).data);
      Toast.success('凭据状态已更新');setMutation(null);setRefresh(v=>v+1);
    }catch(e){Toast.error(errorMessage(e));}finally{setSaving(false);}
  }
  const columns=[
    {title:'凭据名称',dataIndex:'name',width:165,render:(value:string,row:Credential)=><div><Text strong>{value}</Text>{row.remark&&<div><Text type="secondary">{row.remark}</Text></div>}</div>},
    {title:'类型 / 域名',dataIndex:'type',width:178,render:(value:string,row:Credential)=><div>{value}<div><Text type="secondary">{row.domain||'未限制域名'}</Text></div></div>},
    {title:'脱敏内容',dataIndex:'masked',width:160,render:(value:string)=><Text code>{text(value)}</Text>},
    {title:'过期时间',dataIndex:'expiresAt',width:175,render:(value:string,row:Credential)=><div>{text(value)}{row.daysLeft!=null&&<div><Text type="secondary">剩余 {row.daysLeft} 天</Text></div>}</div>},
    {title:'状态',dataIndex:'expiryStatus',width:135,render:(value:string,row:Credential)=><Space wrap>
      {row.enabled==='1'?<Tag color={value==='expired'?'red':value==='expiring'?'orange':value==='ok'?'green':'grey'}>{expiry[value]||value||'未知'}</Tag>:<Tag color="grey">已禁用</Tag>}
      {row.probeBlocked&&<Tag color="red">探活熔断</Tag>}
      {row.keyCurrent===false&&<Tag color="orange">待密钥迁移</Tag>}
    </Space>},
    {title:'绑定流程',dataIndex:'allowedFlows',width:145,render:(value:string)=>value||'未绑定'},
    {title:'最近探活',dataIndex:'lastProbeStatus',width:150,render:(value:string,row:Credential)=><div>{text(value)}<div><Text type="secondary">{text(row.lastProbeAt)}</Text></div></div>},
    ...(canEdit?[{title:'操作',dataIndex:'id',width:110,render:(_:string,row:Credential)=><Button theme="borderless" size="small" onClick={()=>setMutation(row)} type={row.enabled==='1'?'warning':'primary'}>{row.enabled==='1'?'禁用':'启用'}</Button>}]:[]),
  ];
  return <div className="space-y-4">
    {items&&!items.keyConfigured&&<Banner type={items.keyDevMode?'warning':'danger'} closeIcon={null} description={items.keyDevMode?'当前使用进程内临时开发密钥，重启失效。生产部署请设置 GF_CREDENTIAL_KEY。':'未配置 GF_CREDENTIAL_KEY，凭据加解密已拒绝。请由管理员设置后重启。'}/>}
    {error&&<Banner type="danger" closeIcon={null} description={error}/>}
    <Card title="登录态凭据" headerLine={false} headerExtraContent={<Button icon={<IconRefresh/>} loading={busy} onClick={()=>setRefresh(v=>v+1)}>刷新</Button>}>
      <Space wrap style={{marginBottom:16}}>
        <Input value={query} onChange={setQuery} placeholder="搜索名称、域名、类型或绑定流程" prefix={<IconSearch/>} showClear style={{width:300}}/>
        <Select style={{width:130}} value={filter} onChange={v=>setFilter(String(v))} optionList={[{label:'全部',value:'all'},{label:'正常',value:'ok'},{label:'即将过期',value:'expiring'},{label:'已过期',value:'expired'},{label:'未设过期',value:'none'},{label:'已禁用',value:'disabled'}]}/>
        <Text type="secondary">{filtered.length} 项</Text>
      </Space>
      <Table columns={columns} rowKey="id" dataSource={filtered} loading={busy} pagination={{pageSize:20}}
        scroll={{x:canEdit?1275:1165}} empty={<Empty description={query?'没有匹配的凭据':'暂无凭据'}/>}/>
      <div className="mt-4"><Text type="secondary">此处仅展示脱敏列表与状态；新增、编辑、探活、删除、域名限速、机器人规则检查及代理池管理仍在 </Text><a href="/credentials.html">旧版登录态与限速页面</a>。</div>
    </Card>
    <Modal title={mutation?.enabled==='1'?'禁用凭据':'启用凭据'} visible={mutation!==null} onCancel={()=>{if(!saving)setMutation(null);}} onOk={setEnabled} confirmLoading={saving}>
      {mutation?.enabled==='1'?'禁用此凭据后，引用该凭据的流程可能无法继续运行。':'启用后，符合绑定条件的流程可再次引用此凭据。'}
      {mutation&&<div className="mt-2"><Text strong>{mutation.name}</Text></div>}
    </Modal>
  </div>;
}
function UsersPanel(){
  const [rows,setRows]=useState<UserRow[]>([]);
  const [busy,setBusy]=useState(false),[error,setError]=useState(''),[refresh,setRefresh]=useState(0),[query,setQuery]=useState(''),[role,setRole]=useState('all');
  useEffect(()=>{
    const c=new AbortController();setBusy(true);setError('');
    api.get<UserRow[]>('/auth/users',{signal:c.signal}).then(({data})=>{
      if(!c.signal.aborted){if(!Array.isArray(data))throw Error('用户列表响应格式异常');setRows(data);}
    }).catch(e=>{if(!c.signal.aborted){setRows([]);setError(errorMessage(e));}})
      .finally(()=>{if(!c.signal.aborted)setBusy(false);});
    return ()=>c.abort();
  },[refresh]);
  const visible=rows.filter(r=>(role==='all'||r.role===role)&&[r.username,r.tenantId||'default'].some(v=>v.toLowerCase().includes(query.trim().toLowerCase())));
  const columns=[
    {title:'用户名',dataIndex:'username',render:(v:string)=><Text strong>{v}</Text>},
    {title:'所属租户',dataIndex:'tenantId',render:(v:string)=>v||'default'},
    {title:'角色',dataIndex:'role',render:(v:string)=><Tag>{roles[v]||v}</Tag>},
    {title:'状态',dataIndex:'enabled',render:(v:string)=><Tag color={v==='1'?'green':'grey'}>{v==='1'?'已启用':'已禁用'}</Tag>},
    {title:'创建时间',dataIndex:'createDate',render:text,width:160},
    {title:'最近登录',dataIndex:'lastLogin',render:text,width:160},
  ];
  return <div className="space-y-4">
    {error&&<Banner type="danger" closeIcon={null} description={error}/>}
    <Card title="用户列表" headerLine={false} headerExtraContent={<Button icon={<IconRefresh/>} onClick={()=>setRefresh(r=>r+1)} loading={busy}>刷新</Button>}>
      <Space wrap style={{marginBottom:16}}>
        <Input prefix={<IconSearch/>} value={query} onChange={setQuery} showClear placeholder="用户名或租户" style={{width:250}}/>
        <Select value={role} onChange={v=>setRole(String(v))} style={{width:140}} optionList={[{label:'全部角色',value:'all'},...Object.entries(roles).map(([value,label])=>({value,label}))]}/>
        <Text type="secondary">{visible.length} 位用户</Text>
      </Space>
      <Table columns={columns} dataSource={visible} loading={busy} rowKey="username" pagination={{pageSize:20}} scroll={{x:800}} empty={<Empty description="暂无匹配用户"/>}/>
      <div className="mt-4"><Text type="secondary">新增用户、修改角色、启用/禁用、密码重置及角色权限配置请前往 </Text><a href="/users.html">旧版用户与权限管理</a>。</div>
    </Card>
  </div>;
}
function AuditPanel(){
  const [rows,setRows]=useState<(AuditRow&{key:string})[]>([]),[total,setTotal]=useState(0);
  const [busy,setBusy]=useState(false),[error,setError]=useState(''),[refresh,setRefresh]=useState(0);
  const [input,setInput]=useState(''),[keyword,setKeyword]=useState(''),[page,setPage]=useState(1),[size,setSize]=useState(20);
  useEffect(()=>{
    const c=new AbortController();setBusy(true);setError('');
    api.get<{rows:AuditRow[];total:number}>('/auth/audit',{params:{page,size,keyword},signal:c.signal}).then(({data})=>{
      if(!c.signal.aborted){setRows(data.rows.map((r,i)=>({...r,key:String((page-1)*size+i)})));setTotal(data.total);}
    }).catch(e=>{if(!c.signal.aborted){setRows([]);setTotal(0);setError(errorMessage(e));}})
      .finally(()=>{if(!c.signal.aborted)setBusy(false);});
    return ()=>c.abort();
  },[page,size,keyword,refresh]);
  const columns=[
    {title:'时间',dataIndex:'createDate',width:165,render:text},
    {title:'用户',dataIndex:'username',width:130,render:text},
    {title:'操作',dataIndex:'action',width:145,render:text},
    {title:'目标',dataIndex:'target',width:155,render:text},
    {title:'详情',dataIndex:'detail',width:280,render:text},
    {title:'IP',dataIndex:'ip',width:130,render:text},
  ];
  function search(){setKeyword(input.trim());setPage(1);}
  return <div className="space-y-4">
    {error&&<Banner type="danger" closeIcon={null} description={error}/>}
    <Card title="操作审计" headerLine={false} headerExtraContent={<Button icon={<IconRefresh/>} onClick={()=>setRefresh(v=>v+1)} loading={busy}>刷新</Button>}>
      <Space wrap style={{marginBottom:16}}>
        <Input value={input} onChange={setInput} onEnterPress={search} prefix={<IconSearch/>} showClear placeholder="按用户、操作或目标查询" style={{width:280}}/>
        <Button onClick={search}>查询</Button>
        <Text type="secondary">共 {total} 条记录</Text>
      </Space>
      <Table columns={columns} dataSource={rows} rowKey="key" loading={busy} pagination={false} scroll={{x:1000}} empty={<Empty description="暂无审计记录"/>}/>
      <div className="flex justify-end mt-4"><Pagination total={total} currentPage={page} pageSize={size} showSizeChanger pageSizeOpts={[20,50,100]} onPageChange={setPage} onPageSizeChange={n=>{setSize(n);setPage(1);}}/></div>
      <div className="mt-4"><a href="/audit.html">打开旧版完整审计页</a></div>
    </Card>
  </div>;
}
export default function SecurityView(){
  const user=useAuthStore(s=>s.user);
  const canEdit=!!user&&(!user.authEnabled||user.role==='admin'||!!user.permissions?.includes('credential'));
  const isAdmin=!!user&&(!user.authEnabled||user.role==='admin');
  const canAudit=isAdmin&&(!user?.authEnabled||user.tenantId==='default');
  const [tab,setTab]=useState<Tab>('credentials');
  const active:Tab=tab==='audit'&&!canAudit||tab==='users'&&!isAdmin?'credentials':tab;
  return <div className="space-y-4">
    <div><Title heading={3} style={{margin:0}}>安全管理</Title><Text type="secondary">按当前账号权限查看登录态、用户和审计记录。</Text></div>
    <Banner type="info" closeIcon={null} description="原生界面提供安全信息查询和凭据启停。完整凭据维护、用户与角色权限设置以及高级安全配置仍可使用对应的旧版页面。"/>
    <Space wrap>
      <Button theme={active==='credentials'?'solid':'light'} onClick={()=>setTab('credentials')}>登录态与限速</Button>
      {isAdmin&&<Button theme={active==='users'?'solid':'light'} onClick={()=>setTab('users')}>用户与权限</Button>}
      {canAudit&&<Button theme={active==='audit'?'solid':'light'} onClick={()=>setTab('audit')}>操作审计</Button>}
    </Space>
    {active==='credentials'&&<CredentialsPanel canEdit={canEdit}/>}
    {active==='users'&&isAdmin&&<UsersPanel/>}
    {active==='audit'&&canAudit&&<AuditPanel/>}
  </div>;
}

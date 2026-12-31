import {useEffect,useRef,useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {Banner,Button,Input,Modal,Select,Space,Table,Tag,Toast,Typography} from '@douyinfe/semi-ui';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
import './style.css';
import {ImportFlow,ParameterRun,BatchOrganize} from './WorkflowTools';

type Flow={id:string;name:string;cron?:string;enabled:string;createDate?:string|number;lastExecuteTime?:string|number;nextExecuteTime?:string|number;executeCount?:number};
type Label={id:string;folder?:string;tags?:string;pinned?:boolean|number};
type Bean<T>={code:number;message?:string;data:T};
type Page={content:Flow[];totalElements:number};
type Action={title:string;description:string;perform:()=>Promise<void>;danger?:boolean};
const bean=<T,>(result:Bean<T>):T=>{if(result.code!==1)throw new Error(result.message||'操作失败');return result.data;};
const date=(value?:number|string)=>{if(value==null||value==='')return '—';const dt=new Date(value);return Number.isNaN(dt.valueOf())?String(value):dt.toLocaleString('zh-CN',{hour12:false});};
function download(blob:Blob,name:string){
  const url=URL.createObjectURL(blob),link=document.createElement('a');
  link.href=url;link.download=name.replace(/[\\/:*?"<>|]/g,'_');document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),1000);
}
function errorMessage(e:unknown){const err=e as {response?:{data?:{message?:string}};message?:string};return err.response?.data?.message||err.message||'请求失败';}

export default function WorkflowView(){
  const navigate=useNavigate(),user=useAuthStore(s=>s.user);
  const can=(permission:string)=>user?.authEnabled===false||user?.role==='admin'||!!user?.permissions?.includes(permission);
  const [rows,setRows]=useState<Flow[]>([]),[labels,setLabels]=useState<Label[]>([]),[favorites,setFavorites]=useState<string[]>([]);
  const [draft,setDraft]=useState(''),[keyword,setKeyword]=useState(''),[enabled,setEnabled]=useState(''),[folder,setFolder]=useState(''),[tag,setTag]=useState(''),[pinned,setPinned]=useState(false),[favorite,setFavorite]=useState(false);
  const [page,setPage]=useState(1),[limit,setLimit]=useState(20),[total,setTotal]=useState(0),[loading,setLoading]=useState(true),[error,setError]=useState(''),[metadataError,setMetadataError]=useState('');
  const [action,setAction]=useState<Action|null>(null),[busy,setBusy]=useState(false),[runId,setRunId]=useState(''),[recentLoading,setRecentLoading]=useState('');
  const [selected,setSelected]=useState<string[]>([]),[bulkResult,setBulkResult]=useState<{id:string;ok:boolean;message?:string}[]>([]);
  const [organize,setOrganize]=useState<Label|null>(null);
  const [importing,setImporting]=useState(false),[batch,setBatch]=useState(false),[paramFlow,setParamFlow]=useState<Flow|null>(null);
  const [tick,setTick]=useState(0);
  const latest=useRef(0),mutation=useRef(false);
  const refresh=()=>setTick(t=>t+1);
  useEffect(()=>{
    const id=++latest.current,controller=new AbortController();
    setLoading(true);setError('');
    api.get<Page>('/crawler/list',{params:{page,limit,keyword,enabled,folder,tag,pinned:pinned?'1':undefined,favorite:favorite?'1':undefined},signal:controller.signal}).then(({data})=>{
      if(latest.current!==id)return;
      if(!Array.isArray(data.content)||typeof data.totalElements!=='number')throw new Error('爬虫分页响应无效');
      setRows(data.content);setTotal(data.totalElements);
      if(data.totalElements>0&&page>Math.ceil(data.totalElements/limit))setPage(Math.ceil(data.totalElements/limit));
    }).catch(e=>{if(latest.current===id&&!controller.signal.aborted){setRows([]);setTotal(0);setError(errorMessage(e));}}).finally(()=>{if(latest.current===id&&!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[page,limit,keyword,enabled,folder,tag,pinned,favorite,tick]);
  useEffect(()=>{
    const controller=new AbortController();setMetadataError('');
    Promise.allSettled([
      api.get<Bean<Label[]>>('/crawler/workspace/labels',{signal:controller.signal}).then(r=>bean(r.data)),
      api.get<Bean<string[]>>('/crawler/workspace/favorites',{signal:controller.signal}).then(r=>bean(r.data))
    ]).then(([l,f])=>{
      if(controller.signal.aborted)return;
      if(l.status==='fulfilled'&&Array.isArray(l.value))setLabels(l.value);
      if(f.status==='fulfilled'&&Array.isArray(f.value))setFavorites(f.value);
      if(l.status==='rejected'||f.status==='rejected')setMetadataError('部分工作区标签或收藏读取失败，可刷新重试。');
    });
    return()=>controller.abort();
  },[tick]);
  const filter=(fn:()=>void)=>{setPage(1);fn();};
  const ed=(id?:string)=>navigate('/app/editor'+(id?'?id='+encodeURIComponent(id):''));
  async function mutate(operation:()=>Promise<void>){
    if(mutation.current)return;
    mutation.current=true;setBusy(true);
    try{await operation();refresh();}catch(e){Toast.error(errorMessage(e));}finally{mutation.current=false;setBusy(false);}
  }
  function submitAction(){if(action)void mutate(async()=>{await action.perform();setAction(null);});}
  async function latestResult(row:Flow){
    if(recentLoading)return;
    setRecentLoading(row.id);
    try{
      const {data}=await api.get<{content:{id:string}[]}>('/crawler/executions',{params:{flowId:row.id,page:1,limit:1}});
      if(!Array.isArray(data.content))throw Error('运行记录响应无效');
      if(data.content[0]?.id)navigate('/app/executions?flowId='+encodeURIComponent(row.id)+'&executionId='+encodeURIComponent(data.content[0].id));
      else Toast.info('该流程暂无运行记录。');
    }catch(e){Toast.error(errorMessage(e))}finally{setRecentLoading('')}
  }
  function askRun(row:Flow){setAction({title:'运行爬虫',description:`将正式运行「${row.name}」，可能请求外部服务、保存数据或产生通知。若要先验证，请在编辑器中使用小样本试跑。`,perform:async()=>{
    const data=bean((await api.post<Bean<{executionId?:string;reused?:boolean}>>('/crawler/run',null,{params:{id:row.id}})).data);
    if(!data.executionId)throw new Error('任务未返回执行编号，请查看运行记录');
    setRunId(String(data.executionId));Toast.success(data.reused?'已找到现有运行任务':'任务已提交');
  }});}
  function askSchedule(row:Flow){const on=row.enabled==='1';setAction({title:on?'停用调度':'启用调度',description:on?`停用「${row.name}」的定时调度？历史运行记录保留。`:`启用「${row.name}」的定时调度（${row.cron}）？后续满足时间规则时将正式运行。`,perform:async()=>{
    await api.post(on?'/crawler/stop':'/crawler/start',null,{params:{id:row.id}});Toast.success(on?'已停用调度':'已启用调度');
  }});}
  function askRemove(row:Flow){setAction({title:'移入回收站',description:`将「${row.name}」移入回收站？恢复时调度保持关闭，历史运行和版本保留。`,danger:true,perform:async()=>{
    await api.post('/crawler/remove',null,{params:{id:row.id}});Toast.success('已移入回收站');
  }});}
  function copy(row:Flow){void mutate(async()=>{const {data}=await api.post<string>('/crawler/copy',null,{params:{id:row.id},responseType:'text'});if(typeof data!=='string'||!/^[a-zA-Z0-9_-]{1,128}$/.test(data.trim()))throw new Error('复制接口未返回有效的流程编号');Toast.success('已复制流程');});}
  function exportFlow(row:Flow){void mutate(async()=>{const {data}=await api.get<Blob>('/crawler/export',{params:{id:row.id},responseType:'blob'});download(data,(row.name||row.id)+'.json');});}
  function toggleFavorite(row:Flow){void mutate(async()=>{bean((await api.post<Bean<boolean>>('/crawler/workspace/favorite',null,{params:{id:row.id,selected:!favorites.includes(row.id)}})).data);});}
  const labelById=new Map(labels.map(l=>[l.id,l]));
  const folders=[...new Set(labels.map(l=>l.folder).filter((f):f is string=>!!f))].sort();
  const tags=[...new Set(labels.flatMap(l=>(l.tags||'').split(/[,，]/).filter(Boolean)))].sort();
  const columns=[
    {title:'流程名称',dataIndex:'name',width:330,render:(_:unknown,r:Flow)=><div className="cf-flow-name"><Button theme="borderless" title={r.name||'未命名流程'} onClick={()=>ed(r.id)}>{r.name||'未命名流程'}</Button><Tag color={r.enabled==='1'?'green':'grey'}>{r.enabled==='1'?'调度启用':'调度停用'}</Tag>{labelById.get(r.id)?.pinned?<Tag color="amber">置顶</Tag>:null}<Button size="small" theme="borderless" disabled={busy} aria-label={favorites.includes(r.id)?'取消收藏':'收藏'} onClick={()=>toggleFavorite(r)}>{favorites.includes(r.id)?'★':'☆'}</Button><small className="cf-flow-labels" title={(labelById.get(r.id)?.folder||'未分组')+' '+(labelById.get(r.id)?.tags||'')}>{labelById.get(r.id)?.folder||'未分组'} {labelById.get(r.id)?.tags||''}</small><small className="cf-flow-created">创建：<time title={String(r.createDate??'')}>{date(r.createDate)}</time></small><Button size="small" theme="borderless" loading={recentLoading===r.id} disabled={!!recentLoading&&recentLoading!==r.id} onClick={()=>void latestResult(r)}>最近结果</Button></div>},
    {title:'定时调度',dataIndex:'cron',width:205,render:(_:unknown,r:Flow)=><div className="cf-flow-detail"><b title={r.cron||'未配置 Cron'}>{r.cron||'未配置 Cron'}</b><small>下次：{date(r.nextExecuteTime)}</small><Button size="small" theme="borderless" disabled={!can('edit')} onClick={()=>navigate('/app/editCron?id='+encodeURIComponent(r.id)+'&cron='+encodeURIComponent(r.cron||''))}>配置 Cron</Button></div>},
    {title:'执行情况',dataIndex:'executeCount',width:205,render:(_:unknown,r:Flow)=><div className="cf-flow-detail"><b>{r.executeCount??0} 次</b><small>上次：{date(r.lastExecuteTime)}</small></div>},
    {title:'操作',dataIndex:'id',width:330,render:(_:unknown,r:Flow)=><Space wrap>
      <Button size="small" disabled={!can('run')||busy} onClick={()=>askRun(r)}>运行</Button>
      <Button size="small" onClick={()=>navigate('/app/executions?flowId='+encodeURIComponent(r.id))}>运行记录</Button>
      <Button size="small" disabled={!can('run')||busy} onClick={()=>setParamFlow(r)}>参数运行</Button>
      <Button size="small" disabled={!can('schedule')||busy||(!r.cron&&r.enabled!=='1')} onClick={()=>askSchedule(r)}>{r.enabled==='1'?'停用':'启用'}</Button>
      <Button size="small" disabled={!can('edit')||busy} onClick={()=>setOrganize(labelById.get(r.id)||{id:r.id,folder:'',tags:'',pinned:false})}>整理</Button>
      <Button size="small" disabled={!can('edit')||busy} onClick={()=>copy(r)}>复制</Button>
      <Button size="small" disabled={!can('export')||busy} onClick={()=>exportFlow(r)}>导出</Button>
      <Button size="small" onClick={()=>navigate('/app/versions?id='+encodeURIComponent(r.id)+'&name='+encodeURIComponent(r.name))}>版本</Button>
      <Button size="small" type="danger" disabled={!can('remove')||busy} onClick={()=>askRemove(r)}>回收</Button>
    </Space>}
  ];
  return <section className="cf-workflow">
    <header className="cf-workflow-head"><div><Typography.Title heading={3}>爬虫列表</Typography.Title><Typography.Text type="tertiary">统一管理流程、调度、版本及采集执行</Typography.Text></div>
      <Space wrap><Button onClick={refresh} disabled={loading}>刷新</Button><Button disabled={!can('edit')} onClick={()=>setImporting(true)}>导入流程</Button><Button disabled={!can('edit')} onClick={()=>setBatch(true)}>批量管理</Button><Button theme="solid" disabled={!can('edit')} onClick={()=>ed()}>新建流程</Button></Space></header>
    {error&&<Banner type="danger" description={error} closeIcon={null}/>}
    {metadataError&&<Banner type="warning" description={metadataError} closeIcon={null}/>}
    {runId&&<Banner type="success" description={<span>任务已提交。<a href={'/app/executions?executionId='+encodeURIComponent(runId)}>查看本次运行结果</a></span>} onClose={()=>setRunId('')}/>}
    <form className="cf-workflow-filter" onSubmit={e=>{e.preventDefault();filter(()=>setKeyword(draft.trim()));}}>
      <Input value={draft} onChange={setDraft} placeholder="搜索爬虫名称" aria-label="搜索爬虫名称" style={{width:190}}/>
      <Button htmlType="submit" theme="solid">搜索</Button>
      <Select value={enabled} onChange={v=>filter(()=>setEnabled(String(v)))} aria-label="调度状态" optionList={[{label:'全部状态',value:''},{label:'已启用',value:'1'},{label:'已停用',value:'0'}]} style={{width:118}}/>
      <Select value={folder} onChange={v=>filter(()=>setFolder(String(v)))} aria-label="分组" optionList={[{label:'全部分组',value:''},...folders.map(f=>({label:f,value:f}))]} style={{width:130}}/>
      <Select value={tag} onChange={v=>filter(()=>setTag(String(v)))} aria-label="标签" optionList={[{label:'全部标签',value:''},...tags.map(f=>({label:f,value:f}))]} style={{width:130}}/>
      <Button theme={pinned?'solid':'light'} onClick={()=>filter(()=>setPinned(!pinned))}>仅置顶</Button>
      <Button theme={favorite?'solid':'light'} onClick={()=>filter(()=>setFavorite(!favorite))}>仅收藏</Button>
      <Button theme="borderless" onClick={()=>{setDraft('');setKeyword('');setEnabled('');setFolder('');setTag('');setPinned(false);setFavorite(false);setPage(1);}}>重置</Button>
    </form>
    <div className="cf-complete-actions"><span>已选 {selected.length} 条（跨页保留）</span><Button size="small" onClick={()=>setSelected(s=>Array.from(new Set([...s,...rows.map(r=>r.id)])).slice(0,500))}>选中当前页</Button><Button size="small" onClick={()=>void mutate(async()=>{const ids:string[]=[];for(let p=1;p<=3;p++){const {data}=await api.get<Page>('/crawler/list',{params:{page:p,limit:200,keyword,enabled,folder,tag,pinned:pinned?'1':undefined,favorite:favorite?'1':undefined}});if(data.totalElements>500)throw Error('最多选择 500 个流程，请缩小筛选范围');ids.push(...data.content.map(r=>r.id));if(ids.length>=data.totalElements)break}setSelected(ids)})}>跨页选择当前筛选</Button><Button size="small" onClick={()=>setSelected([])}>清空选择</Button>{can('schedule')&&[true,false].map(on=><Button key={String(on)} size="small" disabled={!selected.length||busy} onClick={()=>setAction({title:on?'批量启用':'批量停用',description:(on?'启用':'停用')+selected.length+' 个流程的调度？',perform:async()=>{const r=bean((await api.post<Bean<{id:string;ok:boolean;message?:string}[]>>('/crawler/workspace/batch-status',{ids:selected,enabled:on})).data);setBulkResult(r);Toast.success('成功 '+r.filter(x=>x.ok).length+' / '+r.length)}})}>{on?'启用已选调度':'停用已选调度'}</Button>)}</div>
    {bulkResult.length>0&&<details><summary>批量操作完整结果</summary><pre>{JSON.stringify(bulkResult,null,2)}</pre></details>}
    <div className="cf-workflow-table"><Table columns={columns} dataSource={rows} rowKey="id" loading={loading} rowSelection={{width:44,selectedRowKeys:selected,onChange:keys=>setSelected(s=>Array.from(new Set([...s.filter(k=>!rows.some(r=>r.id===k)),...(keys??[]).map(String)])).slice(0,500))}} pagination={{currentPage:page,pageSize:limit,total,showSizeChanger:true,pageSizeOpts:[10,20,50],onPageChange:setPage,onPageSizeChange:size=>{setPage(1);setLimit(size);}}}/></div>
    <Modal title={action?.title} visible={!!action} onCancel={()=>{if(!busy)setAction(null);}} onOk={submitAction} confirmLoading={busy} okButtonProps={action?.danger?{type:'danger'}:undefined} okText="确认" cancelText="取消">{action?.description}</Modal>
    <Modal title="整理流程" visible={!!organize} onCancel={()=>{if(!busy)setOrganize(null);}} confirmLoading={busy} okText="保存" onOk={()=>{if(organize)void mutate(async()=>{bean((await api.post<Bean<boolean>>('/crawler/workspace/organize',{ids:[organize.id],folder:organize.folder||'',tags:organize.tags||'',pinned:!!organize.pinned})).data);setOrganize(null);Toast.success('已保存分组与标签');});}}>
      {organize&&<Space vertical align="start" style={{width:'100%'}}><label>分组<Input value={organize.folder||''} maxLength={64} onChange={folder=>setOrganize({...organize,folder})}/></label><label>标签（逗号分隔）<Input value={organize.tags||''} onChange={tags=>setOrganize({...organize,tags})}/></label><label><input type="checkbox" checked={!!organize.pinned} onChange={e=>setOrganize({...organize,pinned:e.target.checked})}/> 置顶流程</label></Space>}
    </Modal>
  {importing&&<ImportFlow onClose={()=>setImporting(false)} onDone={refresh}/>}
    {batch&&<BatchOrganize rows={rows} onClose={()=>setBatch(false)} onDone={refresh}/>}
    {paramFlow&&<ParameterRun flow={paramFlow} onClose={()=>setParamFlow(null)} onDone={refresh}/>}
  </section>;
}

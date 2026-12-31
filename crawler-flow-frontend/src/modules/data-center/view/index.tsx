import {confirmDialog} from '../../../services/dialog';
import {useEffect,useMemo,useState} from 'react';
import {useLocation,useNavigate} from 'react-router-dom';
import {Banner,Button,Card,Empty,Input,Modal,Pagination,Select,Space,Table,Tag,Typography} from '@douyinfe/semi-ui';
import {IconRefresh,IconSearch} from '@douyinfe/semi-icons';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
import DataGovernance from './DataGovernance';

interface Envelope<T>{code:number;message?:string;data:T}
interface Dataset {id:string;name:string;enabled?:string;savedRows:number;batches:number;firstSaved?:string;lastSaved?:string;dataBytes?:number}
interface Execution{id:string;status:string;startTime?:string;outputCount?:number;triggerType?:string;savedRows?:number}
interface RowsResult{rows:Record<string,unknown>[];total:number;savedRows:number;fields:string[];page:number;pageSize:number;serverSide?:boolean;limited?:boolean;limit?:number}
interface DisplayRow {key:string;data:Record<string,unknown>}
const {Title,Text}=Typography;
function fail(error:unknown){return (error as {response?:{data?:{message?:string}}}).response?.data?.message || (error instanceof Error?error.message:'请求失败');}
async function read<T>(path:string,params:Record<string,unknown>,signal:AbortSignal){
  const {data}=await api.get<Envelope<T>>('/crawler/data-center/'+path,{params,signal});
  if(data.code!==1)throw Error(data.message||'读取失败');
  return data.data;
}
function cell(value:unknown){
  if(value===undefined||value===null)return '—';
  if(typeof value==='string')return value;
  if(typeof value==='object')return JSON.stringify(value);
  return String(value);
}
function hiddenColumns(flowId:string):string[]{
  try{const stored:unknown=JSON.parse(localStorage.getItem('gf-data-columns-'+flowId)||'[]');return Array.isArray(stored)?stored.filter((field):field is string=>typeof field==='string'):[]}catch{return []}
}
const statusLabel:Record<string,string>={SUCCESS:'成功',FAILED:'失败',PARTIALLY_SUCCEEDED:'部分成功',RUNNING:'运行中',QUEUED:'排队中',PAUSED:'已暂停',CANCELLED:'已取消'};

export default function DataCenterView(){
  const user=useAuthStore(s=>s.user);
  const canExport=!!user&&(!user.authEnabled||user.role==='admin'||user.permissions?.includes('export'));
  const [datasets,setDatasets]=useState<Dataset[]>([]);
  const [executions,setExecutions]=useState<Execution[]>([]);
  const location=useLocation(),navigate=useNavigate(),query=new URLSearchParams(location.search);
  const requestedFlow=query.get('flowId')||'',flowId=requestedFlow||datasets[0]?.id||'';
  const executionId=query.get('executionId')||'';
  const [search,setSearch]=useState('');
  const [q,setQ]=useState('');
  const [sort,setSort]=useState('');
  const [desc,setDesc]=useState(false);
  const [page,setPage]=useState(1);
  const [pageSize,setPageSize]=useState(50);
  const [refresh,setRefresh]=useState(0);
  const [loaded,setLoaded]=useState<{scope:string;data:RowsResult}|null>(null);
  const [datasetLoaded,setDatasetLoaded]=useState(false);
  const [datasetsLoading,setDatasetsLoading]=useState(false);
  const [rowsLoading,setRowsLoading]=useState(false);
  const [executionsLoading,setExecutionsLoading]=useState(false);
  const [datasetError,setDatasetError]=useState('');
  const [batchError,setBatchError]=useState('');
  const [rowError,setRowError]=useState('');
  const [columnPreferences,setColumnPreferences]=useState<Record<string,string[]>>({});
  const [jsonView,setJsonView]=useState(false),[copyMessage,setCopyMessage]=useState('');
  const [detail,setDetail]=useState<Record<string,unknown>|null>(null);
  const [image,setImage]=useState(''),[imageError,setImageError]=useState('');
  useEffect(()=>()=>{if(image)URL.revokeObjectURL(image)},[image]);
  const selectedDataset=datasets.find(d=>d.id===flowId);
  const invalidDataset=datasetLoaded&&!!requestedFlow&&!selectedDataset;
  const rowsScope=JSON.stringify([flowId,executionId,q,sort,desc,page,pageSize,refresh]);
  const data=loaded?.scope===rowsScope?loaded.data:null;
  useEffect(()=>{setPage(1);setSort('');setDesc(false);setDetail(null);setImage('');setImageError('');setCopyMessage('')},[flowId,executionId]);
  async function previewImage(url:string){if(!(await confirmDialog('从公网授权目标读取图片进行安全预览？不携带登录凭据，最大 3MB。')))return;setImageError('');try{const {data}=await api.get<Blob>('/crawler/data-center/image',{params:{flowId,url},responseType:'blob'});if(!data.type.startsWith('image/'))throw Error('响应不是可预览图片');setImage(URL.createObjectURL(data))}catch(e){setImageError(fail(e))}}
  useEffect(()=>{
    const c=new AbortController();
    setDatasetsLoading(true);setDatasetError('');
    read<Dataset[]>('datasets',{},c.signal).then(list=>{
      if(c.signal.aborted)return;
      if(!Array.isArray(list))throw Error('数据集列表响应无效');
      setDatasets(list);setDatasetLoaded(true);
    }).catch(e=>{if(!c.signal.aborted)setDatasetError(fail(e)+'；保留上次成功的数据集列表。');})
      .finally(()=>{if(!c.signal.aborted)setDatasetsLoading(false);});
    return ()=>c.abort();
  },[refresh]);
  useEffect(()=>{
    if(!flowId||invalidDataset){setExecutions([]);return;}
    const c=new AbortController();
    setExecutionsLoading(true);setBatchError('');setExecutions([]);
    read<Execution[]>('executions',{flowId},c.signal).then(list=>{if(!c.signal.aborted)setExecutions(list);})
      .catch(e=>{if(!c.signal.aborted)setBatchError(fail(e));})
      .finally(()=>{if(!c.signal.aborted)setExecutionsLoading(false);});
    return ()=>c.abort();
  },[flowId,refresh,invalidDataset]);
  useEffect(()=>{
    if(!flowId||invalidDataset){setLoaded(null);return;}
    const c=new AbortController();
    setRowsLoading(true);setRowError('');
    read<RowsResult>('rows',{flowId,executionId:executionId||undefined,q:q||undefined,sort:sort||undefined,desc,page,limit:pageSize},c.signal)
      .then(result=>{if(c.signal.aborted)return;if(!result||!Array.isArray(result.rows)||!Array.isArray(result.fields)||typeof result.total!=='number')throw Error('数据结果响应无效');
        const last=Math.max(1,Math.ceil(result.total/pageSize));if(page>last){setPage(last);return}
        setLoaded({scope:rowsScope,data:result});})
      .catch(e=>{if(!c.signal.aborted){setLoaded(null);setRowError(fail(e));}})
      .finally(()=>{if(!c.signal.aborted)setRowsLoading(false);});
    return ()=>c.abort();
  },[rowsScope,invalidDataset]);
  const dataset=selectedDataset;
  const fields=data?.fields||[];
  const hidden=columnPreferences[flowId]??hiddenColumns(flowId);
  const displayFields=useMemo(()=>fields.filter(field=>!hidden.includes(field)),[fields,hidden]);
  function selectColumns(visible:string[]){
    const next=[...hidden.filter(key=>!fields.includes(key)),...fields.filter(key=>!visible.includes(key))];
    setColumnPreferences(prev=>({...prev,[flowId]:next}));try{localStorage.setItem('gf-data-columns-'+flowId,JSON.stringify(next))}catch{}
  }
  function resetColumns(){setColumnPreferences(prev=>({...prev,[flowId]:[]}));try{localStorage.removeItem('gf-data-columns-'+flowId)}catch{}}
  const totals=datasets.reduce((acc,d)=>({savedRows:acc.savedRows+d.savedRows,batches:acc.batches+d.batches,bytes:acc.bytes+(d.dataBytes??0)}),{savedRows:0,batches:0,bytes:0});
  const fmt=(n:number)=>n.toLocaleString('zh-CN');
  const ready=!!data&&!rowsLoading&&!rowError;
  const rowList:DisplayRow[]=(data?.rows||[]).map((row,i)=>({key:String((page-1)*pageSize+i),data:row}));
  const columns=[
    {title:'序号',dataIndex:'key',width:74,render:(value:string)=>Number(value)+1},
    ...displayFields.map((name,i)=>({title:<Button className="cf-native-link" theme="borderless" size="small" title={'按 '+name+' 排序'} onClick={()=>{setDesc(sort===name?!desc:false);setSort(name);setPage(1)}}>{name}{sort===name?(desc?' ↓':' ↑'):''}</Button>,dataIndex:'field_'+i,width:170,render:(_:unknown,row:DisplayRow)=>{
      const value=cell(row.data[name]),style={display:'block',whiteSpace:'nowrap' as const,overflow:'hidden',textOverflow:'ellipsis'};
      return /^https?:\/\//i.test(value)?<a href={value} target="_blank" rel="noopener noreferrer" title={value} style={style}>{value}</a>:<span title={value} style={style}>{value}</span>;
    }})),
    {title:'操作',dataIndex:'__detail',width:94,render:(_:unknown,row:DisplayRow)=><Button theme="borderless" size="small" onClick={()=>{setImage('');setImageError('');setDetail(row.data)}}>详情</Button>},
  ];
  function chooseFlow(value:unknown){
    navigate('/app/data-center?flowId='+encodeURIComponent(String(value||'')));
  }
  function chooseBatch(value:unknown){const params=new URLSearchParams({flowId});if(value)params.set('executionId',String(value));navigate('/app/data-center?'+params.toString());}
  function submitSearch(){setQ(search.trim());setPage(1);}
  const pageJson=JSON.stringify(rowList.map(r=>Object.fromEntries(displayFields.map(f=>[f,r.data[f]]))),null,2);
  async function copyPage(){try{await navigator.clipboard.writeText(pageJson);setCopyMessage('已复制当前页 JSON')}catch{setCopyMessage('无法复制，请展开 JSON 视图手动复制。');setJsonView(true)}}
  function downloadUrl(){
    const params=new URLSearchParams({flowId,q,sort,desc:String(desc)});
    if(executionId)params.set('executionId',executionId);
    params.set('columns',JSON.stringify(displayFields));
    // Export the current filtered result (all pages), using the visible columns, not a selected preview page.
    return '/crawler/data-center/export.xlsx?'+params.toString();
  }
  return <div className="space-y-4">
    <div className="flex items-start justify-between gap-4 flex-wrap">
      <div><Title heading={3} style={{margin:0}}>数据中心</Title><Text type="secondary">按流程及执行批次浏览已落库数据、筛选结果并查看明细。</Text></div>
      <Space><Button icon={<IconRefresh/>} onClick={()=>setRefresh(r=>r+1)} loading={datasetsLoading||rowsLoading}>刷新</Button>
        {canExport&&flowId&&<Button theme="solid" disabled={!ready||!displayFields.length||!data?.total} onClick={()=>window.location.assign(downloadUrl())}>导出当前筛选结果 Excel</Button>}</Space>
    </div>

    {datasetError&&<Banner type="danger" closeIcon={null} description={datasetError}/>}
    {invalidDataset&&<Banner type="warning" closeIcon={null} description="指定流程不在当前数据集范围内。请选择有权访问的流程，未自动切换到其他数据集。"/>}
    <Card title="全部数据集汇总" headerLine={false}><div className="grid gap-3 grid-cols-2 md:grid-cols-4">
      {[['数据集',datasets.length],['已保存总行数',totals.savedRows],['已保存总批次',totals.batches],['内容大小（未含索引）',(totals.bytes/1024).toFixed(1)+' KB']].map(([label,value])=><Card key={String(label)} bodyStyle={{padding:'14px'}}><Text type="secondary">{label}</Text><Title heading={4}>{datasetLoaded?(typeof value==='number'?fmt(value):value):'—'}</Title></Card>)}
    </div></Card>
    <Card title="数据集" headerLine={false}>
      <Space wrap>
        <Select style={{width:280}} value={flowId||undefined} onChange={chooseFlow} loading={datasetsLoading}
          placeholder="请选择流程" filter optionList={datasets.map(d=>({value:d.id,label:d.name+'（'+d.savedRows+' 行）'}))}/>
        <Select style={{width:330}} value={executionId} loading={executionsLoading} disabled={!flowId}
          onChange={chooseBatch} optionList={[{value:'',label:'全部执行批次'},...(executionId&&!executions.some(e=>e.id===executionId)?[{value:executionId,label:'指定执行批次 '+executionId}]:[]),...executions.map(e=>({value:e.id,label:(e.startTime||e.id)+' · '+(statusLabel[e.status]||e.status)+' · 已存 '+(e.savedRows??0)+' 行（输出 '+(e.outputCount??'—')+' 行）'}))]}/>
        {dataset&&<Button onClick={()=>navigate('/app/editor?id='+encodeURIComponent(flowId))}>编辑流程</Button>}
      </Space>
      {executions.length===100&&<Text type="secondary"> 批次下拉显示最近 100 次执行；更早的批次可从运行记录打开，或浏览全部已保存数据。</Text>}
      {batchError&&<div className="mt-3"><Banner type="warning" closeIcon={null} description={batchError}/></div>}
      {dataset&&<div className="grid gap-3 grid-cols-2 md:grid-cols-4 mt-4">
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">已保存行数</Text><Title heading={4}>{fmt(dataset.savedRows)}</Title></Card>
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">已保存批次</Text><Title heading={4}>{fmt(dataset.batches)}</Title></Card>
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">最近保存</Text><div className="mt-2">{dataset.lastSaved||'暂无'}</div><small>首次保存：{dataset.firstSaved||'暂无'}</small></Card>
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">流程状态</Text><div className="mt-2"><Tag color={dataset.enabled==='1'?'green':'grey'}>{dataset.enabled==='1'?'已启用':'未启用'}</Tag></div></Card>
      </div>}
    </Card>
    <Card title="数据结果" headerLine={false} headerExtraContent={data&&<Text type="secondary">匹配 {data.total} 行 · 批次/数据集共 {data.savedRows} 行</Text>}>
      <Space wrap style={{marginBottom:12}}>
        <Input value={search} onChange={setSearch} onEnterPress={submitSearch} showClear placeholder="全文筛选（输入后搜索）" prefix={<IconSearch/>} style={{width:280}} disabled={!flowId}/>
        <Button onClick={submitSearch} disabled={!flowId}>搜索</Button>
        <Select style={{width:210}} value={sort} onChange={v=>{setSort(String(v||''));setPage(1);}}
          optionList={[{label:'默认顺序',value:''},...fields.map(key=>({label:key,value:key}))]} disabled={!fields.length}/>
        <Select style={{width:102}} value={desc?'desc':'asc'} onChange={v=>{setDesc(v==='desc');setPage(1);}}
          optionList={[{label:'升序',value:'asc'},{label:'降序',value:'desc'}]} disabled={!sort}/>
      </Space>
      {data&&<Text type="secondary">{data.serverSide?'完整服务端筛选，已保存 '+fmt(data.savedRows)+' 行，命中 '+fmt(data.total)+' 行。页面只加载当前页。':data.limited?'当前检索范围为最近 '+data.limit+' 行，已保存 '+fmt(data.savedRows)+' 行。':'当前批次共 '+fmt(data.savedRows)+' 行，命中 '+fmt(data.total)+' 行。'}</Text>}
      {!!fields.length&&<div className="flex items-center gap-3 mb-4 flex-wrap">
        <Text type="secondary">显示 {displayFields.length} / {fields.length} 列（默认全部；可保存字段偏好）</Text>
        <Select multiple filter style={{width:350}} value={displayFields} onChange={v=>selectColumns(Array.isArray(v)?v.map(String):[])}
          placeholder="选择显示字段" optionList={fields.map(name=>({value:name,label:name}))}/>
        <Button theme="borderless" size="small" onClick={resetColumns}>重置列</Button><Button size="small" disabled={!ready||!displayFields.length} onClick={()=>void copyPage()}>复制当前页 JSON</Button><Button size="small" disabled={!ready} onClick={()=>setJsonView(v=>!v)}>JSON 视图</Button>{copyMessage&&<Text type="secondary">{copyMessage}</Text>}
      </div>}
      {rowError&&<Banner type="danger" closeIcon={null} description={rowError}/>}
      {jsonView&&ready&&<pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere',maxHeight:'50vh',overflow:'auto'}}>{pageJson}</pre>}
      <Table columns={columns} dataSource={rowList} rowKey="key" pagination={false} loading={rowsLoading}
        scroll={{x:Math.max(600,displayFields.length*170+170)}} empty={<Empty description={flowId?'当前没有匹配数据':'请先选择数据集'}/>}/>
      {data&&<div className="mt-4 flex justify-end"><Pagination total={data.total} currentPage={page} pageSize={pageSize}
        showSizeChanger pageSizeOpts={[20,50,100,200]} onPageChange={setPage} onPageSizeChange={size=>{setPageSize(size);setPage(1);}}/></div>}
    </Card>
    {flowId&&!invalidDataset&&<DataGovernance key={JSON.stringify([flowId,executionId,q,sort,desc])} flowId={flowId} flowName={dataset?.name??flowId} executionId={executionId} q={q} fields={fields} visible={displayFields} sort={sort} desc={desc} total={data?.total??0} ready={ready} initialTab={location.hash.slice(1)} batches={executions} onRefresh={()=>setRefresh(r=>r+1)}/>}
    <Modal title="数据行明细" visible={detail!==null} width={720} onCancel={()=>setDetail(null)} footer={<Button onClick={()=>setDetail(null)}>关闭</Button>}>
      <pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere',maxHeight:'58vh',overflow:'auto',margin:0}}>{detail?JSON.stringify(detail,null,2):''}</pre>{detail&&Object.entries(detail).filter(([k,v])=>typeof v==='string'&&/^https?:\/\//i.test(v)&&(/image|图片|封面/i.test(k)||/\.(png|jpe?g|webp|gif)(?:[?#]|$)/i.test(v))).map(([k,v])=><Button key={k} onClick={()=>void previewImage(String(v))}>安全预览 {k}</Button>)}{imageError&&<Banner type="danger" description={imageError}/>}{image&&<img alt="安全预览图片" src={image} style={{maxWidth:'100%',maxHeight:360}}/>}
    </Modal>
  </div>;
}

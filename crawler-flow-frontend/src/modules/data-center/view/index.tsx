import {useEffect,useMemo,useState} from 'react';
import {Banner,Button,Card,Empty,Input,Modal,Pagination,Select,Space,Table,Tag,Typography} from '@douyinfe/semi-ui';
import {IconRefresh,IconSearch} from '@douyinfe/semi-icons';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
import DataGovernance from './DataGovernance';

interface Envelope<T>{code:number;message?:string;data:T}
interface Dataset {id:string;name:string;enabled?:string;savedRows:number;batches:number;firstSaved?:string;lastSaved?:string;dataBytes?:number}
interface Execution{id:string;status:string;startTime?:string;outputCount?:number;triggerType?:string;savedRows?:number}
interface RowsResult{rows:Record<string,unknown>[];total:number;savedRows:number;fields:string[];page:number;pageSize:number}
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
const statusLabel:Record<string,string>={SUCCESS:'成功',FAILED:'失败',PARTIALLY_SUCCEEDED:'部分成功',RUNNING:'运行中',QUEUED:'排队中',PAUSED:'已暂停',CANCELLED:'已取消'};

export default function DataCenterView(){
  const user=useAuthStore(s=>s.user);
  const canExport=!!user&&(!user.authEnabled||user.role==='admin'||user.permissions?.includes('export'));
  const [datasets,setDatasets]=useState<Dataset[]>([]);
  const [executions,setExecutions]=useState<Execution[]>([]);
  const [flowId,setFlowId]=useState(new URLSearchParams(location.search).get('flowId')||'');
  const [executionId,setExecutionId]=useState(new URLSearchParams(location.search).get('executionId')||'');
  const [search,setSearch]=useState('');
  const [q,setQ]=useState('');
  const [sort,setSort]=useState('');
  const [desc,setDesc]=useState(false);
  const [page,setPage]=useState(1);
  const [pageSize,setPageSize]=useState(50);
  const [refresh,setRefresh]=useState(0);
  const [data,setData]=useState<RowsResult|null>(null);
  const [datasetsLoading,setDatasetsLoading]=useState(false);
  const [rowsLoading,setRowsLoading]=useState(false);
  const [executionsLoading,setExecutionsLoading]=useState(false);
  const [datasetError,setDatasetError]=useState('');
  const [batchError,setBatchError]=useState('');
  const [rowError,setRowError]=useState('');
  const [fieldsRequested,setFieldsRequested]=useState<string[]|null>(null);
  const [detail,setDetail]=useState<Record<string,unknown>|null>(null);
  const [image,setImage]=useState(''),[imageError,setImageError]=useState('');
  useEffect(()=>()=>{if(image)URL.revokeObjectURL(image)},[image]);
  async function previewImage(url:string){if(!window.confirm('从公网授权目标读取图片进行安全预览？不携带登录凭据，最大 3MB。'))return;setImageError('');try{const {data}=await api.get<Blob>('/crawler/data-center/image',{params:{flowId,url},responseType:'blob'});if(!data.type.startsWith('image/'))throw Error('响应不是可预览图片');setImage(URL.createObjectURL(data))}catch(e){setImageError(fail(e))}}
  useEffect(()=>{
    const c=new AbortController();
    setDatasetsLoading(true);setDatasetError('');
    read<Dataset[]>('datasets',{},c.signal).then(list=>{
      if(c.signal.aborted)return;
      setDatasets(list);
      if(!list.some(d=>d.id===flowId)){
        setFlowId(list[0]?.id||'');setExecutionId('');setSort('');setPage(1);setFieldsRequested(null);setData(null);
      }
    }).catch(e=>{if(!c.signal.aborted){setDatasets([]);setFlowId('');setExecutionId('');setData(null);setDatasetError(fail(e));}})
      .finally(()=>{if(!c.signal.aborted)setDatasetsLoading(false);});
    return ()=>c.abort();
  },[refresh]);
  useEffect(()=>{
    if(!flowId){setExecutions([]);return;}
    const c=new AbortController();
    setExecutionsLoading(true);setBatchError('');setExecutions([]);
    read<Execution[]>('executions',{flowId},c.signal).then(list=>{if(!c.signal.aborted)setExecutions(list);})
      .catch(e=>{if(!c.signal.aborted)setBatchError(fail(e));})
      .finally(()=>{if(!c.signal.aborted)setExecutionsLoading(false);});
    return ()=>c.abort();
  },[flowId,refresh]);
  useEffect(()=>{
    if(!flowId){setData(null);return;}
    const c=new AbortController();
    setRowsLoading(true);setRowError('');
    read<RowsResult>('rows',{flowId,executionId:executionId||undefined,q:q||undefined,sort:sort||undefined,desc,page,limit:pageSize},c.signal)
      .then(result=>{if(!c.signal.aborted)setData(result);})
      .catch(e=>{if(!c.signal.aborted){setData(null);setRowError(fail(e));}})
      .finally(()=>{if(!c.signal.aborted)setRowsLoading(false);});
    return ()=>c.abort();
  },[flowId,executionId,q,sort,desc,page,pageSize,refresh]);
  const dataset=datasets.find(d=>d.id===flowId);
  const fields=data?.fields||[];
  const displayFields=useMemo(()=>fieldsRequested===null?fields.slice(0,12):fieldsRequested.filter(x=>fields.includes(x)),[fields,fieldsRequested]);
  const rowList:DisplayRow[]=(data?.rows||[]).map((row,i)=>({key:String((page-1)*pageSize+i),data:row}));
  const columns=[
    {title:'序号',dataIndex:'key',width:74,render:(value:string)=>Number(value)+1},
    ...displayFields.map(name=>({title:name,dataIndex:name,width:170,render:(_:unknown,row:DisplayRow)=>{
      const value=cell(row.data[name]);return <span title={value} style={{display:'block',whiteSpace:'nowrap',overflow:'hidden',textOverflow:'ellipsis'}}>{value}</span>;
    }})),
    {title:'操作',dataIndex:'__detail',width:94,render:(_:unknown,row:DisplayRow)=><Button theme="borderless" size="small" onClick={()=>setDetail(row.data)}>详情</Button>},
  ];
  function chooseFlow(value:unknown){
    setFlowId(String(value||''));setExecutionId('');setSort('');setDesc(false);setFieldsRequested(null);setPage(1);setData(null);
  }
  function chooseBatch(value:unknown){setExecutionId(String(value||''));setSort('');setFieldsRequested(null);setPage(1);setData(null);}
  function submitSearch(){setQ(search.trim());setPage(1);setSort('');setFieldsRequested(null);}
  function downloadUrl(){
    const params=new URLSearchParams({flowId,q,sort,desc:String(desc)});
    if(executionId)params.set('executionId',executionId);
    // Export the current filtered result (all pages), not a selected preview page.
    return '/crawler/data-center/export.xlsx?'+params.toString();
  }
  return <div className="space-y-4">
    <div className="flex items-start justify-between gap-4 flex-wrap">
      <div><Title heading={3} style={{margin:0}}>数据中心</Title><Text type="secondary">按流程及执行批次浏览已落库数据、筛选结果并查看明细。</Text></div>
      <Space><Button icon={<IconRefresh/>} onClick={()=>setRefresh(r=>r+1)} loading={datasetsLoading||rowsLoading}>刷新</Button>
        {canExport&&flowId&&<Button theme="solid" disabled={rowsLoading||!!rowError} onClick={()=>location.assign(downloadUrl())}>导出当前筛选结果 Excel</Button>}</Space>
    </div>

    {datasetError&&<Banner type="danger" closeIcon={null} description={datasetError}/>}
    <Card title="数据集" headerLine={false}>
      <Space wrap>
        <Select style={{width:280}} value={flowId||undefined} onChange={chooseFlow} loading={datasetsLoading}
          placeholder="请选择流程" filter optionList={datasets.map(d=>({value:d.id,label:d.name+'（'+d.savedRows+' 行）'}))}/>
        <Select style={{width:330}} value={executionId} loading={executionsLoading} disabled={!flowId}
          onChange={chooseBatch} optionList={[{value:'',label:'全部执行批次'},...executions.map(e=>({value:e.id,label:(e.startTime||e.id)+' · '+(statusLabel[e.status]||e.status)+' · '+(e.savedRows??0)+' 行'}))]}/>
      </Space>
      {batchError&&<div className="mt-3"><Banner type="warning" closeIcon={null} description={batchError}/></div>}
      {dataset&&<div className="grid gap-3 grid-cols-2 md:grid-cols-4 mt-4">
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">已保存行数</Text><Title heading={4}>{dataset.savedRows}</Title></Card>
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">已保存批次</Text><Title heading={4}>{dataset.batches}</Title></Card>
        <Card bodyStyle={{padding:'14px'}}><Text type="secondary">最近保存</Text><div className="mt-2">{dataset.lastSaved||'暂无'}</div></Card>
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
      {!!fields.length&&<div className="flex items-center gap-3 mb-4 flex-wrap">
        <Text type="secondary">显示 {displayFields.length} / {fields.length} 列（默认最多前 12 列）</Text>
        <Select multiple filter style={{width:350}} value={displayFields} onChange={v=>setFieldsRequested(Array.isArray(v)?v.map(String):[])}
          placeholder="选择显示字段" optionList={fields.map(name=>({value:name,label:name}))}/>
        <Button theme="borderless" size="small" onClick={()=>setFieldsRequested(null)}>重置列</Button><Button size="small" onClick={()=>void navigator.clipboard.writeText(JSON.stringify(rowList.map(r=>Object.fromEntries(displayFields.map(f=>[f,r.data[f]]))),null,2))}>复制当前页 JSON</Button>
      </div>}
      {rowError&&<Banner type="danger" closeIcon={null} description={rowError}/>}
      <Table columns={columns} dataSource={rowList} rowKey="key" pagination={false} loading={rowsLoading}
        scroll={{x:Math.max(600,displayFields.length*170+170)}} empty={<Empty description={flowId?'当前没有匹配数据':'请先选择数据集'}/>}/>
      {data&&<div className="mt-4 flex justify-end"><Pagination total={data.total} currentPage={page} pageSize={pageSize}
        showSizeChanger pageSizeOpts={[20,50,100,200]} onPageChange={setPage} onPageSizeChange={size=>{setPageSize(size);setPage(1);}}/></div>}
    </Card>
    {flowId&&<DataGovernance key={JSON.stringify([flowId,executionId,q,sort,desc])} flowId={flowId} flowName={dataset?.name??flowId} executionId={executionId} q={q} fields={fields} visible={displayFields} sort={sort} desc={desc} total={data?.total??0} ready={!rowsLoading&&!rowError&&!!data} batches={executions} onRefresh={()=>setRefresh(r=>r+1)}/>}
    <Modal title="数据行明细" visible={detail!==null} width={720} onCancel={()=>setDetail(null)} footer={<Button onClick={()=>setDetail(null)}>关闭</Button>}>
      <pre style={{whiteSpace:'pre-wrap',overflowWrap:'anywhere',maxHeight:'58vh',overflow:'auto',margin:0}}>{detail?JSON.stringify(detail,null,2):''}</pre>{detail&&Object.entries(detail).filter(([k,v])=>typeof v==='string'&&/^https?:\/\//i.test(v)&&(/image|图片|封面/i.test(k)||/\.(png|jpe?g|webp|gif)(?:[?#]|$)/i.test(v))).map(([k,v])=><Button key={k} onClick={()=>void previewImage(String(v))}>安全预览 {k}</Button>)}{imageError&&<Banner type="danger" description={imageError}/>}{image&&<img alt="安全预览图片" src={image} style={{maxWidth:'100%',maxHeight:360}}/>}
    </Modal>
  </div>;
}

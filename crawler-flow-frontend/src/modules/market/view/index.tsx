import {confirmDialog} from '../../../services/dialog';
import {useState} from 'react';
import {Button,Card,Modal,Tag} from '@douyinfe/semi-ui';
import {useNavigate} from 'react-router-dom';
import {api} from '../../../services/api';
import {useAuthStore} from '../../../stores/auth';
import {Page,Panel,Field,Fields,TextInput,TextArea,Choice,Code,Status,Refresh,useCan,useResource,useOperation,mutate,type Row} from '../../shared/workbench';
const initial={type:'flow',name:'',description:'',version:'1.0.0',tags:'',visibility:'public',content:''};
function importable(item:Row):Row|null{
 if(item.type!=='flow'||typeof item.content!=='string')return null;
 let data:Row;try{data=JSON.parse(item.content)}catch{data={xml:item.content,name:item.name}}
 if(!data||typeof data.xml!=='string'||data.xml.length>2000000)return null;
 const doc=new DOMParser().parseFromString(data.xml,'text/xml');
 if(doc.querySelector('parsererror')||doc.documentElement.tagName!=='mxGraphModel')return null;
 return {...data,name:String(data.name??item.name).trim()};
}
export default function Market(){
 const [type,setType]=useState('flow'),[q,setQ]=useState(''),[keyword,setKeyword]=useState(''),[publish,setPublish]=useState(false),[draft,setDraft]=useState(initial);
 const [pulled,setPulled]=useState<Row|null>(null),[preview,setPreview]=useState<Row|null>(null);
 const r=useResource<Row[]>('/platform/market',{type,keyword}),op=useOperation(r.reload),can=useCan('platform'),canEdit=useCan('edit'),user=useAuthStore(s=>s.user),nav=useNavigate();
 const flow=pulled?importable(pulled):null;
 async function save(){
  if(!draft.name.trim()||!draft.content.trim())return;
  if(draft.visibility==='public'&&!(await confirmDialog('发布为公开市场条目？请确认内容不包含敏感数据。')))return;
  void op.run('publish',()=>mutate('/platform/market',draft),'已发布市场条目').then(v=>{if(v!==undefined){setType(draft.type);setDraft(initial);setPublish(false)}})
 }
 async function retrieve(item:Row){
  if(!(await confirmDialog('获取「'+item.name+'」的市场内容？不会创建或运行流程，也不会加载插件。')))return;
  setPulled(null);setPreview(null);
  const v=await op.run('retrieve',()=>mutate<Row>('/platform/market/'+encodeURIComponent(item.id)+'/install'),'已获取市场内容');
  if(v?.content!=null)setPulled(v)
 }
 async function checkImport(){
  if(!flow||!canEdit)return;
  setPreview(null);
  const p=await op.run('preview',()=>mutate<Row>('/crawler/import/preview',flow),'预检完成');
  if(p)setPreview(p)
 }
 async function importFlow(){
  if(!flow||!preview||preview.supported!==true||preview.cronValid!==true||!flow.name||!canEdit||!(await confirmDialog('确认创建为停用流程「'+flow.name+'」？不会自动运行。')))return;
  const id=await op.run('import',async()=>{
   const result=await mutate<string>('/crawler/import',flow);
   if(typeof result!=='string'||!/^[A-Za-z0-9_-]{1,128}$/.test(result.trim()))throw Error('导入响应缺少有效流程编号');
   return result.trim()
  },'已导入停用流程');
  if(id){setPulled(null);nav('/app/editor?id='+encodeURIComponent(id))}
 }
 return <Page title="流程市场" description="发现、发布和获取可复用流程与插件条目；导入前必须预检，插件说明不代表已安装 SPI。" actions={<><Refresh onClick={r.reload} loading={r.loading}/>{can&&<Button theme="solid" onClick={()=>{setDraft({...initial,type});setPublish(x=>!x)}}>发布到市场</Button>}</>}>
  <Status {...r}/><Status error={op.error} message={op.message}/><Panel><div className="cf-complete-actions"><Button theme={type==='flow'?'solid':'light'} onClick={()=>setType('flow')}>流程</Button><Button theme={type==='plugin'?'solid':'light'} onClick={()=>setType('plugin')}>插件</Button><Field label="关键词"><TextInput value={q} onChange={setQ} placeholder="名称、标签"/></Field><Button onClick={()=>setKeyword(q.trim())}>搜索</Button><Button onClick={()=>{setQ('');setKeyword('')}}>清空</Button></div></Panel>
  {publish&&<Panel title="发布条目"><Fields><Field label="类型"><Choice value={draft.type} onChange={type=>setDraft(d=>({...d,type}))} options={[{value:'flow',label:'流程'},{value:'plugin',label:'插件'}]}/></Field><Field label="可见范围"><Choice value={draft.visibility} onChange={visibility=>setDraft(d=>({...d,visibility}))} options={[{value:'public',label:'公开市场'},{value:'private',label:'本租户'}]}/></Field>{(['name','version','tags'] as const).map((key,i)=><Field key={key} label={['名称','版本','标签'][i]}><TextInput value={draft[key]} onChange={v=>setDraft(d=>({...d,[key]:v}))}/></Field>)}</Fields><Field label="说明"><TextArea value={draft.description} onChange={description=>setDraft(d=>({...d,description}))}/></Field><Field label="流程 JSON／插件内容"><TextArea value={draft.content} onChange={content=>setDraft(d=>({...d,content}))} rows={7}/></Field><div className="cf-complete-actions"><Button theme="solid" disabled={!draft.name||!draft.content||!!op.busy} onClick={save}>确认发布</Button><Button onClick={()=>setPublish(false)}>取消</Button></div></Panel>}
  <div style={{display:'grid',gridTemplateColumns:'repeat(auto-fit,minmax(min(290px,100%),1fr))',gap:16}}>{(Array.isArray(r.data)?r.data:[]).map(x=><Card key={x.id} className="cf-complete-panel" title={x.name}><div className="cf-complete-actions"><Tag>{x.type==='plugin'?'插件':'流程'}</Tag>{x.visibility&&<Tag>{x.visibility==='private'?'本租户':'公开'}</Tag>}</div><p>{x.description||'暂无说明'}</p><p>{x.tags}</p><p>作者 {x.author??'—'} · 版本 {x.version??'—'} · 下载 {x.downloads??0} · 评分 {x.rating??'暂无'}</p><p className="cf-complete-description">ID {x.id}</p>{can&&<div className="cf-complete-actions"><Button theme="solid" disabled={!!op.busy} onClick={()=>void retrieve(x)}>获取 / 安装</Button>{(user?.authEnabled===false||x.tenantId===user?.tenantId)&&<Button type="danger" disabled={!!op.busy} onClick={async ()=>{if((await confirmDialog('确定删除市场条目「'+x.name+'」？')))void op.run('delete',async()=>{const {data}=await api.delete('/platform/market/'+encodeURIComponent(x.id));if(data?.code!=null&&data.code!==1)throw Error(data.message);return data})}}>删除</Button>}</div>}</Card>)}</div>
  {!r.loading&&!r.data?.length&&<Panel>暂无匹配条目。</Panel>}
  <Modal visible={!!pulled} title={pulled?.name+' · 市场内容'} width={760} onCancel={()=>{if(!op.busy)setPulled(null)}} footer={<Button disabled={!!op.busy} onClick={()=>setPulled(null)}>关闭</Button>}>
   <Status error={op.error} message={op.message}/>{pulled&&<><Code value={pulled.content}/>{flow?<><p>该条目包含完整流程 XML，可在预检后导入为停用流程。</p><div className="cf-complete-actions"><Button disabled={!canEdit||!!op.busy} onClick={()=>void checkImport()}>预检导入</Button><Button theme="solid" disabled={!canEdit||!!op.busy||preview?.supported!==true||preview?.cronValid!==true} onClick={()=>void importFlow()}>确认导入（停用）</Button></div>{preview&&<Code value={preview}/>}</>:<p>{pulled.type==='plugin'?'仅取得插件说明，不会自动加载 SPI。请按说明在画布配置已支持的节点。':'该市场条目只有说明，没有可导入的完整流程 XML。可使用示例模板创建完整停用流程。'}</p>}<Button onClick={()=>nav('/app/templates')}>查看示例模板</Button></>}
  </Modal>
 </Page>
}

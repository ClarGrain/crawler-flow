import {useEffect,useMemo,useRef,useState} from 'react';
import {useLocation,useNavigate} from 'react-router-dom';
import {Banner,Button,Space,Tag,Typography} from '@douyinfe/semi-ui';
import {MxGraphAdapter} from '../graph';
import type {FlowXml} from '../codec';
import './style.css';

declare global {
  interface Window {
    crawlerEditorCanLeave?:(reason?:string,stillCurrent?:()=>boolean)=>Promise<boolean>|boolean;
    crawlerEditorSignedOut?:()=>void;
  }
}
export default function EditorView(){
  const location=useLocation(),navigate=useNavigate();
  const frame=useRef<HTMLIFrameElement>(null),adapter=useRef<MxGraphAdapter|null>(null);
  const [ready,setReady]=useState(false),[error,setError]=useState(''),[summary,setSummary]=useState<FlowXml|null>(null);
  const src=useMemo(()=>{const query=new URLSearchParams(location.search);query.delete('legacy');return '/editor.html'+(query.size?'?'+query.toString():'')+location.hash;},[location.search,location.hash]);
  const [frameSrc,setFrameSrc]=useState(src);
  useEffect(()=>{
    // A new flow updates its own URL after save. Reflect it into the React route
    // without reloading the live frame or discarding undo history.
    if(adapter.current?.currentUrl()!==src)setFrameSrc(src);
  },[src]);
  useEffect(()=>{
    setReady(false);setError('');setSummary(null);
    adapter.current=frame.current?new MxGraphAdapter(frame.current):null;
    const guard=(reason?:string,stillCurrent?:()=>boolean)=>adapter.current?.canLeave(reason,stillCurrent)??true;
    const signedOut=()=>adapter.current?.signedOut();
    window.crawlerEditorCanLeave=guard;
    window.crawlerEditorSignedOut=signedOut;
    const check=window.setInterval(()=>setReady(adapter.current?.ready()??false),400);
    return ()=>{clearInterval(check);adapter.current?.dispose();adapter.current=null;
      if(window.crawlerEditorCanLeave===guard)delete window.crawlerEditorCanLeave;
      if(window.crawlerEditorSignedOut===signedOut)delete window.crawlerEditorSignedOut;
    };
  },[frameSrc]);
  useEffect(()=>{
    const timer=window.setInterval(()=>{
      const graph=adapter.current;
      if(!graph?.ready()||graph.dirty())return;
      const actual=graph.currentUrl();
      if(actual?.startsWith('/editor.html?')&&actual!==src&&frame.current?.getAttribute('src')===frameSrc){
        const actualId=new URL(actual,window.location.origin).searchParams.get('id');
        const outerId=new URL(src,window.location.origin).searchParams.get('id');
        if(actualId&&actualId!==outerId)navigate('/app/editor'+actual.slice('/editor.html'.length),{replace:true});
      }
    },500);
    return()=>clearInterval(timer);
  },[src,frameSrc,navigate]);
  const loaded=()=>{
    const page=adapter.current?.currentPage();
    if(page==='/login.html'){window.location.replace('/login.html');return;}
    if(page==='/crawlerList.html'||page==='/app/workflow'){navigate('/app/workflow',{replace:true});return;}
    setReady(adapter.current?.ready()??false);
  };
  function inspect(){
    try{setSummary(adapter.current!.inspect());setError('');}
    catch(e){setError(e instanceof Error?e.message:'无法读取流程结构');}
  }
  return <section className="cf-editor">
    <header className="cf-editor-toolbar">
      <div><Typography.Title heading={5}>流程设计</Typography.Title><Typography.Text type="tertiary">节点编排、调试、版本与草稿恢复</Typography.Text></div>
      <Space wrap>
        <Tag color="cyan">流程画布</Tag>
        <Button size="small" disabled={!ready} onClick={()=>adapter.current?.zoomOut()}>缩小</Button>
        <Button size="small" disabled={!ready} onClick={()=>adapter.current?.zoomIn()}>放大</Button>
        <Button size="small" disabled={!ready} onClick={()=>adapter.current?.fit()}>适应画布</Button>
        <Button size="small" disabled={!ready} onClick={inspect}>检查流程结构</Button>
        <Button size="small" onClick={()=>navigate('/app/workflow')}>返回爬虫列表</Button>
      </Space>
    </header>
    {error&&<Banner type="warning" description={error} closeIcon={null}/>}
    {summary&&<div className="cf-editor-summary">
      <b>当前画布：{summary.vertices} 个节点 · {summary.edges} 条连线</b>
      <div>{Object.entries(summary.shapes).map(([name,count])=><Tag key={name}>{name} · {count}</Tag>)}</div>
      <Button size="small" theme="borderless" onClick={()=>setSummary(null)}>关闭检查</Button>
    </div>}
    <iframe ref={frame} key={frameSrc} title="完整流程编辑器" src={frameSrc} onLoad={loaded} allowFullScreen allow="fullscreen"/>
  </section>
}

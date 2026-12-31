import {useEffect,useRef,useState} from 'react';
import {Link} from 'react-router-dom';

type OrbitHandle={setActivity:(value:number)=>void;dispose:()=>void};
type OrbitMount=(canvas:HTMLCanvasElement,toggle:HTMLButtonElement)=>OrbitHandle|undefined;
declare global {interface Window {crawlerOrbitMount?:OrbitMount}}
let loading:Promise<OrbitMount>|undefined;
function engine(){
 if(window.crawlerOrbitMount)return Promise.resolve(window.crawlerOrbitMount);
 if(!loading)loading=new Promise<OrbitMount>((resolve,reject)=>{
  const script=document.createElement('script');
  script.src='/js/orbit.js?v=7';
  const fail=()=>{script.remove();loading=undefined;reject(new Error('星轨绘制组件未加载'))};
  script.onload=()=>window.crawlerOrbitMount?resolve(window.crawlerOrbitMount):fail();
  script.onerror=fail;
  document.head.append(script);
 });
 return loading;
}
export default function Orbit({activity}:{activity:number}){
 const canvas=useRef<HTMLCanvasElement>(null),button=useRef<HTMLButtonElement>(null),handle=useRef<OrbitHandle>(),active=useRef(activity);
 const [failed,setFailed]=useState(false);
 useEffect(()=>{let cancelled=false;void engine().then(mount=>{
  if(cancelled||!canvas.current||!button.current)return;
  handle.current=mount(canvas.current,button.current);
  if(!handle.current){setFailed(true);return}
  handle.current.setActivity(active.current);
 }).catch(()=>{if(!cancelled)setFailed(true)});
 return()=>{cancelled=true;handle.current?.dispose();handle.current=undefined};
 },[]);
 useEffect(()=>{active.current=activity;handle.current?.setActivity(activity)},[activity]);
 return <div className="cf-orbit-zone">
  <div className="cf-orbit-map">
    <canvas ref={canvas} data-labels aria-hidden="true"/>
    <Link to="/app/workflow" title="打开爬虫列表">网页请求</Link>
    <Link to="/app/selector-health" title="打开选择器健康检查">数据解析</Link>
    <Link to="/app/functions" title="打开函数库">数据清洗</Link>
    <Link to="/app/data-center" title="打开数据中心">结果存储</Link>
    {failed&&<span className="cf-orbit-fallback">采集轨道示意图暂时无法绘制</span>}
  </div>
  <div className="cf-orbit-caption"><button ref={button} className="cf-orbit-toggle" aria-pressed={!matchMedia('(prefers-reduced-motion: reduce)').matches} disabled={failed}>播放动效</button><span>采集轨道示意 · 非实时地理流量</span></div>
 </div>
}

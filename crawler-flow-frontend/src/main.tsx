import React,{useEffect,useState,Suspense} from 'react';
import {createRoot} from 'react-dom/client';
import {createBrowserRouter,RouterProvider,Navigate,useLocation,useNavigate,useBlocker} from 'react-router-dom';
import {Button,Spin,Banner,Input,Typography,Empty} from '@douyinfe/semi-ui';
import {IconSearch,IconExit,IconMenu,IconRefresh} from '@douyinfe/semi-icons';
import {modules,type ModuleRoute} from './routes';
import {useAuthStore} from './stores/auth';
import '@douyinfe/semi-ui/dist/css/semi.min.css';
import './style.less';
const imports=import.meta.glob<{default:React.ComponentType}>('./modules/**/index.tsx');
const components=new Map<string,React.LazyExoticComponent<React.ComponentType>>();
function native(route:ModuleRoute){
 const keys=[route.key,...(route.aliases??[])];for(const key of keys)for(const file of ['./modules/'+key+'/index.tsx','./modules/'+key+'/view/index.tsx']){const importer=imports[file];if(importer){if(!components.has(file))components.set(file,React.lazy(importer));return components.get(file)}}
}
class ModuleBoundary extends React.Component<{children:React.ReactNode},{failed:boolean}>{
 state={failed:false};static getDerivedStateFromError(){return {failed:true}}
 render(){return this.state.failed?<Banner type="danger" description={<span>模块加载失败，请刷新重试。 <Button size="small" onClick={()=>location.reload()}>重新加载</Button></span>}/>:this.props.children}
}
function Shell(){
 const auth=useAuthStore(),location=useLocation(),navigate=useNavigate();
 const [query,setQuery]=useState(''),[collapsed,setCollapsed]=useState(()=>window.innerWidth<900),[signingOut,setSigningOut]=useState(false),[logoutError,setLogoutError]=useState('');
 const route=modules.find(m=>m.key===location.pathname.split('/')[2])??modules[0],Native=native(route),isAdmin=auth.user?.role==='admin'||auth.user?.authEnabled===false;
 const canAccess=(r:ModuleRoute)=>!r.admin||(isAdmin&&(r.key!=='audit'||auth.user?.authEnabled===false||auth.user?.tenantId==='default'));
 const canLeave=(reason?:string)=>{try{return window.crawlerEditorCanLeave?.(reason)??true}catch{return false}};
 const blocker=useBlocker(({currentLocation,nextLocation})=>currentLocation.pathname+currentLocation.search+currentLocation.hash!==nextLocation.pathname+nextLocation.search+nextLocation.hash&&!canLeave());
 useEffect(()=>{if(blocker.state==='blocked')blocker.reset()},[blocker]);
 useEffect(()=>{void auth.load();const expired=()=>window.location.replace('/login.html');window.addEventListener('crawler:session-expired',expired);return()=>window.removeEventListener('crawler:session-expired',expired)},[]);
 // The serialized mxGraph canvas is the only embedded specialist engine.
 // Related links from that frame stay in the same React workbench.
 useEffect(()=>{function message(event:MessageEvent){
  if(event.origin!==window.location.origin||event.source!==document.querySelector<HTMLIFrameElement>('iframe[title="完整流程编辑器"]')?.contentWindow)return;
  if(event.data?.kind!=='openMenu')return;try{const url=new URL(event.data.page,window.location.origin);if(url.origin!==window.location.origin)return;
   const target=modules.find(r=>'/'+r.legacy.split('?')[0]===url.pathname);if(target&&canAccess(target))navigate('/app/'+target.key+url.search+url.hash)
  }catch{/* Ignore malformed messages. */}
 }window.addEventListener('message',message);return()=>window.removeEventListener('message',message)},[navigate,isAdmin,auth.user?.tenantId,auth.user?.authEnabled]);
 function select(r:ModuleRoute){navigate('/app/'+r.key);if(window.innerWidth<900)setCollapsed(true)}
 const onLogout=async()=>{if(!canLeave('logout'))return;setSigningOut(true);setLogoutError('');try{await auth.logout();window.crawlerEditorSignedOut?.();Object.keys(sessionStorage).filter(k=>/^gf-(editor-draft:|import-)/.test(k)).forEach(k=>sessionStorage.removeItem(k));window.location.replace('/login.html')}catch{setLogoutError('退出失败，请重试')}finally{setSigningOut(false)}};
 const visible=modules.filter(r=>r.group!=='相关工具'&&canAccess(r)&&r.title.toLowerCase().includes(query.toLowerCase())),groups=[...new Set(visible.map(r=>r.group))];
 if(auth.loading)return <div className="center"><Spin size="large" tip="正在连接工作台…"/></div>;
 if(auth.error)return <div className="center"><Banner type="danger" description={auth.error}/><Button onClick={auth.load}>重新连接</Button></div>;
 return <div className={'cf-shell '+(collapsed?'collapsed':'')}>
  <aside className="cf-side" id="gf-menu"><div className="cf-logo"><img src="/resources/orbit.svg" alt=""/><div>CrawlerFlow<small>数据自动化工作台</small></div></div><Input prefix={<IconSearch/>} value={query} onChange={setQuery} placeholder="搜索模块" aria-label="搜索模块"/>
  <nav>{groups.map(group=><section key={group}><h3>{group}</h3>{visible.filter(r=>r.group===group).map(r=><button key={r.key} className={r.key===route.key?'active':''} onClick={()=>select(r)} aria-current={r.key===route.key?'page':undefined}><span>{r.title}</span><i className="native"/></button>)}</section>)}</nav><div className="cf-sidebar-foot">CrawlerFlow · 统一数据工作台</div></aside>
  <div className="cf-body"><header className="cf-header"><Button icon={<IconMenu/>} theme="borderless" onClick={()=>setCollapsed(!collapsed)} aria-label="切换菜单"/><Typography.Text strong>{route.title}</Typography.Text><div className="cf-spacer"/><Button icon={<IconRefresh/>} theme="borderless" aria-label="刷新" onClick={()=>{if(canLeave())window.location.reload()}}/><Typography.Text>{auth.user?.username??'本地演示'}{auth.user?.role?' · '+auth.user.role:''}</Typography.Text>{auth.user?.authEnabled!==false&&<Button icon={<IconExit/>} theme="borderless" loading={signingOut} onClick={onLogout}>退出</Button>}</header>
  {logoutError&&<Banner type="danger" description={logoutError}/>}
  <main className="cf-main native-view">{!canAccess(route)?<Empty title="无访问权限" description="此功能仅授权管理员可用"/>:!Native?<Empty title="模块不可用" description="请刷新或联系管理员"/>:<ModuleBoundary key={route.key}><Suspense fallback={<div className="center"><Spin size="large"/></div>}><Native/></Suspense></ModuleBoundary>}</main>
  </div></div>
}
const router=createBrowserRouter([{path:'/',element:<Navigate to="/app/dashboard" replace/>},{path:'/app/*',element:<Shell/>},{path:'*',element:<Navigate to="/app/dashboard" replace/>}]);
document.body.setAttribute('theme-mode','dark');
createRoot(document.getElementById('root')!).render(<RouterProvider router={router}/>);

import React, {useEffect,useRef,useState,Suspense} from 'react';
import {createRoot} from 'react-dom/client';
import {createBrowserRouter,RouterProvider,Navigate,useLocation,useNavigate,useBlocker} from 'react-router-dom';
import {Button, Tag, Spin, Banner, Input, Typography, Empty} from '@douyinfe/semi-ui';
import {IconSearch,IconExit,IconMenu,IconRefresh} from '@douyinfe/semi-icons';
import {modules,type ModuleRoute} from './routes';
import {useAuthStore} from './stores/auth';
import '@douyinfe/semi-ui/dist/css/semi.min.css';
import './style.less';
type LegacyWindow=Window & {gfEditorCanLeave?:(reason?:string)=>boolean;gfEditorSignedOut?:()=>void};
const imports=import.meta.glob<{default:React.ComponentType}>('./modules/**/index.tsx');
const components=new Map<string,React.LazyExoticComponent<React.ComponentType>>();
function native(route:ModuleRoute){
 const keys=[route.key,...(route.aliases??[])];
 for(const key of keys) for(const file of ['./modules/'+key+'/index.tsx','./modules/'+key+'/view/index.tsx']){
  const importer=imports[file];if(importer){if(!components.has(file))components.set(file,React.lazy(importer));return components.get(file);}
 }
}
function legacyUrl(route:ModuleRoute,search:string,hash:string){
 const [path,query='']=route.legacy.split('?');const merged=new URLSearchParams(query);new URLSearchParams(search).forEach((v,k)=>merged.set(k,v));merged.delete('legacy');return '/'+path+(merged.size?'?'+merged.toString():'')+hash;
}
class ModuleBoundary extends React.Component<{fallback:string;children:React.ReactNode},{failed:boolean}>{
 state={failed:false};static getDerivedStateFromError(){return {failed:true};}
 render(){return this.state.failed?<Banner type="danger" description={<span>新版模块加载失败。<a href={this.props.fallback}>打开原版页面</a></span>}/>:this.props.children;}
}
function Shell(){
 const auth=useAuthStore();const location=useLocation();const navigate=useNavigate();
 const [query,setQuery]=useState(''),[collapsed,setCollapsed]=useState(()=>window.innerWidth<900),[signingOut,setSigningOut]=useState(false),[logoutError,setLogoutError]=useState('');
 const frame=useRef<HTMLIFrameElement>(null);
 const route=modules.find(m=>m.key===location.pathname.split('/')[2])??modules[0];
 const isAdmin=auth.user?.role==='admin'||auth.user?.authEnabled===false;
 const Native=native(route);const useLegacy=!Native||new URLSearchParams(location.search).get('legacy')==='1';
 const url=legacyUrl(route,location.search,location.hash);
 const canAccess=(r:ModuleRoute)=>!r.admin||(isAdmin&&(r.key!=='audit'||auth.user?.authEnabled===false||auth.user?.tenantId==='default'));
 const allowed=canAccess(route);
 const canLeave=(reason?:string)=>{try{ const guard=(window as Window & {crawlerEditorCanLeave?:(reason?:string)=>boolean}).crawlerEditorCanLeave;if(guard&&!guard(reason))return false;return frame.current?.contentWindow ? ((frame.current.contentWindow as LegacyWindow).gfEditorCanLeave?.(reason)??true):true;}catch{return false;}};
 const blocker=useBlocker(({currentLocation,nextLocation})=>currentLocation.pathname+currentLocation.search+currentLocation.hash!==nextLocation.pathname+nextLocation.search+nextLocation.hash && !canLeave());
 useEffect(()=>{if(blocker.state==='blocked')blocker.reset();},[blocker]);
 useEffect(()=>{void auth.load();const expired=()=>{locationReplace();};window.addEventListener('crawler:session-expired',expired);return()=>window.removeEventListener('crawler:session-expired',expired);},[]);
 function locationReplace(){window.location.replace('/login.html');}
 useEffect(()=>{function message(event:MessageEvent){if(event.origin!==window.location.origin||event.source!==frame.current?.contentWindow)return;if(event.data?.kind==='openMenu'){const target=modules.find(r=>r.legacy.split('?')[0]===event.data.page);if(target&&canAccess(target))navigate('/app/'+target.key+'?legacy=1');}}window.addEventListener('message',message);return()=>window.removeEventListener('message',message);},[navigate,isAdmin,auth.user?.tenantId,auth.user?.authEnabled]);
 function select(r:ModuleRoute){navigate('/app/'+r.key);if(window.innerWidth<900)setCollapsed(true);}
 const onLogout=async()=>{if(!canLeave('logout'))return;setSigningOut(true);setLogoutError('');try{await auth.logout();(window as Window & {crawlerEditorSignedOut?:()=>void}).crawlerEditorSignedOut?.();(frame.current?.contentWindow as LegacyWindow|null)?.gfEditorSignedOut?.();Object.keys(sessionStorage).filter(k=>/^gf-(editor-draft:|import-)/.test(k)).forEach(k=>sessionStorage.removeItem(k));locationReplace();}catch{setLogoutError('退出失败，请重试');}finally{setSigningOut(false);}};
 const visible=modules.filter(r=>r.group!=='相关工具'&&canAccess(r)&&r.title.toLowerCase().includes(query.toLowerCase()));
 const groups=[...new Set(visible.map(r=>r.group))];
 if(auth.loading)return <div className="center"><Spin size="large" tip="正在连接工作台…"/></div>;
 if(auth.error)return <div className="center"><Banner type="danger" description={auth.error}/><Button onClick={auth.load}>重新连接</Button><Button onClick={()=>window.location.assign('/legacy-index.html')}>原版工作台</Button></div>;
 return <div className={'cf-shell '+(collapsed?'collapsed':'')}>
  <aside className="cf-side" id="gf-menu">
   <div className="cf-logo"><img src="/resources/orbit.svg" alt=""/><div>CrawlerFlow<small>数据自动化工作台</small></div></div>
   <Input prefix={<IconSearch/>} value={query} onChange={setQuery} placeholder="搜索模块" aria-label="搜索模块"/>
   <nav>{groups.map(group=><section key={group}><h3>{group}</h3>{visible.filter(r=>r.group===group).map(r=><button key={r.key} className={r.key===route.key?'active':''} onClick={()=>select(r)} aria-current={r.key===route.key?'page':undefined}><span>{r.title}</span><i className={native(r)?'native':'legacy'}/></button>)}</section>)}</nav>
   <div className="cf-sidebar-foot">● React 模块　○ 兼容页面</div>
  </aside>
  <div className="cf-body">
   <header className="cf-header"><Button icon={<IconMenu/>} theme="borderless" onClick={()=>setCollapsed(!collapsed)} aria-label="切换菜单"/><Typography.Text strong>{route.title}</Typography.Text><Tag color={useLegacy||route.key==='editor'?'amber':'cyan'}>{useLegacy?'兼容模式':route.key==='editor'?'React + 兼容画布':'React 模块'}</Tag><div className="cf-spacer"/><Button theme="borderless" onClick={()=>{if(canLeave())window.location.assign('/legacy-index.html');}}>完整原版工作台</Button><Typography.Text>{auth.user?.username??'鉴权已关闭'}{auth.user?.role?' · '+auth.user.role:''}</Typography.Text>{auth.user?.authEnabled!==false&&<Button icon={<IconExit/>} theme="borderless" loading={signingOut} onClick={onLogout}>退出</Button>}</header>
   {logoutError&&<Banner type="danger" description={logoutError}/>}
   <div className="cf-strip"><span>{useLegacy?'兼容页面保留原有全部功能与交互。':'新版 React 模块正在迁移，原版功能仍可随时访问。'}</span>{Native&&<Button size="small" theme="borderless" onClick={()=>{const q=new URLSearchParams(location.search);if(useLegacy)q.delete('legacy');else q.set('legacy','1');navigate(location.pathname+(q.size?'?'+q.toString():'')+location.hash);}}>{useLegacy?'切换新版':'切换完整原版'}</Button>}<Button size="small" icon={<IconRefresh/>} theme="borderless" onClick={()=>{if(canLeave())window.location.reload();}}>刷新</Button></div>
   <main className={'cf-main '+(useLegacy?'frame':'native-view')}>{!allowed?<Empty title="无访问权限" description="此功能仅管理员可用"/>:useLegacy?<iframe ref={frame} key={url} src={url} title={route.title} allow="fullscreen" allowFullScreen onLoad={()=>{try{if(frame.current?.contentWindow?.location.pathname==='/login.html')locationReplace();}catch{/* same-origin only */}}}/>:<ModuleBoundary key={route.key} fallback={url}><Suspense fallback={<div className="center"><Spin size="large"/></div>}>{Native&&<Native/>}</Suspense></ModuleBoundary>}</main>
  </div>
 </div>
}
const router=createBrowserRouter([{path:'/',element:<Navigate to="/app/dashboard" replace/>},{path:'/app/*',element:<Shell/>},{path:'*',element:<Navigate to="/app/dashboard" replace/>}]);
document.body.setAttribute('theme-mode','dark');
createRoot(document.getElementById('root')!).render(<RouterProvider router={router}/>);

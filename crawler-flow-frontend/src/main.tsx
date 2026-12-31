import React,{useEffect,useRef,useState,Suspense} from 'react';
import {createRoot} from 'react-dom/client';
import {createBrowserRouter,RouterProvider,Navigate,useLocation,useNavigate,useBlocker} from 'react-router-dom';
import {Button,Spin,Banner,Input,Modal,Typography,Empty} from '@douyinfe/semi-ui';
import {IconSearch,IconExit,IconMenu,IconRefresh,IconGridStroked,IconList,IconCalendarStroked,IconBranch,IconCodeStroked,IconTemplateStroked,IconBox,IconTerminal,IconAIWandLevel1,IconGridRectangle,IconServerStroked,IconHistory,IconBellStroked,IconLink,IconUserCardPhone,IconMonitorStroked,IconKeyStroked,IconDeleteStroked,IconUserStroked,IconFile,IconLayers} from '@douyinfe/semi-icons';
import {read} from './services/operational';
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
const navIcons:Record<string,typeof IconSearch>={dashboard:IconGridStroked,tasks:IconList,scheduler:IconCalendarStroked,workflow:IconBranch,editor:IconCodeStroked,templates:IconTemplateStroked,market:IconBox,functions:IconTerminal,ai:IconAIWandLevel1,'data-center':IconGridRectangle,datasource:IconServerStroked,executions:IconHistory,alerts:IconBellStroked,'selector-health':IconLink,mobile:IconUserCardPhone,monitor:IconMonitorStroked,security:IconKeyStroked,trash:IconDeleteStroked,users:IconUserStroked,audit:IconFile,platform:IconLayers};
function RouteIcon({route}:{route:ModuleRoute}){const Icon=navIcons[route.key]??IconFile;return <Icon aria-hidden={true} size="default"/>}
function Shell(){
 const auth=useAuthStore(),location=useLocation(),navigate=useNavigate();
 const [query,setQuery]=useState(''),[collapsed,setCollapsed]=useState(()=>window.innerWidth<900),[editorCollapsed,setEditorCollapsed]=useState(true),[searchOpen,setSearchOpen]=useState(false),[alerts,setAlerts]=useState<number>(),[signingOut,setSigningOut]=useState(false),[logoutError,setLogoutError]=useState('');
 const route=modules.find(m=>m.key===location.pathname.split('/')[2])??modules[0],Native=native(route),isAdmin=auth.user?.role==='admin'||auth.user?.authEnabled===false;
 const isEditor=route.key==='editor',menuCollapsed=isEditor?editorCollapsed:collapsed;
 const setMenuCollapsed=isEditor?setEditorCollapsed:setCollapsed;
 const canAccess=(r:ModuleRoute)=>!r.admin||(isAdmin&&(r.key!=='audit'||auth.user?.authEnabled===false||auth.user?.tenantId==='default'));
 // React Router's predicate is synchronous. Block the transition first, then
 // resolve the editor's async themed confirmation before proceeding or resetting.
 const canLeave=async(reason?:string,stillCurrent?:()=>boolean)=>{try{return await (window.crawlerEditorCanLeave?.(reason,stillCurrent)??true)}catch{return false}};
 const blocker=useBlocker(({currentLocation,nextLocation})=>!!window.crawlerEditorCanLeave&&currentLocation.pathname+currentLocation.search+currentLocation.hash!==nextLocation.pathname+nextLocation.search+nextLocation.hash);
 const latestBlocker=useRef(blocker),checkingLeave=useRef(false);
 latestBlocker.current=blocker;
 useEffect(()=>{
  if(blocker.state!=='blocked'||checkingLeave.current)return;
  checkingLeave.current=true;
  const target=blocker.location.key;
  const stillCurrent=()=>latestBlocker.current.state==='blocked'&&latestBlocker.current.location.key===target;
  void canLeave(undefined,stillCurrent).then(approved=>{
   const transition=latestBlocker.current;
   if(transition.state==='blocked'){if(approved&&stillCurrent())transition.proceed();else transition.reset()}
  }).finally(()=>{checkingLeave.current=false});
 },[blocker]);
 useEffect(()=>{void auth.load();const expired=()=>window.location.replace('/login.html');window.addEventListener('crawler:session-expired',expired);return()=>window.removeEventListener('crawler:session-expired',expired)},[]);
 // The serialized mxGraph canvas is the only embedded specialist engine.
 // Related links from that frame stay in the same React workbench.
 useEffect(()=>{function message(event:MessageEvent){
  if(event.origin!==window.location.origin||event.source!==document.querySelector<HTMLIFrameElement>('iframe[title="完整流程编辑器"]')?.contentWindow)return;
  if(event.data?.kind!=='openMenu')return;try{const url=new URL(event.data.page,window.location.origin);if(url.origin!==window.location.origin)return;
   const target=modules.find(r=>'/'+r.legacy.split('?')[0]===url.pathname);if(target&&canAccess(target))navigate('/app/'+target.key+url.search+url.hash)
  }catch{/* Ignore malformed messages. */}
 }window.addEventListener('message',message);return()=>window.removeEventListener('message',message)},[navigate,isAdmin,auth.user?.tenantId,auth.user?.authEnabled]);
 useEffect(()=>{if(!auth.user)return;const c=new AbortController();const load=()=>{if(!document.hidden)void read<{openCount?:number}>('/alerts/summary',undefined,c.signal).then(d=>{if(!c.signal.aborted&&typeof d?.openCount==='number')setAlerts(d.openCount)}).catch(()=>{})};load();const id=setInterval(load,30000);return()=>{c.abort();clearInterval(id)}},[auth.user]);
 useEffect(()=>{const listener=(e:KeyboardEvent)=>{if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='k'){e.preventDefault();setQuery('');setSearchOpen(true)}};window.addEventListener('keydown',listener);return()=>window.removeEventListener('keydown',listener)},[]);
 function select(r:ModuleRoute){navigate('/app/'+r.key);setSearchOpen(false);setQuery('');if(window.innerWidth<900){setCollapsed(true);setEditorCollapsed(true)}}
 const onLogout=async()=>{if(!await canLeave('logout'))return;setSigningOut(true);setLogoutError('');try{await auth.logout();window.crawlerEditorSignedOut?.();Object.keys(sessionStorage).filter(k=>/^gf-(editor-draft:|import-)/.test(k)).forEach(k=>sessionStorage.removeItem(k));window.location.replace('/login.html')}catch{setLogoutError('退出失败，请重试')}finally{setSigningOut(false)}};
 const visible=modules.filter(r=>r.group!=='相关工具'&&canAccess(r)),groups=[...new Set(visible.map(r=>r.group))],matches=visible.filter(r=>r.title.toLowerCase().includes(query.trim().toLowerCase()));
 if(auth.loading)return <div className="center"><Spin size="large" tip="正在连接工作台…"/></div>;
 if(auth.error)return <div className="center"><Banner type="danger" description={auth.error}/><Button onClick={auth.load}>重新连接</Button></div>;
 return <div className={'cf-shell '+(menuCollapsed?'collapsed ':'')+(isEditor?'editor-mode':'')}>
  <aside className="cf-side" id="gf-menu"><div className="cf-logo"><img src="/resources/orbit.svg" alt=""/><span>Crawler<b>Flow</b></span></div>
  <nav>{groups.map(group=><section key={group}><h3>{group}</h3>{visible.filter(r=>r.group===group).map(r=><button key={r.key} className={r.key===route.key?'active':''} onClick={()=>select(r)} aria-current={r.key===route.key?'page':undefined} title={r.title}><RouteIcon route={r}/><span>{r.title}</span></button>)}</section>)}</nav></aside>
  {!menuCollapsed&&<button type="button" className="cf-menu-scrim" aria-label="收起菜单" onClick={()=>setMenuCollapsed(true)}/>}
  <div className="cf-body"><header className="cf-header">
   <Button icon={<IconMenu/>} theme="borderless" onClick={()=>setMenuCollapsed(!menuCollapsed)} aria-label="切换菜单"/>
   <span className="cf-current-route">{route.title}</span><div className="cf-spacer"/>
   <Button icon={<IconSearch/>} theme="borderless" aria-label="搜索模块" title="搜索模块（⌘ / Ctrl + K）" onClick={()=>{setQuery('');setSearchOpen(true)}}/>
   <span className={'cf-alert-shortcut '+(alerts&&alerts>0?'has-alert':'')}><Button icon={<IconBellStroked/>} theme="borderless" aria-label="打开告警中心" title={alerts==null?'告警中心':'待处理告警 '+alerts+' 条'} onClick={()=>select(modules.find(r=>r.key==='alerts')!)}/></span>
   <Button icon={<IconRefresh/>} theme="borderless" aria-label="刷新工作台" title="刷新工作台" onClick={async()=>{if(await canLeave())window.location.reload()}}/>
   <span className="cf-avatar" aria-hidden="true">{(auth.user?.username||'本').slice(0,1).toUpperCase()}</span><Typography.Text className="cf-header-user" title={(auth.user?.username??'本地演示')+(auth.user?.role?' · '+auth.user.role:'')}>{auth.user?.username??'本地演示'}{auth.user?.role?' · '+auth.user.role:''}</Typography.Text>
   {auth.user?.authEnabled!==false&&<Button icon={<IconExit/>} theme="borderless" loading={signingOut} aria-label="退出登录" title="退出登录" onClick={onLogout}/>}
  </header>
  {logoutError&&<Banner type="danger" description={logoutError}/>}
  <main className={'cf-main native-view'+(isEditor?' cf-editor-main':'')}>{!canAccess(route)?<Empty title="无访问权限" description="此功能仅授权管理员可用"/>:!Native?<Empty title="模块不可用" description="请刷新或联系管理员"/>:<ModuleBoundary key={route.key}><Suspense fallback={<div className="center"><Spin size="large"/></div>}><Native/></Suspense></ModuleBoundary>}</main>
  </div>
  <Modal title="搜索模块" visible={searchOpen} onCancel={()=>setSearchOpen(false)} footer={null} width={460} className="cf-search-modal"><Input prefix={<IconSearch/>} value={query} onChange={setQuery} placeholder="输入页面名称" aria-label="搜索模块" autoFocus onEnterPress={()=>matches[0]&&select(matches[0])}/><div className="cf-search-results">{matches.length?matches.map(r=><button type="button" key={r.key} onClick={()=>select(r)}><RouteIcon route={r}/><span>{r.title}</span><small>{r.group}</small></button>):<p>没有匹配的模块</p>}</div></Modal>
 </div>
}
const router=createBrowserRouter([{path:'/',element:<Navigate to="/app/dashboard" replace/>},{path:'/app/*',element:<Shell/>},{path:'*',element:<Navigate to="/app/dashboard" replace/>}]);
document.body.setAttribute('theme-mode','dark');
createRoot(document.getElementById('root')!).render(<RouterProvider router={router}/>);

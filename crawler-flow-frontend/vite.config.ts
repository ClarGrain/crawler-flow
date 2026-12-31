import {defineConfig, loadEnv} from 'vite';
import react from '@vitejs/plugin-react';
import {resolve} from 'node:path';
import {writeFileSync,readFileSync} from 'node:fs';
import {modules} from './src/routes';
export default defineConfig(({mode})=>{
 const env=loadEnv(mode,process.cwd(),'');
 const target=env.CRAWLER_API_TARGET || 'http://127.0.0.1:8088';
 const proxy=Object.fromEntries(['/rest','/auth','/crawler','/ws','/websocket','/platform','/ai','/alerts','/selector-health','/templates','/api','/actuator','/export','/execution','/task','/datasource','/function','/job','/proxy','/dashboard','/data-center'].map(path=>['^'+path+'(?:/|\\?|$)',{target,changeOrigin:false,ws:path==='/ws'||path==='/websocket'}]));
 // Standalone legacy workbench URLs now resolve to the same React routes.
 // Original public fixtures remain for historical regression tests, not a second shipped workbench.
 const redirects=Object.fromEntries([['legacy-index.html','dashboard'],...modules.filter(m=>m.key!=='editor').map(m=>[m.legacy.split('?')[0],m.key])]);
 const canonical=(key:string)=>'/app/'+key;
 const redirectHtml=(key:string)=>`<!doctype html><html lang="zh-CN"><meta charset="UTF-8"><title>CrawlerFlow</title><script>location.replace(${JSON.stringify(canonical(key))}+location.search+location.hash)</script><a href="${canonical(key)}">进入工作台</a></html>`;
 const editorRedirect=(html:string)=>html.replace(/<head>/i,'<head><script>if(window.top===window.self)location.replace("/app/editor"+location.search+location.hash)</script>');
 const unifiedRoutes={name:'crawler-unified-routes',configureServer(server:any){server.middlewares.use((req:any,res:any,next:any)=>{const url=new URL(req.url||'/', 'http://localhost');const path=url.pathname.slice(1);if(redirects[path]){res.statusCode=302;res.setHeader('Location',canonical(redirects[path])+url.search);res.end();return}if(path==='editor.html'){res.setHeader('Content-Type','text/html; charset=utf-8');res.end(editorRedirect(readFileSync(resolve(server.config.publicDir,'editor.html'),'utf-8')));return}next()})},closeBundle(){const out=resolve(process.cwd(),'dist');for(const [path,key] of Object.entries(redirects))writeFileSync(resolve(out,path),redirectHtml(key));const file=resolve(out,'editor.html');const original=readFileSync(file,'utf-8');writeFileSync(file,editorRedirect(original))}};
 return {plugins:[react(),unifiedRoutes],resolve:{alias:{'@':resolve(process.cwd(),'src')}},server:{proxy}};
});

import {defineConfig, loadEnv} from 'vite';
import react from '@vitejs/plugin-react';
import {resolve} from 'node:path';
export default defineConfig(({mode})=>{
 const env=loadEnv(mode,process.cwd(),'');
 const target=env.CRAWLER_API_TARGET || 'http://127.0.0.1:8088';
 const proxy=Object.fromEntries(['/rest','/auth','/crawler','/ws','/websocket','/platform','/ai','/alerts','/selector-health','/templates','/api','/actuator','/export','/execution','/task','/datasource','/function','/job','/proxy','/dashboard','/data-center'].map(path=>['^'+path+'(?:/|\\?|$)',{target,changeOrigin:false,ws:path==='/ws'||path==='/websocket'}]));
 return {plugins:[react()],resolve:{alias:{'@':resolve(process.cwd(),'src')}},server:{proxy}};
});

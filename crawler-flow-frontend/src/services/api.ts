import axios from 'axios';
export const api=axios.create({baseURL:'/',withCredentials:true,timeout:30000});
api.interceptors.request.use(config=>{
 if(!['get','head','options'].includes((config.method||'get').toLowerCase())) config.headers.set('X-Crawler-CSRF','1');
 return config;
});
api.interceptors.response.use(r=>r,e=>{
 if(e.response?.status===401 && !String(e.config?.url).includes('/auth/me') && !String(e.config?.url).includes('/auth/login')){
  window.dispatchEvent(new Event('crawler:session-expired'));
 }
 return Promise.reject(e);
});
export default api;

import {create} from 'zustand';
import api from '../services/api';
export interface SessionUser {username?:string;role?:string;tenantId?:string;authEnabled:boolean;permissions?:string[];}
interface AuthState {user:SessionUser|null;loading:boolean;error:string|null;load:()=>Promise<void>;logout:()=>Promise<void>;}
export const useAuthStore=create<AuthState>(set=>({
 user:null,loading:true,error:null,
 load:async()=>{set({loading:true,error:null});try{const {data}=await api.get<SessionUser>('/auth/me');if(data.authEnabled!==false&&!data.username){location.replace('/login.html');return;}set({user:data,loading:false});}catch(e){const status=(e as {response?:{status?:number}}).response?.status;if(status===401){location.replace('/login.html');return;}set({loading:false,error:'无法读取登录状态，请确认后端已启动后重试。'});}},
 logout:async()=>{await api.post('/auth/logout');set({user:null});}
}));

import axios from 'axios';
import { api } from './api';
export type Envelope<T> = { code: number; message?: string; data: T };
export function errorMessage(e: unknown): string {
  if (axios.isAxiosError(e)) return e.response?.data?.message || (e.response?.status === 401 ? '登录已失效，请重新登录。' : e.message);
  return e instanceof Error ? e.message : '请求失败';
}
export async function read<T>(path: string, params?: Record<string, string | number>, signal?: AbortSignal): Promise<T> {
  const { data } = await api.get<Envelope<T>>(path, { params, signal, timeout: 15000 });
  if (data.code !== 1) throw new Error(data.message || '读取失败');
  return data.data;
}
export async function post<T>(path: string, body?: unknown): Promise<T> {
  const { data } = await api.post<Envelope<T>>(path, body, { headers: {'X-Crawler-CSRF':'1'}, timeout: 120000 });
  if (data.code !== 1) throw new Error(data.message || '操作失败');
  return data.data;
}
export type User = { authEnabled?: boolean; role?: string; permissions?: string[] };
export async function canRun(signal?: AbortSignal) {
  const {data: user} = await api.get<User>('/auth/me',{signal,timeout:10000});
  return user.authEnabled === false || user.role === 'admin' || user.permissions?.includes('run') === true;
}
export const statusLabels: Record<string,string> = {QUEUED:'排队中',RUNNING:'运行中',PAUSED:'已暂停',CANCELLED:'已取消',FAILED:'失败',SUCCESS:'成功',PARTIALLY_SUCCEEDED:'部分成功'};
export const statusColor = (s: string): 'green'|'red'|'blue'|'orange'|'grey' => s === 'SUCCESS' ? 'green' : s === 'FAILED' ? 'red' : s === 'RUNNING' ? 'blue' : s === 'PARTIALLY_SUCCEEDED' || s === 'PAUSED' ? 'orange' : 'grey';
export const triggerLabels: Record<string,string> = {MANUAL:'手动',SCHEDULED:'定时',TEST:'编辑器测试',REST:'接口调用',RESUME:'断点续跑'};
export const duration = (v?: number) => v == null ? '—' : v < 1000 ? v + ' ms' : (v/1000).toFixed(v < 10000 ? 2 : 1) + ' s';
export const num = (v?: number) => v == null ? '—' : v.toLocaleString('zh-CN');
export const rate = (v?: number) => v == null ? '—' : (v * 100).toFixed(1) + '%';

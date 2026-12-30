# CrawlerFlow 前端

React 18 + TypeScript + Vite + Semi Design + Zustand + React Router + Axios，Tailwind utilities 与 Less 可并行使用。后端仍负责认证、授权、租户校验与数据持久化；前端不额外存储登录凭据。

```bash
npm ci
npm run dev
npm run build
```

开发服务器默认仅绑定本机，开发模式代理至同机 `http://127.0.0.1:8088`，可通过 `CRAWLER_API_TARGET` 指定后端。应用与接口应使用同源入口；代理保留外部 Host/Origin 供后端 CSRF 校验。直接访问 `/login.html` 使用完整原版登录流程。旧版 HTML、CSS、JS 和静态资源继续由 `public/` 原样提供；`/legacy-index.html` 是完整旧版工作台。新路由为 `/app/<module>`，各模块有兼容页面入口。尚未完全迁移的业务交互保留在原版，不能仅以出现了 React 路由视为功能迁移结束。

模块接口：`src/modules/<name>/view/index.tsx` 默认导出组件，外部接口调用使用 `src/services/api.ts`，身份状态使用 `src/stores/auth.ts`。Axios 为同源请求设置 session cookie 和非只读请求 CSRF 标记。401 进入原版登录。路由变更及显式退出前调用编辑器的同步未保存检查；直接关闭浏览器则由编辑器自己的 beforeunload 保护。

构建产物 `dist/` 可由同源反向代理提供，并将业务接口和 WebSocket 转发至后端。禁止将后端接口错误回退至 SPA HTML。

本次锁定依赖版本：React 18.3.1、Semi Design 2.106.0、React Router DOM 7.18.8、Axios 1.23.0、Zustand 5.1.1、Vite 6.4.6、TypeScript 5.9.3、Tailwind CSS 3.4.19、Less 4.9.1。安装后执行 `npm audit` 与 `npm audit --omit=dev` 均未报告已知依赖漏洞（以当次审计数据库为准）。

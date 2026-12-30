/* Per-execution requests. Never insert captured markup into the active document. */
(function () {
    'use strict';
    const dialog = document.createElement('dialog');
    dialog.className = 'gf-trace';
    dialog.setAttribute('aria-labelledby', 'gt-title');
    dialog.innerHTML = '<header><div><h2 id="gt-title">请求日志</h2><small></small></div>'
        + '<button type="button" class="gt-refresh">刷新</button>'
        + '<button type="button" class="gt-close" aria-label="关闭请求日志">✕</button></header>'
        + '<div class="gt-content"><div class="gt-side"><div class="gt-list" aria-label="请求列表"></div>'
        + '<div class="gt-nav"><button type="button">上一页</button><small></small><button type="button">下一页</button></div></div>'
        + '<section class="gt-detail" aria-label="请求详情" aria-live="polite"></section></div>';
    document.body.append(dialog);
    const find = selector => dialog.querySelector(selector);
    const panel = find('.gt-detail'), list = find('.gt-list'), nav = find('.gt-nav');
    const [previous, next] = nav.querySelectorAll('button');
    const limit = 20;
    let endpoint, page, loading, reading;

    function el(tag, text, cls) {
        const item = document.createElement(tag);
        if (cls) item.className = cls;
        item.textContent = text;
        return item;
    }
    function message(text, retry) {
        const box = el('div', text, 'gt-empty');
        if (retry) {
            const button = el('button', '重试');
            button.onclick = retry;
            box.append(button);
        }
        panel.replaceChildren(box);
    }
    async function read(path, signal) {
        const response = await fetch(endpoint + path, {signal, cache: 'no-store'});
        if (response.status === 403) throw Error('当前账号无权查看请求日志。');
        if (!response.ok) throw Error('请求日志加载失败（HTTP ' + response.status + '）');
        const bean = await response.json();
        if (bean.code !== 1) throw Error(bean.message || '请求日志不可用');
        return bean.data;
    }
    function summary(row) {
        const line = el('div', '', 'gt-bar');
        line.append(el('b', row.method || '—'),
            el('span', row.statusCode || '未响应', Number(row.success) ? 'gt-ok' : 'gt-bad'),
            el('span', row.durationMs == null ? '—' : row.durationMs + ' ms'));
        return line;
    }
    function render(row) {
        const title = el('h3', row.url || '未记录 URL');
        panel.replaceChildren(summary(row), title);
        const caption = [row.nodeName || row.nodeId, row.nodeShape, '第 ' + row.attempt + ' 次请求',
            row.startedAt && new Date(row.startedAt).toLocaleString('zh-CN', {hour12: false})].filter(Boolean);
        panel.append(el('div', caption.join('  ·  '), 'gt-caption'));
        if (row.errorMessage) panel.append(el('p', row.errorMessage, 'gt-bad'));
        const raw = row.responseBody || '';
        const tabs = el('div', '', 'gt-tabs'), content = el('pre', '', 'gt-raw');
        content.tabIndex = 0;
        function tab(title, value) {
            const button = el('button', title);
            button.onclick = () => {
                for (const item of tabs.children) item.setAttribute('aria-pressed', String(item === button));
                content.textContent = value;
                content.scrollTop = 0;
            };
            tabs.append(button);
        }
        tab('响应正文', raw || '本次请求没有可显示的响应正文。');
        if (/^\s*[[{]/.test(raw)) {
            try { tab('格式化 JSON', JSON.stringify(JSON.parse(raw), null, 2)); }
            catch (_) { /* The redacted excerpt can be truncated mid-object. */ }
        }
        if (row.responseHeaders) tab('响应头', typeof row.responseHeaders === 'string'
            ? row.responseHeaders : JSON.stringify(row.responseHeaders, null, 2));
        tabs.firstChild.click();
        panel.append(tabs, content, el('p',
            (Number(row.bodyTruncated) ? '响应已截断。' : '') + '仅显示脱敏后的内容，页面脚本不会执行。',
            Number(row.bodyTruncated) ? 'gt-warning' : 'gt-hint'));
        panel.scrollTop = 0;
    }
    async function select(row, button) {
        reading?.abort();
        reading = new AbortController();
        const {signal} = reading;
        for (const item of list.children) item.setAttribute('aria-current', String(item === button));
        message('正在加载响应…');
        try {
            const detail = await read('/' + encodeURIComponent(row.id), signal);
            if (!signal.aborted) render(detail);
        } catch (e) {
            if (!signal.aborted) message(e.message, () => select(row, button));
        }
    }
    function cancel() {
        loading?.abort();
        reading?.abort();
    }
    async function load(number) {
        cancel();
        loading = new AbortController();
        const {signal} = loading;
        page = number;
        previous.disabled = next.disabled = true;
        nav.hidden = true;
        list.replaceChildren();
        find('header small').textContent = '已脱敏 · 按请求时间排列';
        message('正在加载请求日志…');
        try {
            const data = await read('?page=' + page + '&limit=' + limit, signal);
            if (signal.aborted) return;
            if (!data.rows.length && page > 1) return load(1);
            find('header small').textContent = '已记录 ' + data.total + ' 次请求 · 按时间排列';
            if (!data.rows.length) {
                return message('暂无请求日志。历史运行不会补录，新任务请在请求完成后刷新。');
            }
            for (const row of data.rows) {
                const button = el('button', '');
                button.append(summary(row), el('strong', (row.nodeName || row.nodeId) + ' · 第 ' + row.attempt + ' 次'),
                    el('small', row.url || '未记录 URL'));
                button.onclick = () => select(row, button);
                list.append(button);
            }
            nav.hidden = data.total <= limit;
            previous.disabled = page === 1;
            next.disabled = page * limit >= data.total;
            find('.gt-nav small').textContent = page + ' / ' + Math.ceil(data.total / limit);
            list.scrollTop = list.scrollLeft = 0;
            select(data.rows[0], list.firstChild);
        } catch (e) {
            if (!signal.aborted) message(e.message, () => load(number));
        }
    }
    previous.onclick = () => load(page - 1);
    next.onclick = () => load(page + 1);
    find('.gt-refresh').onclick = () => load(page);
    find('.gt-close').onclick = () => dialog.close();
    dialog.addEventListener('close', () => {
        if (dialog.open) return;
        cancel();
        list.replaceChildren();
        panel.replaceChildren();
    });
    document.addEventListener('click', event => {
        const id = event.target.closest('button[data-request-log]')?.dataset.requestLog;
        if (!id || !document.documentElement.classList.contains('gf-can-trace')) return;
        endpoint = '/crawler/executions/' + encodeURIComponent(id) + '/requests';
        dialog.showModal();
        load(1);
    });
})();

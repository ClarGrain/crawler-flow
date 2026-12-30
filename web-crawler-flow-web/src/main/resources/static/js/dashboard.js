(function () {
	'use strict';
	const el = id => document.getElementById(id);
	const set = (id, value) => { el(id).textContent = value == null ? '—' : value; };
	const number = value => value == null ? '—' : Number(value).toLocaleString('zh-CN');
	const percent = value => value == null ? '—' : Number((value * 100).toFixed(1)) + '%';
	const trigger = { SCHEDULED:'定时', MANUAL:'手动', REST:'接口调用', TEST:'编辑器测试', RESUME:'断点续跑' };
	const states = {
		SUCCESS:['成功', 'success'], FAILED:['失败', 'failed'],
		QUEUED:['排队中','warning'], PAUSED:['已暂停','warning'], CANCELLED:['已取消','muted'],
		RUNNING:['运行中', 'running'], PARTIALLY_SUCCEEDED:['部分成功', 'warning']
	};
	function duration(ms) {
		if (ms == null) return '—';
		if (ms < 1000) return ms + ' ms';
		if (ms < 60000) return (ms / 1000).toFixed(ms < 10000 ? 2 : 1) + ' s';
		return Math.floor(ms / 60000) + ' 分 ' + Math.floor(ms % 60000 / 1000) + ' 秒';
	}
	let inWorkspace = false;
	try {
		inWorkspace = window.parent !== window && !!window.parent.document.getElementById('gf-menu');
	} catch (e) {
		// 跨域嵌入时保留独立页面的普通链接。
	}
	document.addEventListener('click', function (event) {
		const link = event.target.closest('a[data-menu]');
		if (!inWorkspace || !link || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
		event.preventDefault();
		window.parent.postMessage({kind:'openMenu', page:link.getAttribute('href')}, location.origin);
	});

	function renderRecent(rows) {
		const body = el('gf-recent');
		body.replaceChildren();
		if (!rows.length) {
			const cell = body.insertRow().insertCell();
			cell.colSpan = 7;
			cell.className = 'gf-no-data';
			cell.textContent = '暂无运行记录。运行流程后，可在这里查看采集结果。';
			return;
		}
		rows.forEach(record => {
			const row = body.insertRow();
			const add = (value, className = '') => {
				const cell = row.insertCell();
				cell.className = className;
				cell.textContent = value;
				return cell;
			};
			add(record.flowName || '未命名流程', 'gf-cell-strong');
			const [label, style] = states[record.status] || ['未知', 'muted'];
			const badge = document.createElement('span');
			badge.className = 'gf-badge gf-badge-' + style;
			badge.textContent = label;
			add('').append(badge);
			const start = record.startTime || '';
			const stamp = add(start.slice(5) || '—', 'gf-stamp');
			stamp.title = start;
			add(duration(record.durationMs));
			add(trigger[record.triggerType] || record.triggerType || '—');
			const count = add(number(record.outputCount), 'gf-rows');
			const storage = {FAILED:'保存失败',QUARANTINED:'未通过验收',TRUNCATED:'部分保存',UNAVAILABLE:'无明细'}[record.storageStatus];
			if (storage) {
				const note = document.createElement('small');
				note.textContent = storage;
				count.append(note);
			}
			const action = add('');
			if (record.id) {
				const button = document.createElement('button');
				button.type = 'button';
				button.className = 'gf-result-link';
				button.dataset.resultId = record.id;
				button.textContent = '查看结果';
				action.append(button);
			}
		});
	}

	let trend = [];
	function renderChart() {
		const box = el('gf-trend');
		if (!box.clientWidth) return;
		if (!trend.length) {
			box.textContent = '近 7 天暂无趋势数据';
			return;
		}
		const width = box.clientWidth, height = 166, baseline = height - 28;
		const step = (width - 14) / trend.length;
		const max = Math.max(1, ...trend.map(t => t.total));
		const unit = (baseline - 22) / max;
		const bar = Math.min(24, step * .52);
		const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
		svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
		svg.setAttribute('role', 'img');
		svg.setAttribute('aria-label', '近七日执行次数，按成功、失败与其他状态分组');
		function shape(name, attrs, value, parent = svg) {
			const node = document.createElementNS(svg.namespaceURI, name);
			Object.entries(attrs).forEach(([k,v]) => node.setAttribute(k, v));
			if (value != null) node.textContent = value;
			parent.append(node);
			return node;
		}
		for (let i = 0; i < 5; i++) {
			const y = baseline - i * (baseline - 22) / 4;
			shape('line', {x1:0,x2:width,y1:y,y2:y,class:'gf-grid-line'});
		}
		trend.forEach((day, index) => {
			const x = 7 + step * (index + .5);
			const group = shape('g', {});
			const other = day.total - day.success - day.failed;
			shape('title', {}, day.date + ' 共 ' + day.total + ' 次，成功 ' + day.success + '，失败 ' + day.failed + '，其他 ' + other, group);
			let y = baseline;
			for (const [key, value] of [['success',day.success],['fail',day.failed],['other',other]]) {
				if (!value) continue;
				const h = value * unit;
				y -= h;
				shape('rect', {x:x - bar/2, y, width:bar, height:h, rx:2, class:'gf-bar-' + key}, null, group);
			}
			if (!day.total) shape('rect', {x:x-bar/2, y:y-2, width:bar,height:2,rx:1,class:'gf-bar-zero'}, null, group);
			else shape('text', {x,y:y-7,class:'gf-bar-value'}, day.total, group);
			const label = String(day.date).slice(5).replace('-', '/');
			if (step >= 33 || index % 2 === 0) shape('text', {x,y:height-7}, label, group);
		});
		box.replaceChildren(svg);
	}
	new ResizeObserver(renderChart).observe(el('gf-trend'));

	function render(s, stats) {
		const rows = s.recentExecutions || [];
		trend = s.last7Days || [];
		for (const key of ['total','success','failed']) {
			set('week-' + key, number(trend.reduce((sum,t) => sum + t[key], 0)));
		}
		el('gf-other-key').hidden = !trend.some(t => t.total > t.success + t.failed);
		set('gf-output-total', number(stats.outputTotal));
		set('gf-total', number(stats.total));
		set('gf-rate', percent(stats.successRate));
		set('gf-duration', duration(stats.avgDurationMs));
		set('gf-today', number(s.todayTotal));
		set('gf-today-rate', percent(s.todaySuccessRate));
		set('gf-flow-count', number(s.flowTotal) + ' 个 · ' + number(s.flowEnabled) + ' 个启用');
		set('gf-source-count', number(s.dataSourceTotal));
		const alerts = s.alerts && s.alerts.openCount;
		set('gf-alert-count', number(alerts));
		el('gf-alert-count').classList.toggle('gf-has-alert', alerts > 0);
		if (inWorkspace) window.parent.postMessage({kind:'alerts',count:alerts},location.origin);
		const rank = el('gf-top-failures');
		rank.replaceChildren();
		if (s.failureTopFlows && s.failureTopFlows.length) {
			const heading = document.createElement('h3');
			heading.textContent = '累计失败排行';
			rank.append(heading);
			for (const item of s.failureTopFlows) {
				const line = document.createElement('p');
				const value = document.createElement('span');
				value.textContent = number(item.failedCount) + ' 次';
				line.append(item.flowName || '未命名流程', value);
				rank.append(line);
			}
		}
		renderRecent(rows);
		renderChart();
		set('gf-updated', new Date().toLocaleString('zh-CN', {month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false}));
	}

	async function request(url) {
		const response = await fetch(url, {headers:{Accept:'application/json'}});
		if (response.status === 401) location.replace('/login.html');
		if (!response.ok) throw new Error('HTTP ' + response.status);
		const result = await response.json();
		if (result.code !== 1 || !result.data) throw new Error('无可用统计');
		return result.data;
	}

	let polling = false;
	let lastActive;
	async function updateLive() {
		if (polling || document.hidden || !document.body.clientWidth) return;
		polling = true;
		try {
			const info=await request('/crawler/workspace/overview');
			if (typeof info.active!=='number') return;
			el('live').hidden=false;
			set('live-tasks','运行中 '+(info.totalActive??info.active)+' · 排队 '+info.queued);
			set('live-saved','今日保存 '+number(info.savedToday)+' 行 · 近 1 分钟 '+number(info.savedMinute)+' 行');
			set('live-scheduler','定时调度 '+(info.schedulerEnabled?'已开启':'已关闭'));
			set('live-health','定时检查 '+(info.selectorEnabled?'已开启':'已关闭'));
			el('live-tasks').classList.toggle('active',(info.totalActive??info.active)>0);
			document.dispatchEvent(new CustomEvent('gf-activity',{detail:info.totalActive??info.active}));
			const slow=el('gf-slow');
			slow.replaceChildren();
			if(info.slow && info.slow.length){
				const title=document.createElement('h3');
				title.textContent='近 7 天平均耗时排行';
				slow.append(title);
				info.slow.forEach(row=>{
					const line=document.createElement('p'),value=document.createElement('span');
					value.textContent=duration(row.duration);
					line.append(row.name,value);
					slow.append(line);
				});
			}
			const state=info.active+'-'+info.queued+'-'+info.savedToday;
			if(lastActive && lastActive!==state && !el('gf-refresh').disabled)load();
			lastActive=state;
		} catch(e) { el('live').hidden=true; }
		finally { polling=false; }
	}
	setInterval(updateLive,15000);
	document.addEventListener('visibilitychange',updateLive);
	new IntersectionObserver(entries=>{if(entries[0].isIntersecting)updateLive();}).observe(el('live').parentElement);

	async function load() {
		const refresh = el('gf-refresh');
		refresh.disabled = true;
		const error = el('gf-stats-error');
		error.hidden = true;
		try {
			const [s, stats] = await Promise.all([request('/dashboard/stats'), request('/crawler/executions/stats?days=7').catch(() => null)]);
			if (s.alerts == null) s.alerts = await request('/alerts/summary').catch(() => null);
			render(s,stats || {});
			if (!stats) {
				error.textContent = '近 7 天汇总暂时无法加载，请刷新重试。';
				error.hidden = false;
			}
		} catch (e) {
			error.textContent = '仪表盘更新失败，请刷新重试。';
			error.hidden = false;
			set('gf-updated','更新失败');
			if (!el('gf-recent').querySelector('[data-result-id]')) el('gf-recent').replaceChildren();
		} finally { refresh.disabled = false; }
	}
	el('gf-refresh').onclick = ()=>{load();updateLive();};
	load();
})();

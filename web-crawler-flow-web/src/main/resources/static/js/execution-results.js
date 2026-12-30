/* 运行记录和仪表盘按指定执行查询。爬虫列表先定位最近一次执行，翻页时始终使用同一执行 ID。 */
(function () {
	'use strict';
	var base = '/crawler/executions';
	var statuses = {QUEUED:'排队中', CANCELLED:'已取消', PAUSED:'已暂停', SUCCESS:'成功', PARTIALLY_SUCCEEDED:'部分成功', FAILED:'失败', RUNNING:'运行中'};
	var dialog = document.createElement('dialog');
	dialog.className = 'gf-results';
	dialog.setAttribute('aria-labelledby', 'gf-results-title');
	dialog.innerHTML = '<header><div class="gr-heading"><span class="gr-symbol" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 10h18M9 10v10M15 10v10M3 15h18"/></svg></span><div><h2 id="gf-results-title">执行结果</h2><div class="gr-meta"></div></div></div>'
		+ '<button type="button" class="layui-btn layui-btn-sm layui-btn-primary" data-request-log="">请求日志</button>'
		+ '<button type="button" class="gr-close" aria-label="关闭" title="关闭（Esc）">✕</button></header>'
		+ '<div class="gr-toolbar" hidden><span class="gr-count"></span>'
		+ '<a class="layui-btn layui-btn-sm" download>下载 CSV</a>'
		+ '<a class="layui-btn layui-btn-sm" download>下载 JSONL</a></div>'
		+ '<div class="gr-body"></div>'
		+ '<footer hidden><span class="gr-range" aria-live="polite"></span>'
		+ '<button type="button" class="layui-btn layui-btn-sm gr-prev">上一页</button>'
		+ '<button type="button" class="layui-btn layui-btn-sm gr-next">下一页</button></footer>';
	document.body.appendChild(dialog);

	var body = dialog.querySelector('.gr-body');
	var meta = dialog.querySelector('.gr-meta');
	var trace = dialog.querySelector('[data-request-log]');
	var toolbar = dialog.querySelector('.gr-toolbar');
	var footer = dialog.querySelector('footer');
	var prev = dialog.querySelector('.gr-prev');
	var next = dialog.querySelector('.gr-next');
	var request, timer;

	function cancel() {
		clearTimeout(timer);
		if (request) request.abort();
	}
	dialog.querySelector('.gr-close').onclick = function () { dialog.close(); };
	dialog.addEventListener('close', function () {
		if (!dialog.open) cancel();
	});

	function message(text, action, label) {
		var box = document.createElement('div');
		box.className = 'gr-message';
		box.setAttribute('role', 'status');
		box.textContent = text;
		if (action) {
			var button = document.createElement('button');
			button.type = 'button';
			button.className = 'layui-btn layui-btn-sm';
			button.textContent = label || '重试';
			button.onclick = action;
			box.appendChild(button);
		}
		body.replaceChildren(box);
	}

	// 抓取到的字段名和字段值都只作为文本显示。
	function renderTable(rows, offset) {
		var keys = Array.from(new Set(rows.flatMap(function (row) { return Object.keys(row); })));
		var table = document.createElement('table');
		table.setAttribute('aria-label', '输出明细');
		var head = table.createTHead().insertRow();
		['序号'].concat(keys).forEach(function (name) {
			var th = document.createElement('th');
			th.scope = 'col';
			th.textContent = name;
			head.appendChild(th);
		});
		var tbody = table.createTBody();
		rows.forEach(function (row, index) {
			var tr = tbody.insertRow();
			tr.insertCell().textContent = offset + index + 1;
			keys.forEach(function (key) {
				var td = tr.insertCell();
				var value = Object.prototype.hasOwnProperty.call(row, key) ? row[key] : null;
				if (value == null || value === '') {
					td.className = 'gr-empty';
					td.textContent = '—';
					return;
				}
				var text = typeof value === 'object' ? JSON.stringify(value, null, 2) : String(value);
				if (text.length > 140) {
					var details = document.createElement('details');
					var summary = document.createElement('summary');
					summary.textContent = text.slice(0, 80) + '…';
					details.append(summary, document.createTextNode(text));
					td.appendChild(details);
				} else {
					td.textContent = text;
				}
			});
		});
		body.replaceChildren(table);
		body.scrollTop = body.scrollLeft = 0;
	}

	async function read(url, signal) {
		var response = await fetch(url, {signal:signal});
		if (response.status === 401) throw new Error('登录已失效，请刷新页面后重新登录。');
		if (!response.ok) throw new Error('加载失败（HTTP ' + response.status + '）');
		var result = await response.json();
		if (result.code != null && result.code !== 1) throw new Error(result.message || '加载失败');
		return result.code === 1 ? result.data : result;
	}

	// 预览仅通过登录态接口打开。转正式前不提供正式导出链接。
	async function showTrial(id, signal) {
		var rows = await read('/crawler/trials/' + encodeURIComponent(id) + '/preview', signal);
		if (signal.aborted) return;
		toolbar.hidden = footer.hidden = true;
		meta.textContent += '  ·  临时试跑，尚未进入数据中心';
		if (rows.length) renderTable(rows, 0);
		else message('试跑没有输出数据。');
		var action = document.createElement('div');
		action.className = 'gr-toolbar';
		var button = document.createElement('button');
		button.type = 'button';
		button.className = 'layui-btn layui-btn-sm gf-promote-trial';
		button.textContent = '转正式数据集';
		var note = document.createElement('span');
		note.setAttribute('role','status');
		action.append(button, note);
		body.prepend(action);
		button.onclick = async function () {
			if (button.disabled) return;
			button.disabled = true;
			note.textContent = '正在转正式…';
			try {
				var response = await fetch('/crawler/trials/promote?trialId=' + encodeURIComponent(id), {method:'POST'});
				var reply = await response.json();
				if (!response.ok || reply.code !== 1) throw Error(reply.message || '转正式失败');
				if (!signal.aborted) {
					button.remove();
					meta.textContent = meta.textContent.replace('临时试跑，尚未进入数据中心', '已转正式');
					note.textContent = '已转正式数据集，可在数据中心查看。';
				}
				document.dispatchEvent(new CustomEvent('gf-trial-promoted', {detail:id}));
			} catch (err) {
				button.disabled = false;
				note.textContent = err.message;
			}
		};
	}

    async function showLegacyTrial(id, signal, page) {
        var url='/crawler/trials/legacy/'+encodeURIComponent(id);
        var data=await read(url+'?page='+page,signal);
        if(signal.aborted)return;
        toolbar.hidden=footer.hidden=true;
        meta.textContent=meta.textContent.replace(/ · 存量试跑.*$/,'')+' · 存量试跑（未纳入正式数据）';
        if(data.rows.length) renderTable(data.rows,(page-1)*50); else message('本页没有数据');
        var controls=document.createElement('div');controls.className='gr-toolbar';
        var note=document.createElement('span');note.setAttribute('role','status');
        note.textContent='原始数据 '+data.savedRows+' 行 / 记录输出 '+data.expectedRows+' 行';
        controls.append(note);
        function addButton(label,fn,disabled){
            var button=document.createElement('button');button.type='button';button.className='layui-btn layui-btn-sm';
            button.textContent=label;button.onclick=fn;button.disabled=disabled;controls.append(button);
        }
        addButton('上一页',()=>showLegacyTrial(id,signal,page-1).catch(e=>note.textContent=e.message),page<=1);
        addButton('下一页',()=>showLegacyTrial(id,signal,page+1).catch(e=>note.textContent=e.message),page*50>=data.savedRows);
        addButton('管理员确认恢复',async()=>{
            if(!confirm('将核查的 '+data.savedRows+' 条原始结果恢复至正式数据？原行不会重写，恢复前会进行质量校验。'))return;
            try{
                var res=await fetch(url+'/restore',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({confirm:true,expectedRows:data.savedRows})});
                var reply=await res.json();if(!res.ok||reply.code!==1)throw Error(reply.message||'恢复失败');
                note.textContent='已恢复 '+data.savedRows+' 行，未重复写入。';
                document.dispatchEvent(new CustomEvent('gf-trial-promoted',{detail:id}));
            }catch(e){note.textContent=e.message;}
        },!data.eligible);
        body.prepend(controls);
    }

	function openResults(id, flowId) {
		cancel();
		var cursors = [null], limit = 20;
		var record;
		trace.dataset.requestLog = id || "";
		toolbar.hidden = footer.hidden = true;
		meta.textContent = flowId ? '最近一次运行' : '';
		dialog.showModal();

		async function load(page, retried) {
			cancel();
			request = new AbortController();
			var signal = request.signal;
			prev.disabled = next.disabled = true;
			message('正在加载结果…');
			try {
				if (!id) {
					var list = await read(base + '?page=1&limit=1&flowId=' + encodeURIComponent(flowId), signal);
					if (signal.aborted) return;
					record = list.content[0];
					if (!record) return message('该流程暂无运行记录。', function () { load(0); }, '刷新');
					id = record.id;
					trace.dataset.requestLog = id;
				} else if (!record || ['RUNNING','QUEUED','PAUSED'].includes(record.status)) {
					record = await read(base + '/' + encodeURIComponent(id), signal);
					if (signal.aborted) return;
				}
				meta.textContent = [record.flowName, record.startTime, statuses[record.status] || record.status].filter(Boolean).join('  ·  ');
				if (['RUNNING','QUEUED','PAUSED'].includes(record.status)) {
					message(record.status==='QUEUED'?'任务排队中，开始执行后会自动更新。':'任务运行中，完成后将自动显示结果。');
					timer = setTimeout(function () { load(0); }, 2500);
					return;
				}
                if (record.storageStatus === 'LEGACY_TRIAL') {
                    await showLegacyTrial(id, signal, 1);
                    return;
                }
				if (record.storageStatus === 'TEMP') {
					await showTrial(id, signal);
					return;
				}
				if (record.failureCategory === 'DATA_QUALITY' && !record.savedCount) {
					toolbar.hidden = footer.hidden = true;
					message(record.errorMessage || '输出未通过质量验收。');
					if (record.flowId) {
						var link = document.createElement('a');
						link.href = 'data-center.html?flowId=' + encodeURIComponent(record.flowId) + '#quality';
						link.textContent = '查看质量验收与隔离记录 →';
						link.className = 'layui-btn layui-btn-sm';
						body.append(link);
					}
					return;
				}
				var path = base + '/' + encodeURIComponent(id) + '/outputs';
				var query = new URLSearchParams({limit:limit});
				if (page) query.set('cursor', cursors[page]);
				var data = await read(path + '?' + query, signal);
				if (signal.aborted) return;
				var rows = data.rows;
				if (!rows.length) {
					toolbar.hidden = footer.hidden = true;
					// 查询快照按整秒截断。刚完成的行可能要到下一秒才能看到。
					if (record.outputCount > 0 && !retried) {
						timer = setTimeout(function () { load(0, true); }, 1600);
						return;
					}
					var text = record.outputCount > 0
						? '本次运行输出了 ' + record.outputCount + ' 行，但未保存明细或明细已被清理。'
						: '本次运行没有输出数据。';
					if (record.errorMessage) text += '\n' + record.errorMessage;
					message(text, function () { load(0, true); }, '刷新');
					return;
				}
				var offset = page * limit;
				renderTable(rows, offset);
				toolbar.hidden = footer.hidden = false;
				toolbar.querySelector('.gr-count').textContent = record.outputCount > data.total
					? '共输出 ' + record.outputCount + ' 行，已保存 ' + data.total + ' 行'
					: '共 ' + data.total + ' 行';
				toolbar.querySelector('a:first-of-type').href = path + '.csv';
				toolbar.querySelector('a:last-of-type').href = path + '.jsonl';
				footer.querySelector('.gr-range').textContent = '第 ' + (offset + 1) + '–' + (offset + rows.length) + ' 行';
				cursors[page + 1] = data.nextCursor;
				prev.disabled = page === 0;
				next.disabled = !data.nextCursor;
				prev.onclick = function () { load(page - 1); };
				next.onclick = function () { load(page + 1); };
			} catch (error) {
				if (signal.aborted) return;
				toolbar.hidden = footer.hidden = true;
				message(error.message, function () { load(page); });
			}
		}
		load(0);
	}

	window.gfOpenResult = function(id){ openResults(id); };
	document.addEventListener('click', function (event) {
		var button = event.target.closest('button[data-result-id],button[data-result-flow]');
		if (button) openResults(button.dataset.resultId, button.dataset.resultFlow);
	});

	// 支持从分享的运行记录链接直接定位执行，不依赖它是否还在列表第一页。
	if (location.pathname.endsWith('/history.html')) {
		function openLinkedResult() {
			var match = /^#execution=([a-f0-9]{32})$/i.exec(location.hash);
			if (match) openResults(match[1]);
		}
		dialog.addEventListener('close', function () {
			if (!dialog.open && location.hash.startsWith('#execution=')) {
				history.replaceState(null, '', location.pathname + location.search);
			}
		});
		window.addEventListener('hashchange', openLinkedResult);
		openLinkedResult();
	}
})();

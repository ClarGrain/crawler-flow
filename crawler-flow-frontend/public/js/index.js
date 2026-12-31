var $ = layui.$;
$(function () {
	'use strict';
	var tabs = $('.layui-tab[lay-filter="admin-tab"]');
	var menu = document.getElementById('gf-menu');
	var links = Array.from(menu.querySelectorAll('a[data-link]'));
	var toggle = document.getElementById('gf-side-toggle');
	var narrow = matchMedia('(max-width:860px)');
	var dialog = document.getElementById('gf-find');
	var query = dialog.querySelector('input');
	var results = dialog.querySelector('.gf-find-list');

	function setCollapsed(on) {
		document.body.classList.toggle('gf-side-collapsed', on);
		toggle.setAttribute('aria-expanded', narrow.matches ? on : !on);
		menu.inert = matchMedia('(max-width:520px)').matches && !on;
	}
	setCollapsed(false);
	toggle.onclick = function () { setCollapsed(!document.body.classList.contains('gf-side-collapsed')); };
	document.querySelector('.gf-scrim').onclick = function () { setCollapsed(false); };
	window.addEventListener('resize', function () {
		setCollapsed(document.body.classList.contains('gf-side-collapsed'));
	});

	function frameAt(index) {
		return tabs.find('.layui-tab-content > .layui-tab-item').eq(index).find('iframe')[0];
	}
	async function canLeave(frame, reason) {
		var child = frame && frame.contentWindow;
		return !child || !child.gfEditorCanLeave || await child.gfEditorCanLeave(reason, window.cfConfirm);
	}
	document.addEventListener('click', function (e) {
		var close = e.target.closest('.layui-tab-title .layui-tab-close');
		if (!close) return;
		var tab = close.parentElement;
		var frame = frameAt($(close).parent().index());
		if (!frame?.contentWindow?.gfEditorCanLeave) return;
		e.preventDefault();
		e.stopImmediatePropagation();
		void canLeave(frame).then(ok=>{if(ok&&tab.isConnected)layui.element.tabDelete('admin-tab',tab.getAttribute('lay-id'));});
	}, true);

	async function openTab(link) {
		if (!link || link.parentElement.hidden) return;
		var href = link.dataset.link;
		var tab = tabs.find('.layui-tab-title > li').filter(function () {
			return this.getAttribute('lay-id') === href;
		});
		if (tab.length) {
			var frame = frameAt(tab.index());
			// 切回同一页签时保留筛选和滚动位置；从子页面返回时先保护草稿。
			if (frame && frame.contentWindow.location.pathname.split('/').pop() !== href.split('?')[0]) {
				if (!await canLeave(frame)) return;
				frame.src = href;
			}
		} else {
			var frame = document.createElement('iframe');
			frame.src = href;
			frame.title = link.title;
			frame.allowFullscreen = true;
			frame.allow = 'fullscreen';
			frame.width = frame.height = '100%';
			layui.element.tabAdd('admin-tab', {title:link.title, content:frame.outerHTML, id:href});
		}
		layui.element.tabChange('admin-tab', href);
		if (narrow.matches) setCollapsed(false);
	}
	layui.element.init();
	layui.element.on('tab(admin-tab)', function () {
		var id = this.getAttribute('lay-id');
		links.forEach(function (link) {
			var active = link.dataset.link === id;
			link.parentElement.classList.toggle('layui-this', active);
			if (active) link.setAttribute('aria-current', 'page');
			else link.removeAttribute('aria-current');
		});
		this.scrollIntoView({block:'nearest', inline:'nearest'});
	});
	function showSearch() {
		if (dialog.open) return;
		query.value = '';
		find();
		dialog.showModal();
		query.focus();
	}
	function find() {
		var term = query.value.trim().toLowerCase();
		results.replaceChildren();
		links.filter(function (link) {
			return !link.parentElement.hidden && link.title.toLowerCase().includes(term);
		}).forEach(function (link) {
			var button = document.createElement('button');
			button.type = 'button';
			button.append(link.querySelector('svg').cloneNode(true), link.title);
			button.onclick = function () { dialog.close(); openTab(link); };
			results.appendChild(button);
		});
		if (!results.children.length) results.innerHTML = '<p>没有匹配的页面</p>';
	}
	query.oninput = find;
	query.onkeydown = function (e) {
		if (e.key !== 'Enter' || e.isComposing) return;
		e.preventDefault();
		var first = results.querySelector('button');
		if (first) first.click();
	};
	dialog.querySelector('button').onclick = function () { dialog.close(); };
	document.getElementById('gf-search-open').onclick = showSearch;
	document.getElementById('gf-alerts').onclick = function () { openTab(menu.querySelector('[data-link="alerts.html"]')); };
	function shortcuts(e) {
		if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k' && !e.defaultPrevented) {
			e.preventDefault();
			showSearch();
		}
		if (e.key === 'Escape' && narrow.matches) setCollapsed(false);
	}
	document.addEventListener('keydown', shortcuts);
	links.forEach(function (link) {
		link.onclick = function () { openTab(link); };
		link.onkeydown = function (e) {
			if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); link.click(); }
		};
	});
	// 只接受当前工作台中同源页面的导航请求，目标必须是现有菜单项。
	window.addEventListener('message', function (event) {
		if (event.origin !== location.origin || !event.data) return;
		if (!Array.from(document.querySelectorAll('.layui-tab-item iframe')).some(function (f) { return f.contentWindow === event.source; })) return;
		if (event.data.kind === 'openMenu') {
			openTab(links.find(function (link) { return link.dataset.link.split('?')[0] === event.data.page; }));
		} else if (event.data.kind === 'alerts') {
			document.getElementById('gf-alerts').classList.toggle('has-alert', event.data.count > 0);
		}
	});
	// iframe 内的快捷键在其自身的文档中处理。
	document.addEventListener('load', function (e) {
		var frame = e.target;
		if (frame.tagName === 'IFRAME' && frame.contentDocument) frame.contentDocument.addEventListener('keydown', shortcuts);
	}, true);
	fetch('/auth/me').then(function (r) {
		if (r.status === 401) location.replace('/login.html');
		return r.json();
	}).then(function (user) {
		var admin = user.role === 'admin' || user.authEnabled === false;
		menu.querySelectorAll('[data-admin]').forEach(function (item) { item.hidden = !admin; });
		if (dialog.open) find();
		var name = document.getElementById('gf-current-user');
		if (user.username) {
			var roles = {admin:'管理员',editor:'编辑者',operator:'运营人员',viewer:'只读用户'};
			name.textContent = user.username + ' · ' + (roles[user.role] || user.role);
			name.title = name.textContent;
			document.querySelector('.gf-avatar').textContent = user.username.slice(0, 1).toUpperCase();
		} else if (!user.authEnabled) {
			name.textContent = '鉴权已关闭';
			document.getElementById('gf-logout').hidden = true;
		}
	}).catch(function () { document.getElementById('gf-current-user').textContent = '用户信息不可用'; });
	document.getElementById('gf-logout').onclick = async function () {
		const frames = Array.from(document.querySelectorAll('.layui-tab-item iframe'));
		for (const frame of frames) if (!await canLeave(frame, 'logout')) return;
		fetch('/auth/logout', {method:'POST'}).then(function (r) {
			if (!r.ok && r.status !== 401) throw Error('登出失败');
			try {
				frames.forEach(frame => frame.contentWindow?.gfEditorSignedOut?.());
				Object.keys(sessionStorage).filter(key => /^gf-(editor-draft:|import-)/.test(key))
					.forEach(key => sessionStorage.removeItem(key));
			} finally { location.replace('/login.html'); }
		}).catch(function () { layui.layer.msg('退出失败，请重试'); });
	};
});

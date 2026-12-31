/* 星轨是采集流程的示意图。球面与轨迹按固定种子生成，不代表地理位置或真实流量。 */
(function () {
	'use strict';
	function mountOrbit(canvas, toggle) {
	if (!canvas) return;
	const ctx = canvas.getContext('2d', { alpha: true });
	if (!ctx) return;
	const W = 820, H = 440, X = W / 2, Y = H / 2, R = 152, tau = 2 * Math.PI;
	const pixelRatio = Math.min(devicePixelRatio || 1, 2);
	canvas.width = W * pixelRatio;
	canvas.height = H * pixelRatio;
	ctx.scale(pixelRatio, pixelRatio);

	const { sin, cos } = Math;
	let seed = 5729;
	function random() {
		seed = seed * 16807 % 2147483647;
		return seed / 2147483647;
	}
	const points = [], stars = [], meridians = [], routes = [], rings = [];
	const colors = ['#42e5ff', '#38aedc', '#acefff'];
	const coords = (lon, lat) => [sin(lon) * cos(lat), sin(lat), cos(lon) * cos(lat)];

	for (let i = 0; i < 165; i++) stars.push([random() * W, random() * H, .18 + random() * .88, random()]);
	// 随纬线周长调整点数，避免两极过密。
	for (let j = 0; j < 103; j++) {
		const lat = (j / 103 - .5) * Math.PI;
		const count = Math.round(198 * cos(lat));
		for (let i = 0; i < count; i++) {
			const [x, y, z] = coords(tau * (i + j * .5) / count, lat);
			const density = sin(x * 10 + z * 4) * cos(y * 9 + x * 2)
				+ .4 * cos(y * 15 - z * 6 + x * 3) + .27 * sin(z * 17 + x * 5) + .17 * sin(x * 37 + y * 21);
			const bright = density > .18;
			if (!bright && i % 2 && j % 2) continue;
			points.push([x, y, z, bright ? 1.15 + random() * .48 : .56 + random() * .19, bright ? 1 : .48]);
		}
	}
	for (let j = -4; j <= 4; j++) {
		meridians.push(Array.from({length:121}, (_, i) => coords(i * tau / 120, j * .314)));
	}
	for (let j = 0; j < 16; j++) {
		meridians.push(Array.from({length:59}, (_, i) => coords(j * tau / 16, (i / 58 - .5) * Math.PI)));
	}
	for (let i = 0; i < 24; i++) {
		const a = coords(random() * tau, (random() - .5) * 1.85);
		const b = coords(-.63, -.25), height = .13 + random() * .36;
		const path = Array.from({length:65}, (_, j) => {
			const t = j / 64;
			const pt = a.map((v, k) => v * (1 - t) + b[k] * t);
			const gain = (1 + sin(Math.PI * t) * height) / Math.hypot(...pt);
			return pt.map(v => v * gain);
		});
		routes.push([path, random(), .09 + random() * .16]);
	}
	[[310, 72, -.265], [274, 65, .30], [215, 105, -.5]].forEach(([rx, ry, angle]) => {
		rings.push(Array.from({length:281}, (_, i) => {
			const theta = tau * i / 280, dx = rx * cos(theta), dy = ry * sin(theta);
			return [X + cos(angle) * dx - sin(angle) * dy, Y + sin(angle) * dx + cos(angle) * dy, sin(theta)];
		}));
	});

	// 光晕在单位圆内绘制，重复使用渐变。
	const glows = new Map();
	function glow(x, y, radius, color, opacity) {
		if (!glows.has(color)) {
			const g = ctx.createRadialGradient(0, 0, 0, 0, 0, 1);
			g.addColorStop(0, color);
			g.addColorStop(.28, color + '72');
			g.addColorStop(1, color + '00');
			glows.set(color, g);
		}
		ctx.save();
		ctx.translate(x, y);
		ctx.scale(radius, radius);
		ctx.globalAlpha = opacity;
		ctx.fillStyle = glows.get(color);
		ctx.fillRect(-1, -1, 2, 2);
		ctx.restore();
	}
	const rim = ctx.createRadialGradient(X, Y, R * .32, X, Y, R * 1.09);
	[[0, '#10174500'], [.72, '#229fe412'], [.865, '#61eaff47'], [.9, '#3bd9f64f'], [.94, '#16c6ed30'], [1, '#2522ee00']]
		.forEach(([at, color]) => rim.addColorStop(at, color));

	function connect(path, width, color, alpha, back = false) {
		ctx.beginPath();
		let pen = false;
		for (const p of path) {
			const behind = p[2] < 0 && Math.hypot(p[0] - X, p[1] - Y) < R - 1;
			if (behind !== back) { pen = false; continue; }
			if (pen) ctx.lineTo(p[0], p[1]);
			else ctx.moveTo(p[0], p[1]);
			pen = true;
		}
		ctx.lineWidth = width;
		ctx.strokeStyle = color;
		ctx.globalAlpha = alpha;
		ctx.stroke();
	}

	// 轨迹仍为示意图，动态速度跟随当前工作空间执行中的任务数。
	let activity=0;
	function setActivity(value) { activity=Math.min(4,Math.max(0,Number(value)||0)); }
	let time = 0, mouseX = 0, mouseY = 0, tilt = 0, turn = 0;
	function draw() {
		const rotation = .41 + time * .052;
		tilt += (mouseY * .24 - tilt) * .08;
		turn += (mouseX * .32 - turn) * .08;
		const ca = cos(rotation + turn), sa = sin(rotation + turn);
		const cb = cos(-.14 + tilt), sb = sin(-.14 + tilt), cc = cos(-.18), sc = sin(-.18);
		function project(v) {
			const u = ca * v[0] + sa * v[2], z = ca * v[2] - sa * v[0];
			const p = cb * v[1] + sb * z, q = cb * z - sb * v[1];
			return [X + (u * cc - p * sc) * R, Y + (u * sc + p * cc) * R, q];
		}
		ctx.clearRect(0, 0, W, H);
		ctx.globalCompositeOperation = 'lighter';
		ctx.fillStyle = '#aee4ff';
		for (const [x, y, r, a] of stars) {
			ctx.globalAlpha = (.28 + .24 * sin(time * .8 + 6 * a)) * Math.min(1, x / 100, (W - x) / 100);
			ctx.fillRect(x, y, r * 1.4, r * 1.4);
		}
		glow(X, Y, R * 1.5, '#0a8899', .19);
		rings.forEach((ring, k) => {
			connect(ring, k === 0 ? 1 : .65, colors[k], k === 0 ? .56 : .3);
			connect(ring, .55, colors[k], .11, true);
			const index = Math.floor(((time * .076 + k * .36 + .4) % 1) * 280);
			const [x, y, z] = ring[index];
			if (z >= 0 || Math.hypot(x - X, y - Y) > R) {
				glow(x, y, 12, '#3dcfff', .99);
				glow(x, y, 3, '#dbffff', 1);
				connect(ring.slice(Math.max(0, index - 14), index + 1), 1.4, '#a8fffd', .91);
			}
		});
		for (const path of meridians) connect(path.map(project), .65, '#67ddef', .17);
		ctx.strokeStyle = '#60e6ff';
		ctx.lineWidth = 1;
		for (const radius of [R, R + 3]) {
			ctx.beginPath();
			ctx.arc(X, Y, radius, 0, tau);
			ctx.globalAlpha = radius === R ? .7 : .21;
			ctx.stroke();
		}
		ctx.globalAlpha = .88;
		ctx.fillStyle = rim;
		ctx.fillRect(X - R - 18, Y - R - 18, 2 * R + 36, 2 * R + 36);
		for (const point of points) {
			const [x, y, z] = project(point);
			if (z < -.28 && point[3] < 1) continue;
			const radius = point[3] * (z > 0 ? 1 : .62);
			ctx.globalAlpha = (z > 0 ? .45 + z * .4 : .115) * point[4];
			ctx.fillStyle = z > .38 ? '#5aeee8' : z > 0 ? '#57cfef' : '#4b97dd';
			ctx.fillRect(x - radius / 2, y - radius / 2, radius, radius);
		}
		for (const [path, phase, rate] of routes) {
			const line = path.map(project);
			connect(line, .9, '#80fff6', .29);
			const index = Math.floor(((time * rate + phase) % 1) * 64);
			const [x, y, z] = line[index];
			connect(line.slice(Math.max(0, index - 7), index + 1), 1.4, '#c1fff1', .83);
			if (z > 0) glow(x, y, 6, '#a2fff2', .85);
			if (line[0][2] > 0) {
				glow(line[0][0], line[0][1], 10, '#60fadd', .8);
				glow(line[0][0], line[0][1], 3, '#ffffff', .92);
			}
		}
		if (canvas.hasAttribute('data-labels')) {
			ctx.setLineDash([3, 4]);
			for (const [tx, ty] of [[142,115], [680,137], [133,351], [686,360]]) {
				const sign = tx < X ? -1 : 1;
				const edge = [X + sign * 130, Y + (ty > Y ? 55 : -55), 1];
				connect([[tx,ty,1], [tx-sign*51,ty,1], edge], .96, '#95d4ec', .59);
				glow(edge[0], edge[1], 9, '#3bf3fc', 1);
			}
			ctx.setLineDash([]);
		}
		ctx.globalCompositeOperation = 'source-over';
		ctx.globalAlpha = 1;
	}
	const reduced = matchMedia('(prefers-reduced-motion: reduce)');
	let paused = reduced.matches, visible = true, last = 0, animation, disposed = false;
	function frame(stamp) {
		if (disposed) return;
		if (stamp - last >= 1000 / 24) {
			time += last ? Math.min(.08, (stamp - last) / 1000) * (1+activity*.25) : 0;
			last = stamp;
			draw();
		}
		animation = requestAnimationFrame(frame);
	}
	function update() {
		if (disposed) return;
		cancelAnimationFrame(animation);
		last = 0;
		if (toggle) {
			toggle.textContent = paused ? '播放动效' : '暂停动效';
			toggle.classList.toggle('is-paused', paused);
			toggle.setAttribute('aria-pressed', String(!paused));
		}
		if (!paused && visible && !document.hidden) animation = requestAnimationFrame(frame);
	}
	const onToggle = () => { paused = !paused; update(); };
	const onReducedMotion = () => { paused = reduced.matches; update(); };
	if (toggle) {
		toggle.addEventListener('click', onToggle);
	}
	reduced.addEventListener('change', onReducedMotion);
	document.addEventListener('visibilitychange', update);
	const observer = new IntersectionObserver(entries => { visible = entries[0].isIntersecting; update(); });
	observer.observe(canvas);
	canvas.onpointermove = e => {
		const rect = canvas.getBoundingClientRect();
		mouseX = (e.clientX - rect.left) / rect.width - .5;
		mouseY = (e.clientY - rect.top) / rect.height - .5;
	};
	canvas.onpointerleave = () => { mouseX = mouseY = 0; };
	draw();
	update();
	return {setActivity, dispose() {
		disposed = true;
		cancelAnimationFrame(animation);
		observer.disconnect();
		document.removeEventListener('visibilitychange', update);
		reduced.removeEventListener('change', onReducedMotion);
		toggle?.removeEventListener('click', onToggle);
		canvas.onpointermove = null;
		canvas.onpointerleave = null;
	}};
	}
	window.crawlerOrbitMount = mountOrbit;
	// Standalone login and the historical test pages keep the same canvas implementation.
	const legacyCanvas = document.querySelector('[data-orbit]');
	if (legacyCanvas) {
		const orbit = mountOrbit(legacyCanvas, document.querySelector('[data-orbit-toggle]'));
		if (orbit) document.addEventListener('gf-activity', event => orbit.setActivity(event.detail));
	}
})();

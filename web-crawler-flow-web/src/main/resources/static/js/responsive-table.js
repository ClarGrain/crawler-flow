/* 复用表头作为窄屏字段标签，保留原表格和按钮的事件绑定。 */
(function () {
	function labelRows(wrapper) {
		var table = wrapper.querySelector('table.gf-table');
		if (!table || !table.rows.length) return;
		var header = table.rows[0];
		if (!header.querySelector('th')) return;
		var labels = Array.from(header.cells, function (cell) { return cell.textContent.trim(); });
		header.classList.add('gf-field-labels');
		for (var i = 1; i < table.rows.length; i++) {
			var cells = table.rows[i].cells;
			if (cells.length !== labels.length) continue;
			for (var j = 0; j < cells.length; j++) cells[j].dataset.label = labels[j];
		}
		table.classList.add('gf-stack-table');
	}

	document.querySelectorAll('.gf-table-wrap').forEach(function (wrapper) {
		labelRows(wrapper);
		new MutationObserver(function () { labelRows(wrapper); }).observe(wrapper, {childList:true, subtree:true});
	});
})();

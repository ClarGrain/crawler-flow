function JsonProperty(object){
	this.object = object || {};
}
JsonProperty.prototype.reset = function(object){
	return this.object = object;
}
JsonProperty.prototype.set = function(key,value){
	return this.object[key] = value;
}
JsonProperty.prototype.get = function(key){
	return this.object[key]
}
// 事件目标是否为文本输入控件（此时快捷键/空格平移应让给输入本身）
function gfIsTextInputTarget(target){
	if(!target) return false;
	var tag = target.tagName;
	if(tag == 'INPUT' || tag == 'TEXTAREA' || tag == 'SELECT' || target.isContentEditable) return true;
	var cls = target.className && target.className.baseVal !== undefined ? target.className.baseVal : target.className;
	return !!(cls && String(cls).indexOf('CodeMirror') > -1);
}
function CrawlerEditor(options){
	options = options || {};
	var emptyFunction = function(){}
	this.selectedCellListener = options.selectedCellListener || emptyFunction;
	if(mxClient.isBrowserSupported()){
		this.editor = new mxEditor();
  // mxGraph invokes validationAlert synchronously; its return value is ignored.
  mxUtils.alert = message => { void cfAlert(message); };
  this.editor.addAction('zoom', async ed => {
   const value=await cfPrompt('缩放比例（%）', 100*ed.graph.getView().scale);
   if(value===null)return;
   const zoom=Number(value)/100;
   if(Number.isFinite(zoom)&&zoom>0)ed.graph.getView().setScale(zoom);
  });
		this.editor.setGraphContainer(options.element);
		this.graph = this.editor.graph;
		this.graph.setConnectable(true);
		this.graph.setMultigraph(false);	//禁止重复连接
		this.graph.setAllowLoops(true);		//允许自己连自己
		this.graph.isHtmlLabel = function(cell){
			return !this.isSwimlane(cell);
		}
		mxConstants.MIN_HOTSPOT_SIZE = 16;
		mxGraphHandler.prototype.guidesEnabled = true
		//注册json编码器
		this.registerJsonCodec();
		//配置样式
		this.configureStylesheet();
		this.installOrbitDecorations();
		this.keyHandler = new mxKeyHandler(this.graph);
		this.shiftControlKeys = {};	// Ctrl+Shift+<key> 专用绑定（如 Ctrl+Shift+Z 重做）
		var self = this;
		this.keyHandler.getFunction = function(evt) {
			if (evt != null)
			{
				var ctrl = mxEvent.isControlDown(evt) || (mxClient.IS_MAC && evt.metaKey);
				if (ctrl && evt.shiftKey && self.shiftControlKeys[evt.keyCode]) {
					return self.shiftControlKeys[evt.keyCode];
				}
				return ctrl ? this.controlKeys[evt.keyCode] : this.normalKeys[evt.keyCode];
			}
			return null;
		}
		// 在属性面板输入框里打字时，Delete/Ctrl+Z 等应作用于文本而非画布
		this.keyHandler.isEventIgnored = function(evt) {
			return gfIsTextInputTarget(evt.target || evt.srcElement) || self.graph.isEditing();
		};
		this.bindKeyAction();
		this.initRubberbandAndPanning();
		// Esc 取消选择（mxKeyHandler 对 Esc 只发 ESCAPE 事件，这里接住清选）
		this.graph.addListener(mxEvent.ESCAPE, function(sender, evt){
			if (self._suppressEscapeClear) return;
			var e = evt.getProperty('event');
			if (e && gfIsTextInputTarget(e.target || e.srcElement)) return;
			self.graph.clearSelection();
		});
		var _this = this;
		//选择节点事件
		this.graph.getSelectionModel().addListener(mxEvent.CHANGE,function(sender,evt){
			_this.onSelectedCell(sender,evt);
		});
	}
}
CrawlerEditor.prototype.bindKeyAction = function(){
	var _this = this;
	this.keyHandler.bindKey(46,function(){	//按Delete
		_this.deleteSelectCells();
	});
	this.keyHandler.bindControlKey(90,function(){	//Ctrl+Z
		_this.execute('undo');
	})
	this.keyHandler.bindControlKey(89,function(){	//Ctrl+Y
		_this.execute('redo');
	})
	this.keyHandler.bindControlKey(88,function(){ // Ctrl+X
		_this.execute('cut');
	});
	this.keyHandler.bindControlKey(67, function(){	// Ctrl+C
		_this.execute('copy');
	});
	this.keyHandler.bindControlKey(86,function(){	// Ctrl+V
		_this.execute('paste');
	});
	/*keyHandler.bindControlKey(83,function(){	// Ctrl+S
		Save();
	});
	keyHandler.bindControlKey(81,function(){	// Ctrl+S
		$(".btn-test").click();
	});*/
	this.keyHandler.bindControlKey(65,function(){	// Ctrl+A
		_this.execute('selectAll');
	});
	this.shiftControlKeys[90] = function(){	// Ctrl+Shift+Z 重做
		_this.execute('redo');
	};
	this.keyHandler.bindControlKey(68,function(){	// Ctrl+D 复制节点（duplicate，偏移粘贴一份）
		_this.duplicateSelectedCells();
	});
}
CrawlerEditor.prototype.duplicateSelectedCells = function(){
	var selected = this.graph.getSelectionCells() || [];
	var selectedSet = {};
	for(var i = 0;i < selected.length;i++) selectedSet[selected[i].getId()] = true;
	var cells = [];
	for(var i = 0;i < selected.length;i++){
		var cell = selected[i];
		if(cell.isVertex()){
			if(cell.data && cell.data.get && cell.data.get('shape') == 'start') continue;	// 开始节点不可复制
			cells.push(cell);
		}else if(cell.isEdge()){
			// 只复制两端都在选区内的连线，避免悬空边
			var source = cell.getTerminal(true), target = cell.getTerminal(false);
			if(source && target && selectedSet[source.getId()] && selectedSet[target.getId()]) cells.push(cell);
		}
	}
	if(cells.length == 0) return;
	var clones = this.graph.importCells(cells, 24, 24, this.graph.getDefaultParent());
	// 深拷贝节点配置，避免副本与原件共享同一份 data
	for(var i = 0;i < clones.length;i++){
		if(clones[i].data && clones[i].data.object){
			clones[i].data = new JsonProperty(JSON.parse(JSON.stringify(clones[i].data.object)));
		}
	}
	this.graph.setSelectionCells(clones);
}
// 框选（mxRubberband）+ 平移：默认左键拖空白处框选，按住空格或中键拖拽平移；
// 关闭框选时左键拖空白处改为平移。拖节点/连线不受影响（框选仅在空白处启动）。
CrawlerEditor.prototype.initRubberbandAndPanning = function(){
	var _this = this;
	var graph = this.graph;
	this.rubberbandEnabled = true;
	this._spacePanning = false;
	this._middlePanning = false;
	this.rubberband = new mxRubberband(graph);
	var applyState = function(){
		_this.rubberband.setEnabled(_this.rubberbandEnabled && !_this._spacePanning && !_this._middlePanning);
		graph.panningHandler.useLeftButtonForPanning = !_this.rubberbandEnabled;
	};
	this._applyRubberbandState = applyState;
	applyState();
	var origTrigger = graph.panningHandler.isPanningTrigger;
	graph.panningHandler.isPanningTrigger = function(me){
		var e = me.getEvent();
		if(e && (e.button == 1 || (_this._spacePanning && mxEvent.isLeftMouseButton(e)))) return true;
		return origTrigger.call(graph.panningHandler, me);
	};
	var setHandlersEnabled = function(enabled){
		if(graph.graphHandler) graph.graphHandler.setEnabled(enabled);
		if(graph.connectionHandler) graph.connectionHandler.setEnabled(enabled);
	};
	document.addEventListener('keydown', function(e){
		if(e.keyCode != 32 || e.repeat || gfIsTextInputTarget(e.target)) return;
		_this._spacePanning = true;
		setHandlersEnabled(false);
		applyState();
		if(graph.container) graph.container.classList.add('gf-panning');
		e.preventDefault();	// 防止页面滚动
	});
	var endSpace = function(){
		if(!_this._spacePanning) return;
		_this._spacePanning = false;
		setHandlersEnabled(true);
		applyState();
		if(graph.container) graph.container.classList.remove('gf-panning');
	};
	document.addEventListener('keyup', function(e){ if(e.keyCode == 32) endSpace(); });
	window.addEventListener('blur', endSpace);
	if(graph.container){
		graph.container.addEventListener('mousedown', function(e){
			if(e.button != 1) return;
			_this._middlePanning = true;
			setHandlersEnabled(false);
			applyState();
			e.preventDefault();	// 防止中键自动滚动
		}, true);
	}
	document.addEventListener('mouseup', function(e){
		if(e.button != 1 || !_this._middlePanning) return;
		_this._middlePanning = false;
		if(!_this._spacePanning) setHandlersEnabled(true);
		applyState();
	});
}
CrawlerEditor.prototype.setRubberbandEnabled = function(enabled){
	this.rubberbandEnabled = !!enabled;
	if(this._applyRubberbandState) this._applyRubberbandState();
}
CrawlerEditor.prototype.isRubberbandEnabled = function(){
	return !!this.rubberbandEnabled;
}
CrawlerEditor.prototype.configureStylesheet = function(){
	var style = new Object();
	style = this.graph.getStylesheet().getDefaultEdgeStyle();
	//style[mxConstants.STYLE_EDGE] = mxEdgeStyle.OrthConnector;
	style[mxConstants.STYLE_STROKECOLOR] = '#51e5dc';
	style[mxConstants.STYLE_STROKEWIDTH] = '1.7';
	style[mxConstants.STYLE_FONTCOLOR] = '#94aebc';
	style[mxConstants.STYLE_LABEL_BACKGROUNDCOLOR] = '#0b1921';
	style[mxConstants.STYLE_ENDARROW] = mxConstants.ARROW_CLASSIC;
	style[mxConstants.STYLE_ENDSIZE] = 7;
	style[mxConstants.STYLE_ROUNDED] = '1';
	style = this.graph.getStylesheet().getDefaultVertexStyle();
	style[mxConstants.STYLE_STROKECOLOR] = '#28515a';
	style[mxConstants.STYLE_FONTSIZE] = 12;
	style[mxConstants.STYLE_FONTFAMILY] = '-apple-system,"PingFang SC","Microsoft YaHei",sans-serif';
	style[mxConstants.STYLE_FONTCOLOR] = '#c7dfe8';
	this.graph.alternateEdgeStyle = 'elbow=vertical';
}
// 视图与缩放手柄都从图读取边界。只返回旧图标的放大副本，不修改 XML 模型。
CrawlerEditor.prototype.installOrbitDecorations = function(){
	var graph = this.graph;
	var getCellGeometry = graph.getCellGeometry;
	graph.getCellGeometry = function(cell){
		var geo = getCellGeometry.call(this, cell);
		if(geo && cell.isVertex() && !geo.relative && geo.width === geo.height &&
				(geo.width === 24 || geo.width === 42)){
			geo = geo.clone();
			geo.x -= (64 - geo.width) / 2;
			geo.y -= (64 - geo.height) / 2;
			geo.width = geo.height = 64;
		}
		return geo;
	};
	var redraw = graph.cellRenderer.redraw;
	graph.cellRenderer.redraw = function(state){
		var result = redraw.apply(this,arguments);
		if(state && state.cell && state.shape && state.shape.node && state.shape.node.classList){
			state.shape.node.classList.toggle('gf-flow-edge',state.cell.isEdge());
			state.shape.node.classList.toggle('gf-flow-node',state.cell.isVertex());
		}
		return result;
	};
	mxConstants.VERTEX_SELECTION_COLOR = '#51e5dc';
	mxConstants.EDGE_SELECTION_COLOR = '#51e5dc';
	mxConstants.CONNECT_HANDLE_FILLCOLOR = '#51e5dc';
	mxConstants.HANDLE_FILLCOLOR = '#0b333a';
	mxConstants.HANDLE_STROKECOLOR = '#51e5dc';
};
CrawlerEditor.prototype.deleteSelectCells = function(){
	this._suppressEscapeClear = true;	// 此处 escape 仅为取消拖拽/编辑，不能清掉待删选区
	try{ this.graph.escape(); }finally{ this._suppressEscapeClear = false; }
	var selectCells = this.graph.getDeletableCells(this.graph.getSelectionCells());
	if (selectCells != null && selectCells.length > 0){
		var cells = [];
		for(var i =0,len = selectCells.length;i<len;i++){
			var cell = selectCells[i];
			if((!cell.isVertex())||(cell.data&&cell.data.get('shape') != 'start')){
				cells.push(cell);
			}
		}
		if(cells.length == 0){
			return;
		}
		var parents = (this.graph.selectParentAfterDelete) ? this.graph.model.getParents(cells) : null;
		this.graph.removeCells(cells, true);
		if (parents != null){
			var select = [];
			for (var i = 0; i < parents.length; i++){
				if (this.graph.model.contains(parents[i]) &&
					(this.graph.model.isVertex(parents[i]) ||
					this.graph.model.isEdge(parents[i]))){
					select.push(parents[i]);
				}
			}
			this.graph.setSelectionCells(select);
		}
	}
}
CrawlerEditor.prototype.addShape = function(shape,label,element,defaultAdd,dragTarget){
	var style = new Object();
	style[mxConstants.STYLE_SHAPE] = mxConstants.SHAPE_IMAGE;
	style[mxConstants.STYLE_VERTICAL_ALIGN] = mxConstants.ALIGN_TOP;
	style[mxConstants.STYLE_IMAGE_WIDTH] = 64;
	style[mxConstants.STYLE_IMAGE_HEIGHT] = 64;
	style[mxConstants.STYLE_IMAGE] = element.src;
	style[mxConstants.STYLE_PERIMETER] = mxPerimeter.RectanglePerimeter;
	style[mxConstants.STYLE_FONTCOLOR] = '#c7dfe8';
	style[mxConstants.STYLE_FONTSIZE] = 12;
	style[mxConstants.STYLE_FONTFAMILY] = '-apple-system,"PingFang SC","Microsoft YaHei",sans-serif';
	style[mxConstants.STYLE_VERTICAL_LABEL_POSITION] = mxConstants.ALIGN_BOTTOM;
	style[mxConstants.STYLE_VERTICAL_ALIGN] = mxConstants.ALIGN_TOP;
	style[mxConstants.STYLE_SPACING_TOP] = 6;
	this.graph.getStylesheet().putCellStyle(shape,style);
	var _this = this;
	var funct = function(graph, evt, cell, x, y){
		var parent = _this.graph.getDefaultParent();
		var model = _this.graph.getModel();
		model.beginUpdate();
		var cell;
		try{
			cell = _this.graph.insertVertex(parent, null, label, x, y, 64, 64,shape);
			cell.data = new JsonProperty();
			cell.data.set('shape',shape);
		}finally{
			model.endUpdate();
		}
		_this.graph.setSelectionCell(cell);
	}
	var dragElt = document.createElement('div');
	dragElt.style.border = 'dashed #51e5dc 1.5px';dragElt.style.borderRadius = '10px';dragElt.style.background = 'rgba(81,229,220,.08)';
	dragElt.style.width = '64px';
	dragElt.style.height = '64px';
	// 图标仅提供节点样式，拖动从左侧整行开始，包括文字和内边距。
	var ds = mxUtils.makeDraggable(dragTarget || element, this.graph, funct, dragElt, 0, 0, true, true);
	ds.setGuidesEnabled(true);
	if(defaultAdd){
		var parent = this.graph.getDefaultParent();
		var model = this.graph.getModel();
		model.beginUpdate();
		try{
			cell = this.graph.insertVertex(parent, null, label, 80, 80, 64, 64,shape);
			cell.data = new JsonProperty();
			cell.data.set('shape',shape);
		}finally{
			model.endUpdate();
		}
	}
}
CrawlerEditor.prototype.registerJsonCodec = function(){
	var codec = new mxObjectCodec(new JsonProperty());
	codec.encode = function(enc,obj){
		var node = enc.document.createElement('JsonProperty');
		mxUtils.setTextContent(node, JSON.stringify(obj.object));
		return node;
	}
	codec.decode = function(dec, node, into){
		return new JsonProperty(JSON.parse(mxUtils.getTextContent(node)));
	}
	mxCodecRegistry.register(codec);
}
CrawlerEditor.prototype.onSelectedCell = function(sender,evt){
	this.selectedCellListener(this.getSelectedCell());
}
CrawlerEditor.prototype.getModel = function(){
	return this.graph.getModel();
}
CrawlerEditor.prototype.execute = function(action){
	this.editor.execute(action);
}
CrawlerEditor.prototype.getSelectedCell = function(){
	var cell = this.graph.getSelectionCell() || this.graph.getModel().getRoot();
	cell.data = cell.data || new JsonProperty();
	return cell;
}
CrawlerEditor.prototype.getXML = function(){
	return mxUtils.getPrettyXml(new mxCodec(mxUtils.createXmlDocument()).encode(this.graph.getModel()));
}
CrawlerEditor.prototype.setXML = function(xml){
	var doc = mxUtils.parseXml(xml);
	var root = doc.documentElement;
	var dec = new mxCodec(root.ownerDocument);
	dec.decode(root,this.getModel());
}
CrawlerEditor.prototype.importFromUrl = function(url){
	var req = mxUtils.load(url);
	var root = req.getDocumentElement();
	var dec = new mxCodec(root.ownerDocument);
	dec.decode(root, this.getModel());
}

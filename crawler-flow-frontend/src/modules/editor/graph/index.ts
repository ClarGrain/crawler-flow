import {inspectFlowXml} from '../codec';
type Graph={zoomIn():void;zoomOut():void;fit():void};
type EditorWindow=Window & {
  editor?:{graph?:Graph;getXML():string};
  gfEditorCanLeave?:(reason?:string)=>boolean;
  gfEditorSignedOut?:()=>void;
  gfEditorWorkbench?:{isDirty():boolean};
};
/** The vendored mxGraph runtime owns all node types, codecs, listeners and undo history.
 * This adapter attaches to that real instance rather than reimplementing its model. */
export class MxGraphAdapter {
  private frame:HTMLIFrameElement|null;
  constructor(frame:HTMLIFrameElement){this.frame=frame;}
  dispose(){this.frame=null;}
  private window():EditorWindow|null{
    const w=this.frame?.contentWindow as EditorWindow|null|undefined;
    if(!w)return null;
    try{return w.location.origin===location.origin?w:null;}catch{return null;}
  }
  ready(){const w=this.window();return !!(w?.editor?.graph&&w.gfEditorCanLeave);}
  currentPage(){return this.window()?.location.pathname;}
  currentUrl(){const href=this.window()?.location.href;if(!href)return undefined;const url=new URL(href);return url.pathname+(url.searchParams.size?"?"+url.searchParams.toString():"")+url.hash;}
  getXml(){const editor=this.window()?.editor;if(!editor)throw new Error('流程编辑器尚未就绪');return editor.getXML();}
  inspect(){return inspectFlowXml(this.getXml());}
  zoomIn(){this.window()?.editor?.graph?.zoomIn();}
  zoomOut(){this.window()?.editor?.graph?.zoomOut();}
  fit(){this.window()?.editor?.graph?.fit();}
  canLeave(reason?:string){
    const w=this.window();
    if(w?.gfEditorCanLeave)return w.gfEditorCanLeave(reason);
    return !w?.editor || window.confirm('编辑器还在初始化，确定离开？');
  }
  signedOut(){this.window()?.gfEditorSignedOut?.();}
  dirty(){return this.window()?.gfEditorWorkbench?.isDirty()??false;}
}

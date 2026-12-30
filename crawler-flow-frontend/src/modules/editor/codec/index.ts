/** Read-only inspection of the existing mxGraph XML. The original is never regenerated. */
export interface FlowXml {
  original: string;
  vertices: number;
  edges: number;
  shapes: Record<string,number>;
}
export function inspectFlowXml(xml: string): FlowXml {
  if(typeof xml!=='string'||!xml.trim()) throw new Error('流程 XML 为空');
  if(/<!DOCTYPE|<!ENTITY/i.test(xml)) throw new Error('流程 XML 不允许 DTD 或实体');
  const doc=new DOMParser().parseFromString(xml,'application/xml');
  const model=doc.documentElement;
  if(doc.querySelector('parsererror')||model.tagName!=='mxGraphModel') throw new Error('无效的 mxGraphModel XML');
  const root=Array.from(model.children).find(n=>n.tagName==='root');
  if(!root) throw new Error('流程 XML 缺少 root');
  let vertices=0,edges=0;
  const shapes:Record<string,number>=Object.create(null);
  for(const cell of root.querySelectorAll('mxCell')){
    if(cell.getAttribute('edge')==='1') edges++;
    if(cell.getAttribute('vertex')!=='1')continue;
    vertices++;
    const data=Array.from(cell.children).find(n=>n.tagName==='JsonProperty'&&n.getAttribute('as')==='data');
    let name='';
    if(data) try {const value=JSON.parse(data.textContent||'{}');if(typeof value?.shape==='string')name=value.shape;} catch {/* preserve malformed or opaque metadata */}
    name ||= /(?:^|;)shape=([^;]+)/.exec(cell.getAttribute('style')||'')?.[1] || '未识别节点';
    shapes[name]=(shapes[name]||0)+1;
  }
  return {original:xml,vertices,edges,shapes};
}

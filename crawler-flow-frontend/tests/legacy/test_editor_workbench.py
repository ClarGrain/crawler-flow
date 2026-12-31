"""编辑器保存、离开保护、布局和选字段的隔离回归测试。"""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'

class WorkbenchTest(unittest.TestCase):
    def test_save_failure_retains_dirty_and_retry(self):
        with sync_playwright() as p:
            browser = p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page = browser.new_page(reduced_motion='reduce')
            calls = []
            def serve(route):
                path = urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                if path == '/crawler/editor/save':
                    calls.append(route.request.post_data_json)
                    return route.fulfill(status=500 if len(calls) == 1 else 200,
                                         json={'code':0,'message':'save unavailable'} if len(calls)==1 else {'code':1,'data':{'id':'saved-flow','revision':'saved','conflict':False}})
                asset = STATIC / path.lstrip('/')
                if asset.is_file(): return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*', serve)
            page.goto('http://127.0.0.1/editor.html', wait_until='networkidle')
            page.locator('[name=flowName]').fill('草稿测试')
            page.locator('.btn-save').click()
            expect(page.locator('#gf-editor-save-state')).to_contain_text('保存失败')
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            page.locator('.btn-save').click()
            expect(page.locator('#gf-editor-save-state')).to_have_text('已保存')
            self.assertFalse(page.evaluate('gfEditorWorkbench.isDirty()'))
            self.assertIn('id=saved-flow', page.url)
            self.assertEqual(len(calls), 2)
            browser.close()

    def test_save_double_click_and_draft_import(self):
        from urllib.parse import parse_qs
        with sync_playwright() as p:
            browser = p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page = browser.new_page(reduced_motion='reduce')
            calls=[]
            def serve(route):
                path=urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                if path=='/crawler/editor/save':
                    calls.append({k:[v] for k,v in route.request.post_data_json.items()})
                    return route.fulfill(json={'code':1,'data':{'id':'saved-flow','revision':'saved','conflict':False}})
                asset=STATIC / path.lstrip('/')
                if asset.is_file(): return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*',serve)
            page.add_init_script("""sessionStorage.setItem('gf-import-token',JSON.stringify({name:'AI 草稿',xml:'<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/><mxCell id="2" value="开始" style="start" vertex="1" parent="1"><JsonProperty as="data">{&quot;shape&quot;:&quot;start&quot;}</JsonProperty><mxGeometry x="70" y="80" width="64" height="64" as="geometry"/></mxCell></root></mxGraphModel>'}));""")
            page.goto('http://127.0.0.1/editor.html?draft=token',wait_until='networkidle')
            expect(page.locator('[name=flowName]')).to_have_value('AI 草稿')
            self.assertIsNone(page.evaluate("sessionStorage.getItem('gf-import-token')"))
            page.evaluate('Save();Save();Save()')
            expect(page.locator('#gf-editor-save-state')).to_have_text('已保存')
            self.assertEqual(len(calls),1)
            self.assertEqual(calls[0]['name'],['AI 草稿'])
            page.locator('[name=flowName]').fill('已修改草稿')
            page.wait_for_timeout(900)
            self.assertTrue(page.evaluate("Object.keys(sessionStorage).some(k=>k.startsWith('gf-editor-draft:'))"))
            page.evaluate("window.pendingLeave=gfEditorCanLeave();void 0")
            expect(page.locator('.cf-editor-dialog')).to_contain_text('流程尚未保存')
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            page.locator('.cf-editor-dialog').get_by_role('button',name='取消').click()
            self.assertFalse(page.evaluate('pendingLeave'))
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            self.assertFalse(page.evaluate("gfEditorCanLeave('logout', async text => text.includes('退出登录') && false)"))
            page.evaluate("window.pendingLeave=gfEditorCanLeave();void 0")
            page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
            self.assertTrue(page.evaluate('pendingLeave'))
            browser.close()

    def test_validation_layout_and_recommendation(self):
        with sync_playwright() as p:
            browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page=browser.new_page(reduced_motion='reduce')
            def serve(route):
                path=urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                asset=STATIC / path.lstrip('/')
                if asset.is_file():return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*',serve)
            page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
            page.locator('.btn-test').click()
            expect(page.get_by_text('运行前检查',exact=True)).to_be_visible()
            expect(page.get_by_text('请添加请求或处理节点',exact=True)).to_be_visible()
            page.locator('.layui-layer-close').click()
            page.evaluate("""() => {
                const g=editor.graph,start=g.getChildVertices(g.getDefaultParent())[0];
                g.connectionHandler.connect(start,null,new MouseEvent('mouseup'),null);
            }""")
            page.get_by_role('button',name='提取或定义变量',exact=True).click()
            expect(page.locator('.gf-flow-node')).to_have_count(2)
            expect(page.locator('.gf-flow-edge')).to_have_count(1)
            page.get_by_role('button',name='自动布局',exact=True).click()
            self.assertTrue(page.evaluate("editor.graph.getChildVertices(editor.graph.getDefaultParent()).every(c=>editor.getModel().getGeometry(c).x>=70)"))
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            browser.close()

    def test_url_sample_xpath_list_and_minimap(self):
        with sync_playwright() as p:
            browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page=browser.new_page(viewport={'width':1244,'height':900},reduced_motion='reduce')
            calls=[]
            errors=[]
            page.on('pageerror',lambda e:errors.append(str(e)))
            def serve(route):
                path=urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                if path=='/crawler/selector/test':
                    calls.append(route.request.post_data_json)
                    return route.fulfill(json={'code':1,'data':{'status':200,'highlightHtml':'<div class="gf-hl"><ul><li class="book"><b>甲</b></li><li class="book"><b>乙</b></li></ul></div>'}})
                asset=STATIC/path.lstrip('/')
                if asset.is_file():return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*',serve)
            page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
            page.get_by_role('button',name='缩略图',exact=True).click()
            expect(page.locator('#ew-minimap')).to_be_visible()
            self.assertLessEqual(page.locator('.toolbar-container').bounding_box()['width'],1244)
            page.get_by_role('button',name='可视化选字段',exact=True).click()
            self.assertEqual(calls,[])
            page.locator('#ew-source-url').fill('https://example.com/')
            page.locator('#ew-load-url').click()
            expect(page.locator('#ew-pick-note')).to_contain_text('静态样本')
            self.assertEqual(len(calls),1)
            self.assertEqual(set(calls[0]),{'url','selector','type','limit'})
            page.locator('#ew-detect-list').click()
            expect(page.locator('#ew-list-choices')).to_contain_text('li.book')
            page.locator('#ew-selector-kind').select_option('xpath')
            page.locator('#ew-selector').fill('//li/b/text()')
            page.locator('#ew-field').fill('标题')
            page.locator('#ew-add-field').click()
            expect(page.locator('#ew-fields')).to_contain_text('甲')
            page.locator('#ew-create').click()
            expect(page.locator('.gf-flow-node')).to_have_count(4)
            self.assertIn('extract.xpaths',page.evaluate('editor.getXML()'))
            self.assertEqual(errors,[])
            browser.close()

    def test_visual_version_diff_and_restore_draft(self):
        with sync_playwright() as p:
            browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page=browser.new_page(reduced_motion='reduce')
            def xml(value):
                return '<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/><mxCell id="2" value="'+value+'" style="request" vertex="1" parent="1"><JsonProperty as="data">{&quot;shape&quot;:&quot;request&quot;,&quot;url&quot;:&quot;https://example.com/&quot;}</JsonProperty><mxGeometry x="100" y="80" width="64" height="64" as="geometry"/></mxCell></root></mxGraphModel>'
            def serve(route):
                path=urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                if path=='/crawler/versions':return route.fulfill(json=[dict(versionNo=1,name='旧流程',xmlLength=10)])
                if path=='/crawler/version/diff':return route.fulfill(json=dict(nodesFrom=1,nodesTo=1,edgesFrom=0,edgesTo=0))
                if path=='/crawler/version':return route.fulfill(json=dict(xml=xml('旧名称'),name='旧流程'))
                if path=='/crawler/xml':return route.fulfill(body=xml('新名称'))
                asset=STATIC/path.lstrip('/')
                if asset.is_file():return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*',serve)
            page.goto('http://127.0.0.1/versions.html?id=flow-a',wait_until='networkidle')
            page.get_by_text('与当前对比',exact=True).click()
            expect(page.locator('#ew-node-diff')).to_contain_text('旧名称')
            expect(page.locator('#ew-node-diff')).to_contain_text('新名称')
            self.assertEqual(page.locator('.ew-version-node[data-change=modified]').count(),2)
            page.get_by_role('button',name='在编辑器中恢复此节点配置').click()
            page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
            page.wait_for_url('**/editor.html?*')
            # Both the current graph and the restored graph have one node.
            # Wait for authenticated draft initialization, not the initial graph count.
            page.wait_for_function("window.gfEditorWorkbench && !document.querySelector('.main-container').hasAttribute('aria-busy')")
            expect(page.locator('.gf-flow-node')).to_have_count(1)
            restored_xml = page.evaluate('editor.getXML()')
            self.assertIn('旧名称', restored_xml)
            self.assertNotIn('新名称', restored_xml)
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            self.assertFalse(page.evaluate("Object.keys(sessionStorage).some(k=>k.startsWith('gf-import-'))"))
            browser.close()

    def test_visual_extract_is_local_and_safe(self):
        with sync_playwright() as p:
            browser = p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page = browser.new_page(viewport={'width':1440,'height':960}, reduced_motion='reduce')
            requests=[]
            def serve(route):
                path = urlsplit(route.request.url).path
                if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
                asset=STATIC / path.lstrip('/')
                if asset.is_file(): return route.fulfill(path=asset)
                if path.startswith('/crawler/') or path == '/auth/me': return route.fulfill(json=[])
                requests.append(route.request.url)
                return route.abort()
            page.route('**/*', serve)
            page.goto('http://127.0.0.1/editor.html', wait_until='networkidle')
            page.get_by_role('button',name='可视化选字段',exact=True).click()
            html='<script>fetch("https://attacker.invalid")</script><ul><li class="book"><b>A</b></li><li class="book"><b>B</b></li></ul>'
            page.locator('#ew-html').fill(html)
            page.locator('#ew-source-url').fill('https://example.com/')
            page.locator('#ew-preview').click()
            preview=page.frame_locator('#ew-frame')
            preview.get_by_text('A', exact=True).click()
            expect(page.locator('#ew-selector')).not_to_have_value('')
            page.locator('#ew-selector').fill('li.book b')
            page.locator('#ew-field').fill('书名')
            page.locator('#ew-add-field').click()
            expect(page.locator('#ew-fields')).to_contain_text('A')
            page.locator('#ew-create').click()
            expect(page.locator('.gf-flow-node')).to_have_count(4)
            xml=page.evaluate('editor.getXML()')
            self.assertIn('extract.selectors',xml)
            self.assertIn('书名',xml)
            self.assertEqual(requests,[])
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            browser.close()

if __name__=='__main__': unittest.main()

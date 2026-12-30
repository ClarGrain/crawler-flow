"""星轨编辑器的历史 XML、显示尺寸、拖拽缩放与撤销。"""
import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from xml.etree import ElementTree

from playwright.sync_api import expect, sync_playwright


class OrbitEditorTest(unittest.TestCase):
    def test_drag_from_palette_and_save_new_flow(self):
        static = Path(__file__).resolve().parents[2] / 'public'
        saves = []

        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/auth/me':return route.fulfill(json={'role':'editor','username':'mock-user','tenantId':'default'})
            if path == '/crawler/editor/save':
                saves.append({k:[v] for k,v in route.request.post_data_json.items()})
                return route.fulfill(json={'code':1,'data':{'id':'new-flow','revision':'saved','conflict':False}})
            if path == '/crawler/shapes':
                return route.fulfill(json=[dict(name='jsonApi', title='JSON API', image='resources/orbit.svg')])
            asset = static / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json=[])

        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(viewport={'width': 1440, 'height': 960}, reduced_motion='reduce')
                page.route('**/*', serve)
                page.goto('http://127.0.0.1/editor.html', wait_until='networkidle')
                page.locator('input[name="flowName"]').fill('图书目录采集')
                nodes = page.locator('.gf-flow-node')
                expect(nodes).to_have_count(1)
                canvas = page.locator('.editor-container').bounding_box()
                # 使用实际命中测试，覆盖图标、文字和行内空白，不能直接调用 insertVertex。
                for i, (name, part) in enumerate([('request', 'img'), ('variable', 'span'), ('jsonApi', '')]):
                    item = page.locator('.gf-node-item[data-name="' + name + '"]')
                    box = (item.locator(part) if part else item).bounding_box()
                    page.mouse.move(box['x'] + (box['width'] / 2 if part else 5), box['y'] + box['height'] / 2)
                    page.mouse.down()
                    page.mouse.move(canvas['x'] + 230 + i * 150, canvas['y'] + 190, steps=10)
                    page.mouse.up()
                    expect(nodes).to_have_count(i + 2)
                    expect(page.locator('#gf-canvas-guide')).to_be_hidden()
                    expect(page.locator('.properties-container input[name="value"]')).to_have_value(
                        item.get_attribute('data-title'))
                with page.expect_response('**/crawler/editor/save'):
                    page.locator('.btn-save').click()
                self.assertEqual(saves[0]['name'], ['图书目录采集'])
                xml = ElementTree.fromstring(saves[0]['xml'][0])
                vertices = xml.findall(".//mxCell[@vertex='1']")
                self.assertEqual([v.get('style') for v in vertices], ['start', 'request', 'variable', 'jsonApi'])
                for i, vertex in enumerate(vertices[1:]):
                    geo = vertex.find('mxGeometry')
                    self.assertAlmostEqual(float(geo.get('x')), 230 + i * 150, delta=10)
                    self.assertAlmostEqual(float(geo.get('y')), 190, delta=10)
            finally:
                browser.close()

    def test_legacy_node_resize_and_undo(self):
        static = Path(__file__).resolve().parents[2] / 'public'
        xml = """<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/>
            <mxCell id="2" value="开始" style="start" parent="1" vertex="1">
              <mxGeometry x="180" y="160" width="24" height="24" as="geometry"/>
              <JsonProperty as="data">{"shape":"start"}</JsonProperty>
            </mxCell></root></mxGraphModel>"""

        def serve(route):
            asset = static / urlsplit(route.request.url).path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json=[])

        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(viewport={'width': 1440, 'height': 960}, reduced_motion='reduce')
                page.route('**/*', serve)
                page.goto('http://127.0.0.1/editor.html', wait_until='networkidle')
                page.evaluate("""xml => {
                    editor.setXML(xml);
                    editor.graph.setGridEnabled(false);
                    editor.graph.setSelectionCell(editor.getModel().getCell('2'));
                }""", xml)
                expect(page.locator('.gf-flow-node')).to_have_count(1)

                def geometry():
                    saved = ElementTree.fromstring(page.evaluate('editor.getXML()'))
                    node = saved.find(".//mxCell[@id='2']/mxGeometry")
                    return tuple(float(node.get(key)) for key in ('x', 'y', 'width', 'height'))

                self.assertEqual(geometry(), (180, 160, 24, 24))
                handle = page.evaluate("""() => {
                    const g = editor.graph;
                    const cell = editor.getModel().getCell('2');
                    const h = g.selectionCellsHandler.getHandler(cell);
                    const rect = h.sizers[4].node.getBoundingClientRect();
                    return [rect.x + rect.width/2, rect.y + rect.height/2, g.view.getState(cell).width];
                }""")
                x, y, width = handle
                self.assertEqual(width, 64)
                page.mouse.move(x, y)
                page.mouse.down()
                page.mouse.move(x + 10, y, steps=3)
                page.mouse.up()
                self.assertEqual(geometry(), (160, 140, 74, 64))
                page.evaluate("editor.execute('undo')")
                self.assertEqual(geometry(), (180, 160, 24, 24))
            finally:
                browser.close()


if __name__ == '__main__':
    unittest.main()

"""Container extraction preserves row alignment and sampled source settings."""
import json
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from xml.etree import ElementTree
from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'
HTML = ('<article class="item"><h2>A</h2><a href="/a">link</a></article>'
        '<article class="item"><h2>B</h2></article>'
        '<article class="item"><h2>C</h2><a href="/c">link</a></article>')


class RowExtractTest(unittest.TestCase):
    def setUp(self):
        pw = sync_playwright().start()
        self.addCleanup(pw.stop)
        browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        page = self.page = browser.new_page(viewport={'width': 1440, 'height': 1000})
        page.set_default_timeout(15000)
        page.on('dialog', lambda d: d.accept())
        self.errors = []
        page.on('pageerror', lambda e: self.errors.append(str(e)))

        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/auth/me':
                return route.fulfill(json={'role': 'editor', 'username': 'user'})
            asset = STATIC / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json=[])

        page.route('**/*', serve)
        page.goto('http://127.0.0.1/editor.html', wait_until='networkidle', timeout=60000)
        page.get_by_role('button', name='可视化选字段', exact=True).click()
        page.locator('#ew-source-url').fill('https://example.com/list')
        page.locator('#ew-html').fill(HTML)
        page.locator('#ew-preview').click()
        page.locator('#ew-row-selector').fill('article.item')

    def add_field(self, name, selector, attr=None):
        page = self.page
        page.locator('#ew-field').fill(name)
        page.locator('#ew-selector').fill(selector)
        page.locator('#ew-type').select_option('attr' if attr else 'text')
        if attr:
            page.locator('#ew-attr').fill(attr)
        page.locator('#ew-add-field').click()

    def generate(self):
        self.page.locator('#ew-create').click()
        expect(self.page.locator('#ew-picker')).not_to_be_visible()
        tree = ElementTree.fromstring(self.page.evaluate('editor.getXML()'))
        self.assertEqual(self.errors, [])
        return [json.loads(p.text) for p in tree.findall(".//mxCell[@vertex='1']/JsonProperty")]

    def test_relative_click_missing_field_and_generated_output(self):
        page = self.page
        page.frame_locator('#ew-frame').get_by_text('B', exact=True).click()
        expect(page.locator('#ew-selector')).to_have_value('h2')
        self.add_field('标题', 'h2')
        self.add_field('链接', 'a', 'href')
        expect(page.locator('#ew-fields')).to_contain_text('/a /  / /c')
        page.locator('#ew-row-limit').fill('2')
        nodes = self.generate()
        row, = [n for n in nodes if n['shape'] == 'rowExtract']
        self.assertEqual((row['row-selector'], row['row-source'], row['row-limit']),
                         ('article.item', '${resp.html}', '2'))
        self.assertEqual([f['selector'] for f in json.loads(row['row-fields'])], ['h2', 'a'])
        output, = [n for n in nodes if n['shape'] == 'output']
        self.assertEqual(output['loopCount'], '${list.length('+row['row-target']+')}')
        self.assertEqual(output['output-value'],
                         ["${"+row['row-target']+"[i]['"+f+"']}" for f in ['标题', '链接']])

    def test_dynamic_sample_preserves_empty_wait_and_avoids_http_reuse(self):
        page = self.page
        page.evaluate("""() => {
          const g=editor.graph, p=new JsonProperty();p.set('shape','request');p.set('url','https://example.com/old');
          const c=g.insertVertex(g.getDefaultParent(),null,'旧请求',200,80,64,64,'request');c.data=p;g.setSelectionCell(c);
          window.gfPickerSource=()=>({dynamic:true,url:'https://example.com/list',waitFor:''});
        }""")
        self.add_field('标题', 'h2')
        nodes = self.generate()
        render, = [n for n in nodes if n['shape'] == 'render']
        self.assertEqual(render['render-wait-selector'], '')
        self.assertEqual(render['render-driver'], 'playwright')
        self.assertEqual(len([n for n in nodes if n['shape'] == 'request']), 1)

    def test_static_sample_uses_new_http_source_after_render(self):
        self.page.evaluate("""() => {
          const g=editor.graph, p=new JsonProperty({'shape':'render','render-url':'https://example.com/list'});
          const c=g.insertVertex(g.getDefaultParent(),null,'动态节点',200,80,64,64,'render');c.data=p;g.setSelectionCell(c);
          window.gfPickerSource=()=>({mode:'static',dynamic:false,url:'https://example.com/list'});
        }""")
        self.add_field('标题', 'h2')
        request, = [n for n in self.generate() if n['shape'] == 'request']
        self.assertEqual(request['url'], 'https://example.com/list')

    def test_matching_render_source_is_reused(self):
        self.page.evaluate("""() => {
          const g=editor.graph, p=new JsonProperty({'shape':'render','render-url':'https://example.com/list',
            'render-driver':'playwright','render-require-js':'1','render-wait-selector':'.ready'});
          const c=g.insertVertex(g.getDefaultParent(),null,'动态节点',200,80,64,64,'render');c.data=p;g.setSelectionCell(c);
          window.gfPickerSource=()=>({dynamic:true,url:'https://example.com/list',waitFor:'.ready'});
        }""")
        self.add_field('标题', 'h2')
        nodes = self.generate()
        self.assertEqual(len([n for n in nodes if n['shape'] == 'render']), 1)
        self.assertNotIn('request', [n['shape'] for n in nodes])

    def test_changed_container_rejected_and_new_sample_resets_fields(self):
        page = self.page
        self.add_field('标题', 'h2')
        page.locator('#ew-row-selector').fill('body')
        page.locator('#ew-create').click()
        expect(page.locator('#ew-picker')).to_be_visible()
        expect(page.get_by_text('行容器已更改，请重新添加字段并预览', exact=True)).to_be_visible()
        page.evaluate('gfResetPickerFields()')
        expect(page.locator('#ew-row-selector')).to_have_value('')
        expect(page.locator('#ew-fields')).to_be_empty()

    def test_independent_field_mode_is_preserved(self):
        self.page.locator('#ew-row-selector').fill('')
        self.add_field('标题', 'h2')
        self.page.locator('#ew-row-limit').fill('2')
        nodes = self.generate()
        shapes = [n['shape'] for n in nodes]
        variable, = [n for n in nodes if n['shape'] == 'variable']
        expression = variable['variable-value'][-1]
        self.assertIn('list.rows(', expression)
        self.assertTrue(expression.endswith(',2)}'))
        self.assertIn('variable', shapes)
        self.assertNotIn('rowExtract', shapes)

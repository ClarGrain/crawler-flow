"""The user-visible editor dialogs are themed DOM dialogs; denial never mutates."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect

STATIC=Path(__file__).resolve().parents[2]/'public'
class EditorDialogsTest(unittest.TestCase):
    def test_keyboard_safe_default_text_and_no_native_dialog(self):
        with sync_playwright() as p:
            browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'),channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            page=browser.new_page(viewport={'width':390,'height':844})
            native=[]
            page.on('dialog',lambda d:(native.append(d.type),d.dismiss()))
            def serve(route):
                path=urlsplit(route.request.url).path
                if path=='/auth/me':return route.fulfill(json={'role':'editor','username':'user'})
                asset=STATIC/path.lstrip('/')
                if asset.is_file():return route.fulfill(path=asset)
                return route.fulfill(json=[])
            page.route('**/*',serve)
            page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
            page.evaluate("window.pendingConfirm=cfConfirm('<img src=x onerror=alert(1)>');void 0")
            modal=page.locator('.cf-editor-dialog')
            expect(modal).to_be_visible()
            expect(modal).to_contain_text('<img src=x onerror=alert(1)>')
            expect(modal.locator('img')).to_have_count(0)
            expect(modal.get_by_role('button',name='取消')).to_be_focused()
            self.assertFalse(page.evaluate("cfConfirm('second action')"))
            box=modal.bounding_box()
            self.assertGreaterEqual(box['x'],0)
            self.assertLessEqual(box['x']+box['width'],390)
            page.keyboard.press('Escape')
            self.assertFalse(page.evaluate("pendingConfirm"))
            page.evaluate("window.pendingPrompt=cfPrompt('填写名称','当前名称');void 0")
            expect(modal.get_by_role('textbox')).to_have_value('当前名称')
            modal.get_by_role('textbox').fill('新名称')
            modal.get_by_role('textbox').press('Enter')
            self.assertEqual(page.evaluate('pendingPrompt'),'新名称')
            page.evaluate("window.pendingPrompt=cfPrompt('取消输入','不应保存');void 0")
            modal.get_by_role('button',name='取消').click()
            self.assertIsNone(page.evaluate('pendingPrompt'))
            page.evaluate("mxUtils.alert('图结构校验失败');void 0")
            expect(modal).to_contain_text('图结构校验失败')
            modal.get_by_role('button',name='知道了').click()
            expect(modal).to_have_count(0)
            # This is the actual canvas response viewer's JSON tree path action.
            page.evaluate("onCanvasViewerClick({text:JSON.stringify({demoField:'value'})},'离线演示');void 0")
            page.locator('.message-content .jsontree_label').filter(has_text='demoField').click(modifiers=['Shift'])
            expect(modal).to_contain_text('demoField')
            modal.get_by_role('button',name='知道了').click()
            expect(modal).to_have_count(0)
            self.assertEqual(native,[])
            # Browser-level close/refresh must retain the actual beforeunload guard.
            # A cancelable synthetic dispatch checks the guard without dismissing an OS dialog.
            page.evaluate("editor.graph.getModel().getRoot().data.set('flowName','未保存的关闭测试');gfEditorWorkbench.markChanged();")
            self.assertTrue(page.evaluate('gfEditorWorkbench.isDirty()'))
            self.assertFalse(page.evaluate("dispatchEvent(new Event('beforeunload',{cancelable:true}))"))
            self.assertTrue(page.evaluate("Object.keys(sessionStorage).some(k=>k.startsWith('gf-editor-draft:')&&sessionStorage[k].includes('未保存的关闭测试'))"))
            # Simulate the confirmed-success host sign-out ordering. Even an unload must not revive cleared drafts.
            page.evaluate("gfEditorSignedOut();Object.keys(sessionStorage).filter(k=>k.startsWith('gf-editor-draft:')).forEach(k=>sessionStorage.removeItem(k))")
            self.assertTrue(page.evaluate("dispatchEvent(new Event('beforeunload',{cancelable:true}))"))
            self.assertFalse(page.evaluate("Object.keys(sessionStorage).some(k=>k.startsWith('gf-editor-draft:'))"))
            browser.close()

if __name__=='__main__':unittest.main()

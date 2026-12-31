"""Real React shell + embedded mxGraph dialog regression; all APIs are offline fixtures."""
import json
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import expect
import test_react_smoke as smoke

class DialogParity(smoke.ReactSmoke):
    def setUp(self):
        super().setUp()
        self.native_dialogs=[]
        self.saved=[]
        self.logouts=[]
        self.page.on("dialog",lambda d:(self.native_dialogs.append(d.message), d.dismiss()))

    def serve(self,route):
        p=urlsplit(route.request.url).path
        if p=="/auth/logout" and route.request.method=="POST":
            self.logouts.append(p)
            return route.fulfill(json={"code":1,"data":True})
        if p=="/crawler/editor/save" and route.request.method=="POST":
            body=route.request.post_data_json
            self.saved.append(body)
            return route.fulfill(json={"code":1,"data":{"id":body["id"] or "saved-flow","revision":"saved","conflict":False}})
        return super().serve(route)

    def editor(self):
        self.page.goto(smoke.BASE+"/app/editor?id=demo-flow",wait_until="domcontentloaded")
        return self.wait_editor()

    def wait_editor(self):
        expect(self.page.get_by_role("button",name="检查流程结构")).to_be_enabled(timeout=30000)
        child=self.page.frame_locator('iframe[title="完整流程编辑器"]')
        expect(child.locator('[name=flowName]')).to_be_visible()
        return child

    def check_modal(self,width,capture=False):
        dialog=self.page.get_by_role("dialog",name="离开流程编辑器")
        expect(dialog).to_be_visible()
        expect(dialog).to_contain_text("尚未保存")
        # Assert geometry using the real visible DOM; no mocked dialog rendering.
        size=dialog.bounding_box()
        self.assertGreater(size["width"],180)
        self.assertLessEqual(size["x"]+size["width"],width+1)
        self.assertGreaterEqual(size["x"],0)
        self.assertTrue(dialog.evaluate("e=>e.scrollWidth <= e.clientWidth + 2"))
        self.assertEqual(self.native_dialogs,[])
        if capture and os.getenv("CRAWLER_DIALOG_DIR"):
            out=Path(os.environ["CRAWLER_DIALOG_DIR"]);out.mkdir(parents=True,exist_ok=True)
            self.page.screenshot(path=out/f"离线演示-离开编辑器-{width}.png",animations="disabled")
        return dialog

    def scenario(self,width):
        self.page.set_viewport_size({"width":width,"height":750 if width>900 else 844})
        child=self.editor()
        name=f"离线草稿恢复测试{width}"
        child.locator('[name=flowName]').fill(name)
        self.page.wait_for_function("document.querySelector('iframe').contentWindow.gfEditorWorkbench.isDirty()")
        self.page.get_by_role("button",name="返回爬虫列表").click()
        dialog=self.check_modal(width,True)
        dialog.get_by_role("button",name="取消",exact=True).click()
        expect(dialog).not_to_be_visible()
        self.assertIn("/app/editor",self.page.url)
        expect(child.locator('[name=flowName]')).to_have_value(name)
        self.page.get_by_role("button",name="返回爬虫列表").click()
        self.check_modal(width)
        self.page.keyboard.press("Escape")
        expect(dialog).not_to_be_visible()
        self.assertIn("/app/editor",self.page.url)
        self.page.get_by_role("button",name="返回爬虫列表").click()
        self.check_modal(width).get_by_role("button",name="确认离开",exact=True).click()
        self.page.wait_for_url("**/app/workflow")
        # Go back via the browser's history, then recover the actual session draft.
        self.page.go_back()
        self.page.wait_for_url("**/app/editor?id=demo-flow")
        child=self.wait_editor()
        recovery=child.get_by_role("button",name="恢复草稿",exact=True)
        expect(recovery).to_be_visible()
        recovery.click()
        expect(child.locator('[name=flowName]')).to_have_value(name)
        child.locator(".btn-save").click()
        # The template fixture is an older serialized version: its server
        # revision differs from the normalized editor baseline. Resolve this
        # actual conflict through the UI, never silently override the server.
        conflict=child.get_by_role("dialog").filter(has_text="保存冲突 · 选择保留的节点版本")
        expect(conflict).to_be_visible()
        for select in conflict.get_by_role("combobox").all():
            select.select_option("local")
        conflict.get_by_role("button",name="合并到草稿").click()
        expect(conflict).not_to_be_visible()
        child.locator(".btn-save").click()
        expect(child.locator("#gf-editor-save-state")).to_have_text("已保存",timeout=15000)
        self.assertTrue(self.saved)
        self.assertEqual(self.saved[-1]["name"],name)
        self.page.wait_for_function("!document.querySelector('iframe').contentWindow.gfEditorWorkbench.isDirty()")
        self.page.get_by_role("button",name="返回爬虫列表").click()
        self.page.wait_for_url("**/app/workflow")
        expect(dialog).not_to_be_visible()
        self.assertEqual(self.native_dialogs,[])
        self.assertEqual(self.errors,[])

    def test_desktop_history_refresh_logout_guards(self):
        self.page.set_viewport_size({"width":1100,"height":750})
        self.visit("workflow")
        self.page.get_by_role("button",name=smoke.FLOW["name"],exact=True).click()
        self.page.wait_for_url("**/app/editor?id=demo-flow")
        child=self.wait_editor()
        child.locator('[name=flowName]').fill("离线未保存刷新退出测试")
        self.page.wait_for_function("document.querySelector('iframe').contentWindow.gfEditorWorkbench.isDirty()")
        # Browser Back is an in-app router POP, not a document unload.
        self.page.evaluate("history.back()")
        self.check_modal(1100).get_by_role("button",name="取消",exact=True).click()
        expect(self.page.get_by_role("dialog",name="离开流程编辑器")).not_to_be_visible()
        self.assertIn("/app/editor",self.page.url)
        self.page.get_by_role("button",name="刷新工作台",exact=True).click()
        self.check_modal(1100).get_by_role("button",name="取消",exact=True).click()
        expect(self.page.get_by_role("dialog",name="离开流程编辑器")).not_to_be_visible()
        expect(child.locator('[name=flowName]')).to_have_value("离线未保存刷新退出测试")
        self.page.get_by_role("button",name="刷新工作台",exact=True).click()
        self.check_modal(1100).get_by_role("button",name="确认离开",exact=True).click()
        child=self.wait_editor()
        recovery=child.get_by_role("button",name="恢复草稿",exact=True)
        expect(recovery).to_be_visible(timeout=30000)
        recovery.click()
        expect(child.locator('[name=flowName]')).to_have_value("离线未保存刷新退出测试")
        self.page.get_by_role("button",name="退出登录",exact=True).click()
        logout=self.page.get_by_role("dialog",name="退出登录确认")
        expect(logout).to_contain_text("清除会话草稿")
        logout.get_by_role("button",name="取消",exact=True).click()
        expect(logout).not_to_be_visible()
        self.assertEqual(self.logouts,[])
        self.page.get_by_role("button",name="退出登录",exact=True).click()
        logout.get_by_role("button",name="退出登录",exact=True).click()
        self.page.wait_for_url("**/login.html")
        self.assertEqual(len(self.logouts),1)
        self.assertFalse(self.page.evaluate("Object.keys(sessionStorage).some(k=>k.startsWith('gf-editor-draft:'))"))
        self.assertEqual(self.native_dialogs,[])
        self.assertEqual(self.errors,[])

    def test_desktop_cancel_confirm_save_recover(self):self.scenario(1100)
    def test_mobile_cancel_confirm_save_recover(self):self.scenario(390)

def load_tests(loader,_suite,_pattern):
    return unittest.TestSuite(DialogParity(n) for n in loader.getTestCaseNames(DialogParity) if n in {"test_desktop_cancel_confirm_save_recover","test_mobile_cancel_confirm_save_recover","test_desktop_history_refresh_logout_guards"})

if __name__=="__main__":unittest.main(verbosity=2)

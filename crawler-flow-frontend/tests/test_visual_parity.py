"""Regression for the restored original Data Orbit design on the native React workbench."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import expect
import test_react_smoke as smoke


class VisualParity(smoke.ReactSmoke):
    show_expiry = True

    def serve(self, route):
        path = urlsplit(route.request.url).path
        if path == "/crawler/credentials/expiry":
            if not self.show_expiry:
                return route.fulfill(json={"code":1,"data":{"expiredCount":0,"expiringCount":0,"warnDays":3,"items":[]}})
            return route.fulfill(json={"code":1,"data":{"expiredCount":1,"expiringCount":0,"warnDays":3,
                "items":[{"name":"离线演示凭据","expiresAt":"2026-12-29 00:00:00","expiryStatus":"expired","daysLeft":-1}]}})
        if path == "/alerts/summary":
            return route.fulfill(json={"code":1,"data":{"openCount":1,"todayCount":1,"latest":[]}})
        if path == "/alerts/records":
            return route.fulfill(json={"content":[],"totalElements":0,"totalPages":0})
        if path == "/dashboard/stats":
            rows = [
                {**smoke.RUN,"savedCount":126,"storageStatus":"SAVED"},
                {**smoke.RUN,"id":"demo-failed","flowName":"公告监控","status":"FAILED","outputCount":0,"storageStatus":"FAILED","savedCount":0},
                {**smoke.RUN,"id":"demo-running","flowName":"商品价格摘要","status":"RUNNING","outputCount":24,"storageStatus":"PENDING","savedCount":0},
                {**smoke.RUN,"id":"demo-part","flowName":"新闻列表采集","status":"PARTIALLY_SUCCEEDED","outputCount":42,"storageStatus":"TRUNCATED","savedCount":32}
            ]
            return route.fulfill(json={"code":1,"data":{**smoke.DASHBOARD,"recentExecutions":rows}})
        if path == "/crawler/data-center/datasets":
            return route.fulfill(json={"code":1,"data":[{"id":"demo-flow","name":"示例图书目录采集","enabled":"1","savedRows":126,"batches":3,"lastSaved":"2026-12-30 09:00:00","dataBytes":50800}]})
        if path == "/crawler/data-center/executions":
            return route.fulfill(json={"code":1,"data":[{**smoke.RUN,"savedRows":126}]})
        if path == "/crawler/data-center/rows":
            fields=["书名","分类","价格","库存","来源"]
            rows=[dict(zip(fields,v)) for v in [("代码之美","编程",59,96,"授权演示样本"),("数字花园","创意",42,35,"授权演示样本"),("城市漫游","旅行",68,64,"授权演示样本"),("数据思维","技术",79,58,"授权演示样本"),("未来设计","艺术",56,86,"授权演示样本")]]
            return route.fulfill(json={"code":1,"data":{"rows":rows,"fields":fields,"total":5,"savedRows":126,"page":1,"pageSize":50}})
        super().serve(route)

    def save(self, name):
        out=os.getenv("CRAWLER_VISUAL_DIR")
        if not out:
            return
        root=Path(out)
        root.mkdir(parents=True,exist_ok=True)
        self.page.evaluate("""() => {
            const old=document.getElementById('fixture-label'); if(old) old.remove();
            const e=document.createElement('div');e.id='fixture-label';e.textContent='离线演示数据';
            e.style.cssText='position:fixed;z-index:2147483647;right:14px;bottom:14px;background:#1a3445;color:#fff;border-radius:7px;font:600 14px sans-serif;padding:6px 10px;pointer-events:none';document.body.appendChild(e);
        }""")
        self.page.screenshot(path=root/(name+".png"),animations="disabled")
        self.page.locator("#fixture-label").evaluate("e=>e.remove()")

    def test_dashboard_orbit_shortcuts_and_data(self):
        self.visit("dashboard")
        expect(self.page.get_by_text("8,264",exact=True)).to_be_visible()
        expect(self.page.get_by_text("离线演示凭据",exact=False)).to_be_visible()
        expect(self.page.get_by_text("保存失败",exact=True)).to_be_visible()
        partial = self.page.get_by_role("row").filter(has_text="新闻列表采集")
        expect(partial.get_by_text("部分保存",exact=True)).to_be_visible()
        expect(partial.get_by_text("已保存 32 行",exact=True)).to_be_visible()
        expect(self.page.get_by_label("近七日执行统计").get_by_text("执行次数",exact=True)).to_be_visible()
        expect(self.page.locator(".cf-dash-resources").get_by_role("link",name="未处理告警",exact=False)).to_be_visible()
        expect(self.page.locator(".cf-side nav button.active svg")).to_have_count(1)
        expect(self.page.locator(".cf-alert-shortcut.has-alert")).to_be_visible()
        canvas = self.page.locator(".cf-orbit-map canvas")
        expect(canvas).to_be_visible()
        self.page.wait_for_function("""() => {
          const c=document.querySelector('.cf-orbit-map canvas');
          if (!c || c.width < 800) return false;
          return c.getContext('2d').getImageData(0,0,c.width,c.height).data.some((v,i)=>i%4===3&&v>120);
        }""")
        expect(self.page.get_by_role("button",name="播放动效")).to_be_visible()
        self.page.get_by_role("button",name="播放动效").click()
        expect(self.page.get_by_role("button",name="暂停动效")).to_be_visible()
        self.page.get_by_role("button",name="暂停动效").click()
        self.save("dashboard-expiry-desktop")
        self.page.get_by_role("button",name="搜索模块",exact=True).click()
        modal=self.page.get_by_role("dialog",name="搜索模块")
        expect(modal).to_be_visible()
        modal.get_by_role("textbox",name="搜索模块").fill("函数")
        modal.get_by_role("button",name="函数库",exact=False).click()
        self.page.wait_for_url("**/app/functions")
        expect(self.page.locator(".cf-orbit-map canvas")).to_have_count(0)
        self.page.get_by_role("button",name="打开告警中心").click()
        self.page.wait_for_url("**/app/alerts")
        self.show_expiry=False
        self.visit("dashboard")
        expect(self.page.get_by_text("8,264",exact=True)).to_be_visible()
        self.page.wait_for_function("document.querySelector('.cf-orbit-map canvas')?.width>=800")
        expect(self.page.get_by_text("登录凭据到期提醒",exact=False)).to_have_count(0)
        self.save("dashboard-desktop")
        self.assertEqual(self.errors,[])

    def test_desktop_and_mobile_density(self):
        for name,route in [("workflow","workflow"),("tasks","tasks"),("executions","executions"),("data-center","data-center"),("editor","editor?id=demo-flow")]:
            self.visit(route)
            if name=="editor":
                child=self.page.frame_locator('iframe[title="完整流程编辑器"]')
                expect(child.locator(".gf-flow-node")).to_have_count(6)
                expect(self.page.locator(".cf-shell.collapsed")).to_be_visible()
                self.assertGreater(self.page.locator("iframe").bounding_box()["width"],1300)
                self.assertGreater(self.page.locator("iframe").bounding_box()["height"],700)
                self.page.locator(".cf-editor-toolbar").get_by_role("button",name="检查流程结构").click()
                expect(self.page.get_by_text("当前画布：6 个节点",exact=False)).to_be_visible()
                self.page.get_by_role("button",name="关闭检查").click()
                self.page.get_by_role("button",name="适应画布",exact=True).click()
            elif name=="data-center":
                expect(self.page.get_by_text("代码之美",exact=True)).to_be_visible()
            elif name=="workflow":
                expect(self.page.get_by_role("button",name=smoke.FLOW["name"],exact=True)).to_be_visible()
            elif name=="tasks":
                expect(self.page.get_by_text(smoke.FLOW["name"],exact=True)).to_be_visible()
            else:
                expect(self.page.get_by_text(smoke.FLOW["name"],exact=True)).to_be_visible()
            self.save(name+"-desktop")
        self.show_expiry=False
        self.page.set_viewport_size({"width":390,"height":844})
        for name in ["dashboard","workflow","tasks","data-center"]:
            self.visit(name)
            if name=="dashboard":
                expect(self.page.get_by_text("8,264",exact=True)).to_be_visible()
                self.page.wait_for_function("document.querySelector('.cf-orbit-map canvas')?.width>=800")
            if name=="data-center":
                expect(self.page.get_by_text("代码之美",exact=True)).to_be_visible()
            self.assertTrue(self.page.evaluate("document.documentElement.scrollWidth <= innerWidth+1"), name)
            self.assertTrue(self.page.evaluate("document.querySelector('.cf-main').scrollWidth <= document.querySelector('.cf-main').clientWidth+1"), name)
            self.save(name+"-mobile")
        self.assertEqual(self.errors,[])

    def test_viewer_shortcuts_preserve_access_rules(self):
        self.role="viewer"
        self.visit("dashboard")
        expect(self.page.get_by_role("button",name="新建流程",exact=True)).to_have_count(0)
        self.page.get_by_role("button",name="搜索模块",exact=True).click()
        modal=self.page.get_by_role("dialog",name="搜索模块")
        expect(modal).to_be_visible()
        modal.get_by_role("textbox",name="搜索模块").fill("用户管理")
        expect(modal.get_by_text("没有匹配的模块",exact=True)).to_be_visible()
        modal.get_by_role("textbox",name="搜索模块").fill("告警")
        modal.get_by_role("button",name="告警中心",exact=False).click()
        self.page.wait_for_url("**/app/alerts")
        expect(self.page.locator(".cf-shell")).to_be_visible()
        self.assertEqual(self.errors,[])


if __name__=="__main__":
    suite=unittest.TestSuite(VisualParity(name) for name in ("test_dashboard_orbit_shortcuts_and_data","test_desktop_and_mobile_density","test_viewer_shortcuts_preserve_access_rules"))
    result=unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)

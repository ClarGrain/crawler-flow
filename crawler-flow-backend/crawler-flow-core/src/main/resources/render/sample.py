"""Isolated DOM sampling. All document and subresource bytes come from the parent HTTP guard."""
import json
import sys
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright

def read():
    line=sys.stdin.readline()
    if not line:
        raise EOFError()
    return json.loads(line)

def send(message):
    print(json.dumps(message,ensure_ascii=True),flush=True)

def sample():
    request=read()
    base=urlsplit(request["url"])
    initial=[request.get("document")]
    def resource(route):
        req=route.request
        parts=urlsplit(req.url)
        allowed=(req.method=="GET" and req.resource_type in ("document","script","fetch","xhr")
                 and (parts.scheme,parts.netloc)==(base.scheme,base.netloc) and not parts.username)
        if not allowed:
            return route.abort()
        if req.resource_type=="document" and initial:
            document=initial.pop()
            if document is not None:
                return route.fulfill(body=document,status=request.get("status",200),content_type="text/html; charset=utf-8")
        send({"get":req.url})
        response=read()
        if "body" not in response:
            return route.abort()
        route.fulfill(body=response["body"],status=response["status"],content_type=response["type"])
    with sync_playwright() as pw:
        browser=pw.chromium.launch(channel=request["channel"],headless=True,chromium_sandbox=True,
            args=["--disable-background-networking","--disable-quic","--disable-extensions",
                  "--force-webrtc-ip-handling-policy=disable_non_proxied_udp","--host-resolver-rules=MAP * ~NOTFOUND"],
            timeout=35000)
        try:
            ctx=browser.new_context(service_workers="block",accept_downloads=False,permissions=[])
            ctx.route("**/*",resource)
            ctx.route_web_socket("**/*",lambda ws:ws.close())
            page=ctx.new_page()
            page.set_default_timeout(request["timeout"])
            page.set_default_navigation_timeout(35000)
            response=page.goto(request["url"],wait_until="domcontentloaded")
            if request.get("selector"):
                page.wait_for_selector(request["selector"],state="attached")
            for _ in range(request["scroll"]):
                page.evaluate("scrollTo(0,document.documentElement.scrollHeight)")
                page.wait_for_timeout(250)
            page.wait_for_timeout(request["settle"])
            send({"html":page.content()[:1000000],"status":response.status if response else 200})
        finally:
            browser.close()

if __name__=="__main__":
    try:
        sample()
    except Exception as exc:
        send({"error":type(exc).__name__})
        sys.exit(1)

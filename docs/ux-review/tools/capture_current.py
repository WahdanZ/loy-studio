"""Capture current LOY Studio UI screens (server must run on :18420 with mock transport)."""
# Usage: python app/server.py --port 18420 & curl -X POST localhost:18420/api/connect -d '{"mock":true}' ; python capture_current.py <outdir>
import asyncio, json, sys, urllib.request
from playwright.async_api import async_playwright

BASE = "http://127.0.0.1:18420"
OUT = sys.argv[1]

def api(path, body=None, method=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method or ("POST" if data else "GET"),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req) as r:
        return json.loads(r.read() or b"{}")

async def shot(page, name, full=True):
    await page.wait_for_timeout(700)
    await page.screenshot(path=f"{OUT}/{name}.png", full_page=full)
    print("shot", name)

async def nav(page, ws):
    await page.evaluate(f"""() => {{ const b=document.querySelector('.nav-item[data-ws="{ws}"]')||document.querySelector('[data-jump="{ws}"]'); b&&b.click(); }}""")

async def main():
    phase = sys.argv[2] if len(sys.argv) > 2 else "all"
    async with async_playwright() as p:
        b = await p.chromium.launch(args=["--no-sandbox"])
        for (w, hgt, tag) in [(1440, 900, "d1440"), (1280, 800, "d1280"), (1920, 1080, "d1920")]:
            page = await b.new_page(viewport={"width": w, "height": hgt})
            await page.goto(BASE + "/")
            await page.wait_for_timeout(1500)
            if tag != "d1440":
                for ws in ["wsHome", "wsDesk"]:
                    await nav(page, ws); await shot(page, f"{tag}_{ws}", full=False)
                await page.close(); continue
            for ws in ["wsHome", "wsDesk", "wsExplore", "wsCreate", "wsLive", "wsSchedule", "wsDevice"]:
                await nav(page, ws); await shot(page, f"{tag}_{ws}")
            # Create sub panes
            await nav(page, "wsCreate")
            for sub in ["subStamps", "subAnim", "subMedia", "subTextQr", "subProc"]:
                await page.click(f'[data-sub="{sub}"]'); await shot(page, f"{tag}_wsCreate_{sub}", full=False)
            # Desk tabs
            await nav(page, "wsDesk")
            for label in ["Layouts", "Rules", "Deck"]:
                btn = page.locator(".desk-tab", has_text=label)
                if await btn.count() and await btn.first.is_enabled():
                    await btn.first.click(); await shot(page, f"{tag}_wsDesk_{label.lower()}")
            await page.close()
        # Mobile
        for (w, hgt, tag) in [(390, 844, "m_portrait"), (844, 390, "m_landscape")]:
            ctx = await b.new_context(viewport={"width": w, "height": hgt}, device_scale_factor=2, is_mobile=True, has_touch=True)
            page = await ctx.new_page()
            await page.goto(BASE + "/"); await page.wait_for_timeout(1500)
            await shot(page, f"{tag}_home", full=False)
            for ws in ["wsExplore", "wsCreate", "wsLive", "wsDevice", "wsDesk"]:
                await page.evaluate(f"""() => {{ const b=document.querySelector('.mobile-dock [data-ws="{ws}"]')||document.querySelector('.nav-item[data-ws="{ws}"]'); b&&b.click(); }}""")
                await shot(page, f"{tag}_{ws}", full=False)
            await ctx.close()
        # Browser display page
        page = await b.new_page(viewport={"width": 1280, "height": 800})
        await page.goto(BASE + "/display"); await shot(page, "display_page_unpaired", full=False)
        await b.close()

asyncio.run(main())

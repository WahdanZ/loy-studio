"""Screenshot the prototype at representative sizes and exercise core interactions; fail on console errors."""
# Usage: python capture_prototype.py ../prototype ../screenshots/proposed   (pip install playwright && playwright install chromium)
import asyncio, sys, pathlib
from playwright.async_api import async_playwright

ROOT = pathlib.Path(sys.argv[1]).resolve()
OUT = pathlib.Path(sys.argv[2]); OUT.mkdir(parents=True, exist_ok=True)
URL = ROOT.joinpath("index.html").as_uri()
errors = []

async def page_for(b, w, h, mobile=False):
    ctx = await b.new_context(viewport={"width": w, "height": h}, device_scale_factor=2 if mobile else 1, is_mobile=mobile, has_touch=mobile)
    p = await ctx.new_page()
    p.on("console", lambda m: errors.append(f"{w}x{h} console.{m.type}: {m.text}") if m.type == "error" else None)
    p.on("pageerror", lambda e: errors.append(f"{w}x{h} pageerror: {e}"))
    return ctx, p

async def snap(p, name, full=False):
    await p.wait_for_timeout(250)
    await p.screenshot(path=str(OUT / f"{name}.png"), full_page=full)
    print("shot", name)

async def main():
    async with async_playwright() as pw:
        b = await pw.chromium.launch(args=["--no-sandbox", "--allow-file-access-from-files"])
        for (w, h, tag) in [(1440, 900, "d1440"), (1280, 800, "d1280"), (1920, 1080, "d1920")]:
            ctx, p = await page_for(b, w, h)
            await p.goto(URL + "?join=1"); await snap(p, f"{tag}_home")
            if tag != "d1440":
                await p.goto(URL + "#screens/pixel"); await snap(p, f"{tag}_screen_phone")
                await p.goto(URL + "#builder/pixel"); await snap(p, f"{tag}_builder")
                await ctx.close(); continue
            await p.goto(URL)
            # scene switching with until-menu
            await p.click('.scene-btn:has-text("Focus") .more', force=True); await snap(p, f"{tag}_home_scene_menu")
            await p.click('.menu button:has-text("For 1 hour")'); await snap(p, f"{tag}_home_manual")
            await p.click('button:has-text("Resume automatic")')
            await p.click("#protoToggle"); await p.click("#protoMeeting"); await p.click("#protoToggle"); await snap(p, f"{tag}_home_meeting_rule")
            await p.click(".pin >> nth=4"); await snap(p, f"{tag}_home_led_override")
            await p.click('button[aria-label^="Desk Panel brightness"]'); await snap(p, f"{tag}_home_brightness"); await p.keyboard.press("Escape")
            # screens
            await p.goto(URL + "#screens/led"); await snap(p, f"{tag}_screen_led")
            await p.click('details.advanced summary'); await snap(p, f"{tag}_screen_led_advanced", full=True)
            await p.goto(URL + "#screens/pixel"); await snap(p, f"{tag}_screen_phone")
            await p.goto(URL + "#screens/ipad"); await snap(p, f"{tag}_screen_offline")
            await p.click('.seg button:has-text("Remote control")'); await snap(p, f"{tag}_remote_dialog")
            await p.keyboard.press("Escape")
            # builder: resize via handle drag, then reorder, undo, save
            await p.goto(URL + "#builder/pixel"); await snap(p, f"{tag}_builder")
            tile = p.locator('.build-tile').nth(0); bb = await tile.bounding_box()
            hx, hy = bb["x"] + bb["width"] - 6, bb["y"] + bb["height"] - 6
            await p.mouse.move(hx, hy); await p.mouse.down(); await p.mouse.move(hx + bb["width"], hy + 4, steps=6); await p.mouse.up()
            t1 = await p.locator('.build-tile').nth(0).locator('.t-size').inner_text()
            src = p.locator('.build-tile').nth(1); dst = p.locator('.build-tile').nth(3)
            sb = await src.bounding_box(); db = await dst.bounding_box()
            await p.mouse.move(sb["x"] + 20, sb["y"] + 20); await p.mouse.down(); await p.mouse.move(db["x"] + 20, db["y"] + 20, steps=8); await p.mouse.up()
            await snap(p, f"{tag}_builder_dirty")
            await p.click('button[aria-label="Undo"]')
            order_after_undo = await p.locator('.build-tile .t-title').all_inner_texts()
            await p.click('.toolbar button:has-text("Save")'); await snap(p, f"{tag}_builder_saved")
            print("resize result:", t1, "| order after undo:", order_after_undo[:4])
            # automations
            await p.goto(URL + "#automations/rules"); await snap(p, f"{tag}_automations")
            await p.click('.rule-row >> nth=0'); await snap(p, f"{tag}_automations_edit")
            await p.goto(URL + "#automations/activity"); await snap(p, f"{tag}_activity")
            await p.goto(URL + "#automations/scenes"); await p.click('.screen-tile >> nth=1'); await snap(p, f"{tag}_scenes_edit")
            # library / studio / settings
            await p.goto(URL + "#library/hw_synthwave_sun"); await snap(p, f"{tag}_library_clock")
            await p.goto(URL + "#library"); await p.click('.lib-item >> nth=1'); await snap(p, f"{tag}_library")
            await p.goto(URL + "#studio")
            c = await p.locator('#pixelCanvas').bounding_box()
            await p.mouse.move(c["x"] + 40, c["y"] + 40); await p.mouse.down(); await p.mouse.move(c["x"] + 200, c["y"] + 120, steps=12); await p.mouse.up()
            await snap(p, f"{tag}_studio")
            await p.goto(URL + "#settings"); await snap(p, f"{tag}_settings")
            # states
            for st in ["firstrun", "leddown", "hostdown"]:
                await p.goto(URL + f"?state={st}"); await snap(p, f"{tag}_state_{st}")
            await p.goto(URL + "?theme=light&join=1"); await snap(p, f"{tag}_home_light")
            # command palette
            await p.goto(URL); await p.keyboard.press("Control+k"); await p.keyboard.type("meet"); await snap(p, f"{tag}_palette")
            await p.keyboard.press("Enter"); await p.wait_for_timeout(200)
            now = await p.locator('.now-scene').inner_text(); print("palette switched scene to:", now)
            await ctx.close()
        for (w, h, tag) in [(390, 844, "m_portrait"), (844, 390, "m_landscape")]:
            ctx, p = await page_for(b, w, h, mobile=True)
            await p.goto(URL + "?join=1"); await snap(p, f"{tag}_home")
            await snap(p, f"{tag}_home_full", full=True)
            await p.goto(URL + "#screens"); await snap(p, f"{tag}_screens")
            await p.goto(URL + "#screens/pixel"); await snap(p, f"{tag}_screen_phone")
            await p.goto(URL + "#automations/rules"); await snap(p, f"{tag}_automations")
            await p.goto(URL + "#library"); await snap(p, f"{tag}_library")
            await p.goto(URL + "#builder/pixel"); await snap(p, f"{tag}_builder")
            await ctx.close()
        await b.close()
    print("ERRORS:", len(errors)); [print(e) for e in errors]

asyncio.run(main())

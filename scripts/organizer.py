"""Exercise private organizer screens on a disposable demo stack with a fresh admin TOTP."""
import datetime as dt
import os
import secrets
import time
from playwright.sync_api import sync_playwright, expect
from smoke import otp

with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"),headless=True)
    page=browser.new_page(viewport={"width":390,"height":840})
    page.set_default_timeout(12000)
    errors=[]
    page.on("pageerror",lambda e:errors.append(str(e)))
    page.goto("http://127.0.0.1:"+os.getenv("APP_PORT","8080"))
    click=page.click
    def fill(name,value):
        page.fill('#content [name='+name+']',value)
    def fits():
        assert page.evaluate("document.documentElement.scrollWidth<=innerWidth")
    page.wait_for_selector(".hero")
    click("#profile")
    assert not page.locator("[name=otp]").count()
    fill("email",os.environ["ADMIN_EMAIL"])
    fill("password",os.environ["ADMIN_PASSWORD"])
    click("#submit")
    page.wait_for_selector("[name=otp]")
    assert not page.is_visible("#studio")
    if time.time()%30>27:
        time.sleep(4)
    fill("otp",otp(os.environ["ADMIN_TOTP"]))
    click("#content .primary")
    page.wait_for_selector(".console")
    for width in (320,390,780,1280):
        page.set_viewport_size({"width":width,"height":850})
        fits()
    if os.getenv("SNAPS"):
        page.screenshot(path="../admin26.png")
    with page.expect_download() as export:
        click("[data-act=export]")
    assert export.value.suggested_filename.endswith(".csv")
    click("[data-act=add]")
    title="Test cinema "+secrets.token_hex(4)
    page.select_option("[name=category]","Movies")
    fields=dict(title=title,language="Hindi",venue=title,city="Pune",price="300",capacity="71",
                startsAt=(dt.datetime.now()+dt.timedelta(days=6)).strftime("%Y-%m-%dT%H:%M"),
                description="Organizer test screening.")
    for key,value in fields.items():
        fill(key,value)
    click("#content .primary")
    row=page.locator(".roster").filter(has_text=title)
    expect(row).to_contain_text("71")
    row.locator("a").click()
    click("[data-act^='update:']")
    fill("title",title+" updated")
    click("#content .primary")
    expect(page.locator(".detail h1")).to_have_text(title+" updated")
    click("[data-act^='delete:']")
    click("#content .primary")
    page.wait_for_selector(".console")
    expect(row).to_have_count(0)
    assert not errors,errors
    print("PASS: admin two-step sign-in, layout, export, event creation, edit, archive")
    browser.close()

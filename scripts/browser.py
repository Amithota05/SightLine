"""Playwright demo on a disposable stack, uses a new account and cancels one ticket."""
import os
import secrets
from playwright.sync_api import sync_playwright, expect

url = 'http://127.0.0.1:' + os.getenv('APP_PORT', '8080')
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv('CHROMIUM_PATH'),headless=True,
                                 args=['--enable-unsafe-swiftshader'])
    page = browser.new_page(viewport={'width': 1400, 'height': 940})
    page.set_default_timeout(9000)
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.on('dialog', lambda dialog: dialog.accept())
    page.goto(url)
    click=page.click
    fill=page.fill
    def fits():
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), page.url
    page.wait_for_selector('.hero')
    assert page.locator('#grid').count()==0
    for width in [320,360,390,700,768,880,1024,1280]:
        page.set_viewport_size({'width':width,'height':820})
        fits()
    click('[data-act="next"]')
    click('[data-act="prev"]')
    click('#profile')
    click('#switch')
    name='demo'+secrets.token_hex(4)
    fill('[name=username]',name)
    fill('[name=email]',name+'@example.com')
    fill('[name=password]','Abc123456!')
    fill('[name=confirm]','other')
    expect(page.locator('#account')).to_contain_text('Passwords do not match')
    expect(page.locator('#uname small')).to_have_text('Available')
    fill('[name=confirm]','Abc123456!')
    click('#submit')
    expect(page.locator('#profile')).to_contain_text(name)
    page.wait_for_selector('.hero')
    assert not page.locator('.seat').count()
    click('.event .save')
    page.wait_for_selector('.liked')
    click('.hero a')
    page.wait_for_selector('.detail')
    page.set_viewport_size({'width':390,'height':840})
    fits()
    click('.detail aside a')
    expect(page.locator('.seat')).to_have_count(96)
    assert not page.locator('#viewer').count()
    assert not page.locator('.chosen.seat').count()
    fits()
    click('#seat-D9')
    click('#viewer')
    page.wait_for_selector('#viewport canvas')
    page.wait_for_timeout(900)
    print('Viewer:',page.inner_text('#guide'))
    if page.is_visible('#in'):
        click('#in')
        click('#out')
        click('#reset')
    fits()
    click('#close')
    click('#action')
    page.wait_for_selector('#release')
    page.reload()
    page.wait_for_selector('#release')
    expect(page.locator('#summary')).to_contain_text('Seat 9')
    click('#action')
    page.wait_for_selector('.ticket')
    fits()
    click('[data-act^="cancel:"]')
    page.wait_for_selector('.ticket.cancelled')
    click('#menu')
    click('[data-act="to:saved"]')
    page.wait_for_selector('.event')
    click('#profile')
    click('[data-act=edit]')
    fill('[name=name]','Taylor')
    click('#content .primary')
    page.wait_for_selector('.hero')
    for link in ['#help','#privacy','#home','#tickets']:
        click('footer a[href="'+link+'"]')
        page.wait_for_timeout(250)
        fits()
        assert '404' not in page.title()
    assert not errors,errors
    print('PASS: responsive pages, dashboard login, saves, seat opt-in, viewer, hold, cancellation, profile, navigation')
    browser.close()

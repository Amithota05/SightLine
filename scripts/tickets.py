"""Use a disposable DEMO stack with Mailpit. Consumes one admission."""
import json, os, time, urllib.request
from playwright.sync_api import sync_playwright, expect
from smoke import client, register, otp

base='http://127.0.0.1:'+os.getenv('APP_PORT','8080')
api=client()
assert api('config')['payment']=='DEMO'
d=register(api)
def attachments():
    reader=urllib.request.build_opener(urllib.request.ProxyHandler({}))
    def get(path):
        with reader.open('http://127.0.0.1:8025/api/v1/'+path,timeout=4) as r:
            return r.read()
    for _ in range(60):
        items=[]
        for m in json.loads(get('messages'))['messages']:
            if 'Your ticket' in m['Subject'] and m['To'][0]['Address']==d['email']:
                path='message/'+m['ID']
                part=json.loads(get(path))['Attachments'][0]
                items.append(get(path+'/part/'+str(part['PartID'])))
        if len(items)==2:return items
        time.sleep(.25)
    raise AssertionError('Expected two ticket attachments')

with sync_playwright() as pw:
    b=pw.chromium.launch(headless=True,executable_path=os.getenv('CHROMIUM_PATH'))
    errors=[]
    def login(email,password):
        p=b.new_page(viewport={'width':390,'height':840})
        p.on('pageerror',lambda e:errors.append(str(e)))
        p.set_default_timeout(12000)
        p.goto(base)
        p.wait_for_selector('.hero')
        p.click('#profile')
        p.fill('[name=email]',email)
        p.fill('[name=password]',password)
        p.click('#submit')
        return p
    p=login(d['email'],d['password'])
    expect(p.locator('#profile')).to_contain_text(d['username'])
    p.goto(base+'/#seats/14')
    p.wait_for_selector('.bowl')
    places=p.locator('.bowl [role=button]')
    for i in (0,1):places.nth(i).click()
    expect(p.locator('.picks button')).to_have_count(2)
    p.click('#action')
    p.wait_for_selector('#release')
    p.reload()
    p.wait_for_selector('#release')
    expect(p.locator('.picks button')).to_have_count(2)
    p.click('#action')
    expect(p.locator('.ticket')).to_have_count(2)
    assert p.evaluate('document.documentElement.scrollWidth<=innerWidth')
    p.evaluate('() => {window.print=()=>window.printed=document.querySelector(".printing").id}')
    p.locator('[data-act^="print:"]').first.click()
    for _ in range(60):
        if p.evaluate("window.printed"):break
        p.wait_for_timeout(100)
    assert p.evaluate('window.printed')==p.locator('.ticket').first.get_attribute('id')
    p.locator('[data-act^="pass:"]').first.click()
    with p.expect_download() as download:p.click('a[download]')
    image=download.value.path().read_bytes()
    assert image.startswith(b'\x89PNG') and image in attachments()
    p.click('#close')
    rows=api('bookings')
    client()('tickets/'+rows[0]['id']+'/pass',expected=401)
    api('admin/scan',dict(showId=14,ticketId=rows[0]['ticket_id']),403)
    print('PASS group hold, reload, two tickets, print selection and SMTP attachments')
    admin=login(os.environ['ADMIN_EMAIL'],os.environ['ADMIN_PASSWORD'])
    admin.wait_for_selector('[name=otp]')
    if time.time()%30>26:time.sleep(4)
    admin.fill('[name=otp]',otp(os.environ['ADMIN_TOTP']))
    admin.click('#content .primary')
    admin.wait_for_selector('.console')
    def price():return next(e['base_price'] for e in api('events') if e['id']==14)
    original=price()
    for value in [original+1,original]:
        admin.click('[data-act="price:14"]')
        admin.fill('[name=price]',str(value))
        admin.click('#content .primary')
        admin.wait_for_selector('#modal',state='hidden')
        assert price()==value and api('bookings')[0]['price']==rows[0]['price']
    admin.click('[data-act="gate:14"]')
    admin.set_input_files('#scanFile',dict(name='pass.png',mimeType='image/png',buffer=image))
    expect(admin.locator('#verdict')).to_contain_text('Code read')
    token=admin.input_value('[name=ticketId]')
    assert token=='SL1:'+rows[0]['ticket_id']
    admin.click('#content .primary')
    expect(admin.locator('#verdict')).to_contain_text('Admitted')
    admin.fill('[name=ticketId]',token)
    admin.click('#content .primary')
    expect(admin.locator('#verdict')).to_contain_text('Entry denied')
    p.reload()
    expect(p.locator('[data-act^="cancel:"]')).to_have_count(1)
    p.click('[data-act^="cancel:"]')
    p.click('#content .primary')
    expect(p.locator('.ticket.cancelled')).to_have_count(1)
    assert not errors,errors
    print('PASS price changes, QR decoding, single-use entry, cancellation of remaining ticket')
    b.close()

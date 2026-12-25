"""HTTP smoke checks. Use a disposable DEMO database. Creates users and moves event 3."""
import base64, datetime as dt, hashlib, hmac, http.cookiejar, json, os, secrets, struct, time
import urllib.error, urllib.request
BASE = "http://127.0.0.1:" + os.getenv("APP_PORT", "8080") + "/api/"
def otp(secret):
    digest=hmac.digest(base64.b32decode(secret),struct.pack(">Q",int(time.time())//30),'sha1')
    value=struct.unpack_from(">I",digest,digest[-1]&15)[0] & 0x7fffffff
    return f"{value%1000000:06d}"
def client():
    jar=http.cookiejar.CookieJar()
    browser=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(jar))
    token=''
    def request(path,body=None,expected=200,csrf=True,method=None):
        headers={'Content-Type':'application/json'}
        if csrf and token:headers['X-CSRF-Token']=token
        data=None if body is None else json.dumps(body).encode()
        try:res=browser.open(urllib.request.Request(BASE+path,data,headers,method=method),timeout=18)
        except urllib.error.HTTPError as error:res=error
        with res:
            data=res.read()
            assert res.code==expected,(path,res.code,expected)
            return json.loads(data) if data else None
    token=request('csrf')['token']
    return request

def register(c):
    name='test'+secrets.token_hex(4)
    p='Abc!1'+secrets.token_hex(10)
    d=dict(email=name+'@example.test',username=name,password=p,confirm=p)
    c('register',d,403,False)
    c('register',dict(d,confirm='bad'),400)
    c('register',dict(d,password='weak',confirm='weak'),400)
    assert not c('availability',dict(field='username',value=name))['taken']
    assert c('register',d)['role']=='CUSTOMER'
    assert c('availability',dict(field='email',value=d['email'].upper()))['taken']
    c('register',dict(d,username=name.upper()),409)
    return d
def admin_login(c):
    d=dict(email=os.environ['ADMIN_EMAIL'],password=os.environ['ADMIN_PASSWORD'])
    c('login',d,401)
    d['otp']=otp(os.environ['ADMIN_TOTP'])
    assert c('login',d)['role']=='ADMIN'
    c('login',d,401)
def main():
    a,b,admin=client(),client(),client()
    a('holds',{},401)
    d=register(a);register(b)
    a('admin/events',{},403)
    a('admin/payments',expected=403)
    a('logout',{})
    a('me',expected=401)
    a('login',d)
    admin_login(admin)
    original=next(e for e in a('events') if e['id']==3)
    choice=dict(showId=3,label='H12',revision=original['revision'])
    hold=a('holds',choice)['id']
    b('holds',choice,409)
    path='holds/'+hold+'/confirm'
    b(path,{},404)
    assert a(path,{})==a(path,{})
    old=a('bookings')[0]
    assert not b('bookings')
    change=dict(startsAt=(dt.datetime.fromisoformat(original['starts_at'].replace('Z','+00:00'))+dt.timedelta(hours=1)).isoformat(),revision=choice['revision'])
    move='admin/events/3/reschedule'
    a(move,change,403)
    assert admin(move,change)['reissued']>=1
    admin(move,change,409)
    assert old['ticket_id']!=a('bookings')[0]['ticket_id']
    cancel='bookings/'+hold+'/cancel'
    b(cancel,{},404)
    a(cancel,{})
    a(cancel,{},409)
    b('holds',choice,409)
    token=b('holds',dict(choice,revision=choice['revision']+1))['id']
    b('holds/'+token,{},method='DELETE')
    for _ in range(50):
        if len(a('notifications'))>=3:break
        time.sleep(1)
    assert len(a('notifications'))==3
    assert not b('notifications')
    secret=a('mfa/start',dict(current=d['password']))['secret']
    a('mfa/enable',dict(otp=otp(secret)))
    assert a('me')['mfa']
    a('logout',{});a('login',d,401)
    print('PASS: CSRF, account checks, ownership, roles, admin MFA, reissue, cancellation, Kafka inbox, MFA enrollment')
if __name__=='__main__':main()

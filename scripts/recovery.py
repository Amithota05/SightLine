"""Local fault drill. Start the dedicated sightline-drill Compose project first."""
from contextlib import contextmanager
import os
import subprocess
import time
from smoke import client,register

def compose(*args):
    subprocess.run(["docker","compose","-p","sightline-drill",*args],check=True,timeout=90)

@contextmanager
def pause(service):
    compose("pause",service)
    try:
        yield
    finally:
        compose("unpause",service)

def run():
    a,b=client(),client()
    assert a("config")["payment"]=="DEMO"
    user=register(a)
    second=register(b)
    e=next(s for s in a("events") if s["id"]==14)
    seat=next(s for s in a("events/14/seats")["seats"] if s["state"]=="open")
    d=dict(showId=14,label=seat["label"],revision=e["revision"])
    with pause("redis"):
        assert a("events/14/seats")["seats"]
        hold=a("holds",d)["id"]
        b("holds",d,409)
    time.sleep(2)
    assert a("holds")[0]["id"]==hold
    print("PASS: PostgreSQL kept the seat exclusive during the Redis interruption")
    compose("restart","app")
    for attempt in range(60):
        try:
            a=client()
            break
        except OSError:
            time.sleep(1)
    else:
        raise AssertionError("Application did not restart")
    a("login",user)
    assert a("holds")[0]["id"]==hold
    print("PASS: hold restored after application restart")
    with pause("kafka"):
        path="holds/"+hold+"/confirm"
        assert a(path,{})==a(path,{})
        assert len(a("bookings"))==1
        time.sleep(5)
        assert not a("notifications")
    for _ in range(90):
        if a("notifications"):
            break
        time.sleep(1)
    assert len(a("notifications"))==1
    a("bookings/"+hold+"/cancel",{})
    # The old browser CSRF session ended when the application restarted.
    b=client()
    b("login",second)
    token=b("holds",d)["id"]
    b("holds/"+token,method="DELETE")
    print("PASS: confirmed while Kafka paused, delivered after recovery, seat available after cancellation")

if __name__=="__main__":
    if os.environ.get("APP_PORT")!="8188":
        raise SystemExit("Use scripts/recovery.ps1 for a separate demo stack on port 8188")
    run()

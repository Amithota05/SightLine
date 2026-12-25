"""Generate a fresh local environment without printing any secrets."""
from pathlib import Path
from secrets import token_hex, token_bytes
import base64
root = Path(__file__).resolve().parent.parent
keys = {k:token_hex(32) for k in ('DB_PASSWORD','POSTGRES_PASSWORD','MFA_KEY')}
keys.update(ADMIN_EMAIL=f"host-{token_hex(4)}@example.test",ADMIN_PASSWORD="A!1a"+token_hex(32),
            ADMIN_TOTP=base64.b32encode(token_bytes(20)).decode())
if not (root/'.env').exists():
    with (root/'.env').open('x',encoding='utf8') as out:
        (root/'.env').chmod(0o600)
        for line in (root/'.env.example').read_text().splitlines():
            key=line.split('=',1)[0]
            print(f"{key}={keys[key]}" if key in keys else line,file=out)
    print("Local configuration generated. Keep .env private.")
else:
    print("Existing .env preserved.")

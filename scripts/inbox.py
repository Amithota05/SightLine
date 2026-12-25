"""Read test codes from loopback Mailpit. Never run against a shared mailbox."""
import json
import re
import time
import urllib.request

def email_code(address, title):
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    def get(path):
        with client.open("http://127.0.0.1:8025/api/v1/" + path, timeout=3) as response:
            return json.load(response)
    for _ in range(80):
        for item in get("messages")["messages"]:
            if title in item["Subject"] and any(t["Address"] == address for t in item["To"]):
                message = get("message/" + item["ID"])
                code = re.search(r"Your code is ([0-9]{6})", message["Text"])
                assert code and code[1] in message["HTML"]
                return code[1]
        time.sleep(.15)
    raise AssertionError("No matching verification message in local Mailpit")

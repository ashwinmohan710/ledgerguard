"""Send the transfers, then send them again while killing a worker, and check the books."""

import json
import time
import urllib.request

BASE = "http://localhost:8080"


def call(path, method="GET"):
    request = urllib.request.Request(BASE + path, method=method)
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def wait_idle():
    for _ in range(180):
        time.sleep(2)
        state = call("/api/state")
        if not state["busy"]:
            return state
    raise SystemExit("timed out")


for _ in range(60):
    try:
        call("/api/state")
        break
    except OSError:
        time.sleep(2)

call("/api/run", "POST")
first = wait_idle()
print("sent once:", first)
assert first["applied"] == first["total"] and first["audit"]["match"]

call("/api/chaos", "POST")
second = wait_idle()
print("after chaos:", second)
assert second["killed"] == 1 and second["workers"] == 2, "a worker should have died and been replaced"
assert second["repeats"] >= second["total"], "the repeats should have been delivered and ignored"
assert second["applied"] == second["total"] and second["audit"]["match"], "the books changed"

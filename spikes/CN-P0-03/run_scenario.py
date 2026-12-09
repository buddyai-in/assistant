#!/usr/bin/env python3
"""CN-P0-03 scenario: run deploy/homeassistant in a throwaway HA container, flip stand-in
sensors over REST, assert each safety reflex. Usage: run_scenario.py <image@sha256:digest>

Credentials: onboarding creates a random throwaway user inside the container's temp config
dir; nothing is written to the repo. Port bound to 127.0.0.1 only. Container + temp dir are
deleted at the end. Stdlib only. Logs to stderr/stdout of this script only.
"""
import json, os, secrets, shutil, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
IMAGE = sys.argv[1]
NAME = "cn-p0-03-ha"
PORT = 18123
BASE = f"http://127.0.0.1:{PORT}"
CID = BASE + "/"
results = []
token = None
refresh = None


def sh(*a, check=True):
    return subprocess.run(a, check=check, capture_output=True, text=True)


def http(method, path, body=None, auth=True, form=None):
    h = {}
    data = None
    if body is not None:
        data = json.dumps(body).encode(); h["Content-Type"] = "application/json"
    if form is not None:
        data = urllib.parse.urlencode(form).encode()
    if auth and token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            t = r.read().decode()
            return r.status, (json.loads(t) if t else None)
    except urllib.error.HTTPError as e:
        return e.code, None


def wait_api(timeout=240):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if http("GET", "/api/", auth=False)[0] in (200, 401):
                return
        except Exception:
            pass
        time.sleep(2)
    raise RuntimeError("HA did not come up")


def login_refresh():
    global token
    s, j = http("POST", "/auth/token", form={"grant_type": "refresh_token", "refresh_token": refresh, "client_id": CID}, auth=False)
    assert s == 200, s
    token = j["access_token"]


def onboard():
    global token, refresh
    pw = secrets.token_urlsafe(24)
    s, j = http("POST", "/api/onboarding/users", {"client_id": CID, "name": "t", "username": "t", "password": pw, "language": "en"}, auth=False)
    assert s == 200, s
    s, j = http("POST", "/auth/token", form={"grant_type": "authorization_code", "code": j["auth_code"], "client_id": CID}, auth=False)
    assert s == 200, s
    token, refresh = j["access_token"], j["refresh_token"]


def state(e):
    s, j = http("GET", f"/api/states/{e}")
    return j["state"] if s == 200 else None


def call(domain, service, entity, **data):
    s, _ = http("POST", f"/api/services/{domain}/{service}", {"entity_id": entity, **data})
    assert s == 200, (domain, service, entity, s)


def setb(e, on):
    call("input_boolean", "turn_on" if on else "turn_off", e)


def until(e, want, timeout):
    t0 = time.time()
    while time.time() - t0 < timeout:
        if state(e) == want:
            return time.time() - t0
        time.sleep(0.5)
    return None


def notif_total():
    return int(float(state("counter.notif_total")))


def check(name, ok, detail=""):
    results.append((name, ok, detail))
    print(("PASS " if ok else "FAIL ") + name + (" -- " + detail if detail else ""), flush=True)


def reset():
    for e in ("smoke_alarm", "co_alarm", "water_leak", "egress_door_open", "egress_door_unlocked", "lock_jammed"):
        setb("input_boolean." + e, False)
    setb("input_boolean.main_water_valve_open", True)
    call("input_number", "set_value", "input_number.door_open_repeat_s", value=60)
    time.sleep(2)


def run():
    print("== unauthenticated / spoofed REST call is rejected")
    s, _ = http("POST", "/api/services/input_boolean/turn_off", {"entity_id": "input_boolean.egress_door_unlocked"}, auth=False)
    check("unauthenticated service call -> 401", s == 401, str(s))
    s, _ = http("POST", "/api/webhook/nonexistent", {"x": 1}, auth=False)
    check("unknown webhook id does not act (no unlock)", state("input_boolean.egress_door_unlocked") == "off", f"http {s}")

    print("== (1) smoke / CO -> egress unlock")
    reset()
    setb("input_boolean.smoke_alarm", True)
    dt = until("input_boolean.egress_door_unlocked", "on", 10)
    check("smoke alarm unlocks egress", dt is not None, f"{dt}s")
    check("unlock notification recorded", until("input_text.notif_last", "reflex_egress_unlocked", 15) is not None)
    print("   alarm active: relock must NOT happen after 50 s")
    time.sleep(50)
    check("no relock while alarm active", state("input_boolean.egress_door_unlocked") == "on")
    setb("input_boolean.smoke_alarm", False)
    reset()
    setb("input_boolean.co_alarm", True)
    dt = until("input_boolean.egress_door_unlocked", "on", 10)
    check("CO alarm unlocks egress", dt is not None, f"{dt}s")
    setb("input_boolean.co_alarm", False)
    # alarm cleared, door closed (contact off): relock 45 s after clear
    t0 = time.time()
    dt = until("input_boolean.egress_door_unlocked", "off", 70)
    check("relock 45 s after alarm clears (door closed)", dt is not None and 40 <= dt <= 55, f"{dt}s")

    print("== (2) leak -> valve closed")
    reset()
    setb("input_boolean.water_leak", True)
    dt = until("input_boolean.main_water_valve_open", "off", 10)
    check("leak closes main valve", dt is not None, f"{dt}s")
    check("valve-closed notification", until("input_text.notif_last", "reflex_leak_valve_closed", 15) is not None)

    print("== (3) relock after 45 s, door closed")
    reset()
    setb("input_boolean.egress_door_unlocked", True)
    t0 = time.time()
    time.sleep(35)
    check("still unlocked at ~35 s", state("input_boolean.egress_door_unlocked") == "on")
    dt = until("input_boolean.egress_door_unlocked", "off", 30)
    el = time.time() - t0
    check("relocked at 45 s (+/- 5)", dt is not None and 40 <= el <= 52, f"{el:.1f}s")

    print("== (4) door left open: no relock, escalation repeats, relock on close")
    reset()
    call("input_number", "set_value", "input_number.door_open_repeat_s", value=5)
    setb("input_boolean.egress_door_open", True)
    setb("input_boolean.egress_door_unlocked", True)
    n0 = notif_total()
    time.sleep(52)
    check("no relock while door open", state("input_boolean.egress_door_unlocked") == "on")
    check("left-open notification created", state("input_text.notif_last") == "reflex_door_left_open", state("input_text.notif_last"))
    time.sleep(12)
    n1 = notif_total()
    check("escalation repeats", n1 - n0 >= 2, f"{n1 - n0} notifications")
    setb("input_boolean.egress_door_open", False)
    dt = until("input_boolean.egress_door_unlocked", "off", 15)
    check("relock once door closes (after delay already elapsed)", dt is not None, f"{dt}s")
    time.sleep(6)
    n2 = notif_total(); time.sleep(8)
    check("escalation stops after close", notif_total() == n2)

    print("== (5) jammed lock: relock failure surfaced")
    reset()
    setb("input_boolean.lock_jammed", True)
    setb("input_boolean.egress_door_unlocked", True)
    time.sleep(1)
    dt = until("input_text.notif_last", "reflex_relock_failed", 70)
    check("jammed lock -> 'failed to relock' notification", dt is not None, f"{dt}s")
    check("lock still reports unlocked", state("input_boolean.egress_door_unlocked") == "on")
    setb("input_boolean.lock_jammed", False)

    print("== (6) HA restart while unlocked: relock re-armed")
    reset()
    setb("input_boolean.egress_door_unlocked", True)
    time.sleep(3)
    sh("docker", "restart", "-t", "30", NAME)
    t0 = time.time()
    wait_api(); login_refresh()
    dt = until("input_boolean.egress_door_unlocked", "on", 60)
    check("unlocked state restored after restart (still unlocked, relock pending)", dt is not None)
    dt = until("input_boolean.egress_door_unlocked", "off", 120)
    check("relock happens after HA restart", dt is not None, f"{time.time() - t0:.0f}s after restart began")

    print("== (7) leak/alarm already active at HA start")
    reset()
    setb("input_boolean.water_leak", True)
    time.sleep(2)
    setb("input_boolean.main_water_valve_open", True)  # valve reopened manually while leak flag still on
    time.sleep(1)
    sh("docker", "restart", "-t", "30", NAME)
    wait_api(); login_refresh()
    dt = until("input_boolean.main_water_valve_open", "off", 60)
    check("leak active at start closes valve on boot", dt is not None)


def main():
    cfg = tempfile.mkdtemp(prefix="cn-p0-03-cfg-")
    try:
        shutil.copytree(os.path.join(REPO, "deploy", "homeassistant"), cfg, dirs_exist_ok=True)
        shutil.copy(os.path.join(HERE, "stubs.yaml"), os.path.join(cfg, "packages", "zz_stubs.yaml"))
        os.chmod(cfg, 0o755)
        print("== check_config")
        r = sh("docker", "run", "--rm", "-v", f"{cfg}:/config", IMAGE, "python3", "-m", "homeassistant", "--script", "check_config", "-c", "/config", check=False)
        print(r.stdout[-1500:], r.stderr[-800:])
        if r.returncode != 0 or "Failed config" in r.stdout:
            print("check_config FAILED"); return 2
        sh("docker", "rm", "-f", NAME, check=False)
        sh("docker", "run", "-d", "--name", NAME, "-p", f"127.0.0.1:{PORT}:8123", "-v", f"{cfg}:/config", "-e", "TZ=UTC", IMAGE)
        wait_api()
        onboard()
        time.sleep(15)  # let integrations/automations finish loading
        run()
    finally:
        logs = sh("docker", "logs", "--tail", "400", NAME, check=False)
        errs = [l for l in (logs.stdout + logs.stderr).splitlines() if " ERROR " in l]
        print("HA ERROR log lines:", len(errs)); [print("  ", l[:200]) for l in errs[:10]]
        sh("docker", "rm", "-f", NAME, check=False)
        shutil.rmtree(cfg, ignore_errors=True)
    bad = [r for r in results if not r[1]]
    print(f"\n{len(results) - len(bad)}/{len(results)} checks passed")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())

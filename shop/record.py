"""Runs the shop, breaks it, and records what really happened.
usage: record.py OUT_DIR [scenario ...]   (needs podman; see README)"""
import http.server, json, os, random, re, subprocess, sys, threading, time, urllib.error, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from scenarios import DECOYS, SCENARIOS

HERE = os.path.dirname(os.path.abspath(__file__))
HEALTHY, BROKEN = 20, 40     # seconds before and after the failure starts
PG = "faultline-shop-pg"
sh = lambda *a, **k: subprocess.run(a, capture_output=True, text=True, **k)
sql = lambda q, db="postgres": sh("podman", "exec", "-i", PG, "psql", "-U", "shop", "-v", "ON_ERROR_STOP=1", "-qAt", "-d", db, input=q)

def database():
    sh("podman", "rm", "-f", PG)
    r = sh("podman", "run", "-d", "--name", PG, "--network", "host", "-e", "PGPORT=55440", "-e", "POSTGRES_USER=shop",
           "-e", "POSTGRES_PASSWORD=shop", "-e", "POSTGRES_INITDB_ARGS=--auth-host=scram-sha-256",
           "docker.io/library/postgres:16-alpine", "-c", "max_connections=300", "-c", "fsync=off")
    if r.returncode: sys.exit(r.stderr)
    for _ in range(40):
        if sql("select 1").stdout.strip() == "1": break
        time.sleep(1)
    time.sleep(2)
    sql("CREATE DATABASE template_shop")
    r = sql("""
      CREATE TABLE products(id int PRIMARY KEY, name text, description text, price bigint, sold int DEFAULT 0);
      INSERT INTO products SELECT i, 'Product ' || i, repeat(md5(i::text) || ' ', 8), 100 + i % 900 FROM generate_series(1, 300000) i;
      CREATE INDEX products_name ON products(name text_pattern_ops);
      CREATE TABLE categories(id int PRIMARY KEY, name text, parent_id int);
      INSERT INTO categories VALUES (1,'Shoes',NULL),(2,'Running',1),(3,'Trail',2),(4,'Clothes',NULL),(5,'Jackets',4);
      CREATE TABLE orders(id bigserial PRIMARY KEY, number text UNIQUE, customer text, total bigint);
      CREATE SEQUENCE order_numbers START 5001;
      ANALYZE;""", "template_shop")
    if r.returncode: sys.exit(r.stderr)

def provider(port, state):
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        def log_message(self, *a): pass
        def do_GET(self):
            mode, code, body = state["provider"], 200, {"paymentId": "pay_%06d" % random.randrange(10**6), "status": "ok"}
            if self.headers.get("X-Api-Key") != "key-2026": code, body = 401, {"error": "key_expired", "message": "This API key is no longer valid"}
            elif mode == "503": code, body = 503, {"error": "service_unavailable"}
            elif mode == "newformat": body = {"payment": {"id": body["paymentId"]}, "status": "ok"}
            time.sleep(4 if mode == "slow" else .08)
            data = json.dumps(body).encode()
            try:
                self.send_response(code); self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)
            except OSError: pass
    class Server(http.server.ThreadingHTTPServer): daemon_threads = True; request_queue_size = 256
    s = Server(("127.0.0.1", port), Handler); threading.Thread(target=s.serve_forever, daemon=True).start(); return s

def record(name, slot):
    title, symptom, category, change, opts, decoys = SCENARIOS[name]
    port, pay, metrics, db, box = 18100 + slot * 2, 18101 + slot * 2, 18300 + slot, "shop_" + name.replace("-", "_"), "faultline-shop-" + name
    sql(f"CREATE DATABASE {db} TEMPLATE template_shop")
    state = {"provider": "ok"}; server = provider(pay, state)
    rnd, base = random.Random(name), f"http://127.0.0.1:{port}"
    lines, samples, stop, load = [], [], threading.Event(), [1]
    paused, open_requests, lock = threading.Event(), [0], threading.Lock()

    def start(broken):
        env = {"PORT": port, "METRICS_PORT": metrics, "DB_URL": f"jdbc:postgresql://localhost:55440/{db}", "PAYMENT_URL": f"http://localhost:{pay}", "INVOICE_DIR": "/data/invoices",
               "FAULT": name if broken and change else "none", "TZ": "Asia/Kolkata", **(opts.get("env", {}) if broken else {})}
        if broken and opts.get("badurl"): env["PAYMENT_URL"] = f"http://localhost:{pay + 1000}"
        args = ["podman", "run", "--rm", "--name", box, "--network", "host", "--memory", "420m", "--cpus", "2", "--security-opt", "label=disable",
                "--tmpfs", f"/data:size={opts.get('tmpfs', '200m')},mode=1777", "-v", f"{HERE}/target/shop.jar:/shop.jar:ro"]
        for k, v in env.items(): args += ["-e", f"{k}={v}"]
        p = subprocess.Popen(args + ["docker.io/library/eclipse-temurin:21-jre-alpine", "java", "-Xmx170m", "-jar", "/shop.jar"],
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        def read():
            for line in p.stdout: lines.append((time.time(), line.rstrip()))
        t = threading.Thread(target=read, daemon=True); t.start()
        for _ in range(60):
            try: urllib.request.urlopen(f"http://127.0.0.1:{metrics}/actuator/health", timeout=2); break
            except Exception: time.sleep(.5)
        # Warm up before taking traffic, as a careful release does. A cold start causes timeouts that have nothing to do with the failure.
        with ThreadPoolExecutor(4) as warm:
            for i in range(160): warm.submit(lambda: urllib.request.urlopen(base + "/products/search?q=none", timeout=8).read())
        return p, t

    def call():
        r = rnd.random()
        if r < .5:
            items = [rnd.randrange(1, 60) for _ in range(rnd.choice([1, 2, 4, 6]))]
            body = {"customer": rnd.choice(["asha", "vikram", "neel", "tara", "ishaan", "zoya"]), "coupon": rnd.choice([None, None, "SAVE10", "HELLO"]), "items": list(dict.fromkeys(items))}
            req = urllib.request.Request(base + "/orders", json.dumps(body).encode(), {"Content-Type": "application/json"})
        elif r < .85: req = base + "/products/search?q=" + urllib.parse.quote(f"Product {rnd.randrange(1000)}")
        elif r < .988: req = base + f"/categories/{rnd.choice([1, 2, 3, 4, 5, 5, 3, 77])}/path"
        else: req = base + f"/reports/daily?day={rnd.randrange(1, 30)}"
        t = time.time(); ok = True
        with lock: open_requests[0] += 1
        try: urllib.request.urlopen(req, timeout=8).read()
        except urllib.error.HTTPError as e: ok = e.code < 500; e.read()
        except Exception: ok = False
        with lock: open_requests[0] -= 1
        samples.append((time.time(), time.time() - t, ok))

    def visitor(i):
        time.sleep(i % 30 / 15)   # arrive one after another
        while not stop.is_set():
            if paused.is_set() or i >= 30 * load[0]: time.sleep(.1); continue
            call(); time.sleep(.35 * rnd.random() if load[0] == 1 else .05)

    def gauge(metric, tag=""):
        try: return json.load(urllib.request.urlopen(f"http://127.0.0.1:{metrics}/actuator/metrics/{metric}{tag}", timeout=1))["measurements"][0]["value"]
        except Exception: return None

    process, reader = start(False)
    for _ in range(40): call()   # a few of every kind of request
    time.sleep(1); lines.clear(); samples.clear()
    begin, series = time.time(), {}
    def watch():
        n = 0
        while not stop.is_set():
            n += 1
            time.sleep(max(0, begin + n * 3 - time.time()))
            if paused.is_set() or stop.is_set(): continue
            at = round(time.time() - begin)
            put = lambda k, v: series.setdefault(k, []).append([at, None if v is None else round(v, 1)])
            put("open_requests", open_requests[0])   # what a load balancer in front of the shop would see
            for key, metric, tag, scale in [("heap_used_mb", "jvm.memory.used", "?tag=area:heap", 1 / 2**20), ("heap_max_mb", "jvm.memory.max", "?tag=area:heap", 1 / 2**20), ("db_connections_active", "hikaricp.connections.active", "", 1),
                    ("db_connections_waiting", "hikaricp.connections.pending", "", 1), ("db_connections_max", "hikaricp.connections.max", "", 1),
                    ("web_threads_busy", "tomcat.threads.busy", "", 1), ("web_threads_max", "tomcat.threads.config.max", "", 1), ("cpu_percent", "process.cpu.usage", "", 100)]:
                v = gauge(metric, tag); put(key, None if v is None else v * scale)
    for i in range(30 * opts.get("load", 1)): threading.Thread(target=visitor, args=(i,), daemon=True).start()
    threading.Thread(target=watch, daemon=True).start()
    time.sleep(HEALTHY)
    if change:
        paused.set(); time.sleep(.6)   # a release takes the shop out of traffic first
        sh("podman", "stop", "-t", "3", box); process.wait(); process, reader = start(True); paused.clear()
    else:
        state["provider"] = opts.get("provider", "ok"); load[0] = opts.get("load", 1)
    broke = time.time() - begin
    time.sleep(BROKEN); stop.set(); end = time.time()
    sh("podman", "rm", "-f", "-t", "0", box); reader.join(5); server.shutdown(); time.sleep(1)
    sql(f"DROP DATABASE {db} WITH (FORCE)")

    # What visitors saw, in exact windows of three seconds. The restart itself is left out.
    down = (HEALTHY, broke) if change else (0, 0)
    for at in range(3, int(end - begin) + 1, 3):
        if at > down[0] and at - 3 < down[1]: continue
        window = [s for s in samples if begin + at - 3 < s[0] <= begin + at]
        put = lambda k, v: series.setdefault(k, []).append([at, None if v is None else round(v, 1)])
        put("requests_per_second", len(window) / 3)
        put("error_rate_percent", 100 * sum(not s[2] for s in window) / len(window) if window else None)
        put("response_time_p95_ms", 1000 * sorted(s[1] for s in window)[int(len(window) * .95)] if window else None)

    # Group stack traces with their message, then thin out repeats: a real log has thousands of near-identical lines.
    groups = []
    for t, line in lines:
        if t > end: break
        if re.match(r"\d\d:\d\d:\d\d\.\d{3} ", line) or not groups: groups.append([line])
        elif len(groups[-1]) < 40 and line.strip(): groups[-1].append(line)
    seen, log = {}, []
    for g in groups:
        about = [l for l in g if not l[:1].isspace()]   # the message and its exceptions, without the "at ..." lines
        kind = re.sub(r"\[[^\]]*\]|@[0-9a-f]+|\d+|by \w+|pay_\w+", "#", "\n".join(about)[13:]); n = seen[kind] = seen.get(kind, 0) + 1
        if n <= 6 or n % (40 if " INFO " in g[0] else 25) == 0: log += g if n <= 2 else about
    # Numbers that only exist because of the recording set-up are replaced by what a real one would show.
    clean = lambda s: s.replace(f"localhost:{pay + 1000}", "payments.internal:8128").replace(f"localhost:{pay}", "payments.internal:8182").replace("localhost:55440", "db.internal:5432").replace(db, "shop").replace(str(port), "8080")
    rnd2 = random.Random(name + "changes")
    changes = [(*DECOYS[d], False) for d in decoys] + ([(*change, True)] if change else [])
    rnd2.shuffle(changes)
    ids = rnd2.sample(range(200, 990), len(changes)); ids.sort()
    out = {"id": name, "title": title, "symptom": symptom, "failureStartsAtSecond": round(broke), "releasedDuringIncident": bool(change),
           "changes": [{"id": f"PR-{i}", "title": c[0], "author": c[1], "diff": c[2]} for i, c in zip(ids, changes)],
           "metrics": series, "log": [clean(x)[:400] for x in log],
           "answer": {"category": category, "changeId": next((f"PR-{i}" for i, c in zip(ids, changes) if c[3]), None)}}
    json.dump(out, open(f"{sys.argv[1]}/{name}.json", "w"), indent=1)
    late = [s for s in samples if s[0] > begin + broke + 5 and s[0] < end]
    early = [s for s in samples if s[0] < begin + HEALTHY]
    pc = lambda x: 100 * sum(not s[2] for s in x) / max(1, len(x)); p95 = lambda x: sorted(s[1] for s in x)[int(len(x) * .95)] * 1000 if x else -1
    print(f"{name:17} before: {len(early)/HEALTHY:4.0f}/s {pc(early):3.0f}% err p95 {p95(early):5.0f} ms | after: {pc(late):3.0f}% err p95 {p95(late):5.0f} ms | {len(log)} log lines", flush=True)

if __name__ == "__main__":
    os.makedirs(sys.argv[1], exist_ok=True); names = sys.argv[2:] or list(SCENARIOS); database()
    alone = [n for n in names if n in ("slow-query", "traffic")]   # these load the shared database
    with ThreadPoolExecutor(5) as pool:
        for job in [pool.submit(record, n, i) for i, n in enumerate(names) if n not in alone]: job.result()
    for n in alone: record(n, 30)
    sh("podman", "rm", "-f", PG)

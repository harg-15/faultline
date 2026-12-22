# The shop that gets broken

A small Spring Boot shop with products, orders, payments and reports. It exists only to fail in realistic ways, so Faultline has real logs and metrics to work with.

- `scenarios.py` lists the 20 failures. For each one it has the right answer and the harmless changes that are mixed in.
- `record.py` starts the shop in a container, sends it normal traffic for 20 seconds, breaks it, and records 40 more seconds.

```bash
mvn package
python3 record.py recordings             # all 20, about 7 minutes
python3 record.py recordings leak disk   # only some of them
```

It needs Podman and Python 3. To use new recordings in Faultline, copy them to `src/main/resources/incidents`.

Two things are simplified. The change texts are written by hand to match what each failure does in the code. And repeated log lines are thinned out, because the full logs have thousands of nearly identical lines.

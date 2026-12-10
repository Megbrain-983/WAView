"""Repeatable host SQLite timing for WAView's production query strings."""

import math
import re
import sqlite3
import statistics
import sys
import time
from pathlib import Path


lines = Path(sys.argv[1]).read_text().splitlines()
queries = [line for line in lines if line.startswith(("WITH ", "SELECT "))]
source = Path("android/src/dev/waview/app/MessageStore.java").read_text()
schema = source.split('db.execSQL("CREATE TABLE previews (', 1)[1].split(");", 1)[0]
ddl = "CREATE TABLE previews (" + "".join(re.findall(r'"([^"\n]*)"', '"' + schema))
indexes = [line for line in lines if line.startswith("CREATE INDEX")]


def measure(db, sql, args):
    db.execute(sql, args).fetchall()
    samples = []
    for _ in range(20):
        started = time.perf_counter()
        db.execute(sql, args).fetchall()
        samples.append((time.perf_counter() - started) * 1000)
    samples.sort()
    return f"p50={statistics.median(samples):.2f}ms p95={samples[math.ceil(len(samples) * .95)-1]:.2f}ms"


print(f"Host SQLite {sqlite3.sqlite_version}, 20 warm runs per query")
with sqlite3.connect(":memory:") as probe:
    try:
        probe.execute("CREATE VIRTUAL TABLE full_text USING fts5(body, tokenize='trigram')")
    except sqlite3.OperationalError:
        print("Host FTS5 trigram tokenizer unavailable")
    else:
        probe.execute("INSERT INTO full_text VALUES ('needle')")
        assert probe.execute("SELECT count(*) FROM full_text WHERE body MATCH 'eed'").fetchone() == (1,)
        assert probe.execute("SELECT count(*) FROM full_text WHERE body MATCH 'ee'").fetchone() == (0,)
        assert probe.execute("SELECT count(*) FROM full_text WHERE instr(body,'ee')>0").fetchone() == (1,)
        print("FTS5 trigram finds a three-character substring but misses a two-character substring")

for count in (10_000, 100_000):
    db = sqlite3.connect(":memory:")
    db.execute(ddl)
    db.execute("CREATE INDEX previews_time ON previews(message_time DESC, id DESC)")
    for index in indexes:
        db.execute(index)
    db.executemany(
        "INSERT INTO previews(notification_key, package_name, chat, sender, body, message_time, captured_at)"
        " VALUES (?,?,?,?,?,?,?)",
        (("com.whatsapp:large" if i % 2 == 0 else f"com.whatsapp:chat-{i % 2003}",
          "com.whatsapp", "Synthetic chat", "Synthetic sender",
          ("A searchable needle fragment " if i % 17 == 0 else "Synthetic body ") + str(i),
          i // 4, i // 4) for i in range(count)),
    )
    db.execute("ANALYZE")
    history = ("notification", "com.whatsapp", "com.whatsapp:large", "")
    workloads = [
        ("Home", queries[0], (100,)),
        ("Search", queries[1], ("needle", "needle", "needle", 100)),
        ("First history page", queries[2], (*history, 100)),
    ]
    depth = count * 45 // 100
    if len(queries) > 12:
        anchor = db.execute(
            "SELECT message_time,id FROM previews WHERE notification_key=?"
            " ORDER BY message_time DESC,id DESC LIMIT 1 OFFSET ?", (history[2], depth - 1)
        ).fetchone()
        workloads.append(("Deep history page", queries[12], (*history, *anchor, 100)))
    else:
        workloads.append(("Deep history load more", queries[2], (*history, depth + 100)))
    for label, sql, args in workloads:
        print(f"{count:>6} {label:.<25} {measure(db, sql, args)}")
    if len(queries) > 12:
        paged = db.execute(queries[2], (*history, 100)).fetchall()
        keys = [row[-1] for row in paged]
        while paged:
            last = paged[-1]
            paged = db.execute(queries[12], (*history, last[5], last[-1], 100)).fetchall()
            keys.extend(row[-1] for row in paged)
        assert keys == list(range(count - 1, 0, -2)), "History paging skipped or duplicated rows"
        print(f"{count:>6} Preserved all {len(keys)} large-conversation rows in order")
    db.close()

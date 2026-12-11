"""Exercise the APK's query strings against synthetic previews, without a phone."""
import re
import sqlite3
import sys
from pathlib import Path

lines = Path(sys.argv[1]).read_text().splitlines()
(home, search, history, search_history, media, photos, videos, other, storage,
 test_text, test_photos, confirm_photo, history_next, search_history_next, search_next, media_next,
 home_next, search_common, search_common_next) = (
    line for line in lines if line.startswith(("WITH ", "SELECT ")))
store = Path("android/src/dev/waview/app/MessageStore.java").read_text()
schema = store.split('db.execSQL("CREATE TABLE previews (', 1)[1].split(");", 1)[0]
ddl = "CREATE TABLE previews (" + "".join(re.findall(r'"([^"\n]*)"', '"' + schema))
db = sqlite3.connect(":memory:")
db.execute(ddl)
for line in lines:
    if line.startswith("CREATE INDEX"):
        db.execute(line)


def preview(key, app, chat, body, timestamp, sender="Ada", source="notification",
            path=None, mime=None, captured=None):
    db.execute("""
        INSERT INTO previews (notification_key, package_name, chat, sender, body, message_time,
                              captured_at, source, media_path, media_mime)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    """, (key, app, chat, sender, body, timestamp, timestamp if captured is None else captured,
          source, path, mime))


preview("com.whatsapp:room", "com.whatsapp", "Old name", "Old needle", 1)
preview("com.whatsapp:room", "com.whatsapp", "Team", "Newest", 2, sender="Ben",
        mime="image/jpeg")
preview("com.whatsapp.w4b:room", "com.whatsapp.w4b", "Team", "Business", 3)
preview("reused-tag", "com.whatsapp", "Fallback one", "First fallback", 4)
preview("reused-tag", "com.whatsapp", "Fallback two", "Second fallback", 5)
digest = "import:" + "a" * 64
preview(digest + ":0", "import", "Team", "Imported older", 6, source="import")
preview(digest + ":1", "import", "Team", "Imported newest", 7, source="import")
preview("archive:key", "archive", "WhatsApp media archive", "photo.jpg", 8,
        source="archive", path="/fake/photo", mime="image/jpeg")
preview("import:old", "import", "Old import", "Legacy first", 9, source="import")
preview("import:old", "import", "Old import", "Legacy second", 10, source="import")

rows = db.execute(home, (25,)).fetchall()
assert len(rows) == 6
assert {row[1] for row in rows if row[4] == "Team"} == {"com.whatsapp", "com.whatsapp.w4b", "import"}
assert {row[4] for row in rows if row[2] == "reused-tag"} == {"Fallback one", "Fallback two"}
assert all(row[0] != "archive" for row in rows)
matched = db.execute(search, ("NEEDLE", "NEEDLE", "NEEDLE", 25)).fetchall()
assert len(matched) == 1 and matched[0][6] == "Newest"
assert len(db.execute(search, ("Ben", "Ben", "Ben", 25)).fetchall()) == 1
assert db.execute(search, ("absent", "absent", "absent", 25)).fetchall() == []
identity = matched[0][:4]
assert [row[4] for row in db.execute(history, (*identity, 25))] == ["Newest", "Old needle"]
assert [row[4] for row in db.execute(search_history, (*identity, "NEEDLE", "NEEDLE", "NEEDLE", 25))] == [
    "Old needle"
]
assert [row[4] for row in db.execute(history, ("import", "import", digest, "", 25))] == [
    "Imported newest", "Imported older"
]
files = db.execute(media).fetchall()
assert [(row[4], row[7] is not None) for row in files] == [("photo.jpg", True), ("Newest", False)]
assert db.execute(storage).fetchone() == (9, 1, 5)
preview("clip-key", "archive", "Archive", "movie", 11, source="archive", mime="video/mp4")
preview("document-key", "archive", "Archive", "document", 12, source="archive", path="/fake/pdf")
assert [row[4] for row in db.execute(photos)] == ["photo.jpg", "Newest"]
assert [row[4] for row in db.execute(videos)] == ["movie"]
assert [row[4] for row in db.execute(other)] == ["document"]
print("Dashboard queries passed: conversation identity, search, history, media types, and storage totals")

phrase = "WAView test 186CC23A"
preview("old-test", "com.whatsapp", "Team", phrase, 19)
preview("zip-test", "import", phrase, phrase, 21, source="import", path="/fake/import", mime="image/jpeg")
preview("different-app", "example.app", "Team", phrase, 21)
preview("sender-only", "com.whatsapp", phrase, "Hello", 21, sender=phrase)
assert db.execute(test_text, ("20", phrase)).fetchone() is None
preview("test-text", "com.whatsapp.w4b", "Team", "Reply: " + phrase.lower(), 22)
assert db.execute(test_text, ("20", phrase)).fetchone() == (1,)
preview("test-thumbnail", "com.whatsapp", "Team", "[Photo]", 21, path="/fake/thumbnail", mime="image/jpeg")
preview("test-missing", "archive", "Archive", "missing.jpg", 21, source="archive", mime="image/jpeg")
preview("test-video", "archive", "Archive", "movie.mp4", 21, source="archive", path="/fake/video", mime="video/mp4")
assert db.execute(test_photos, ("20",)).fetchall() == []
preview("test-photo", "archive", "Archive", "new.jpg", 18, source="archive",
        path="/fake/photo", mime="image/jpeg", captured=23)
assert [row[0] for row in db.execute(test_photos, ("20",))] == ["test-photo"]
assert db.execute(confirm_photo, ("20", "test-thumbnail")).fetchone() is None
assert db.execute(confirm_photo, ("20", "test-photo")).fetchone()[0] == "test-photo"
print("Setup checks passed: permission states, fresh notification text, and archive-only photo matching")

preview("com.whatsapp:room", "com.whatsapp", "Team", "Needle tie", 2)
preview("com.whatsapp:room2", "com.whatsapp", "Team", "Needle in other room", 2,
        mime="video/mp4")
query = ("needle",) * 3
first = db.execute(search, (*query, 1)).fetchone()
second = db.execute(search_next, (*query, *first[-2:], 1)).fetchone()
assert (first[2], second[2]) == ("com.whatsapp:room2", "com.whatsapp:room")
assert db.execute(search_next, (*query, *second[-2:], 1)).fetchone() is None
initial = db.execute(history, (*identity, 1)).fetchone()
assert initial[4] == "Needle tie"
remaining = db.execute(history_next, (*identity, initial[5], initial[-1], 20)).fetchall()
assert [row[4] for row in remaining] == ["Newest", "Old needle"]
assert [row[4] for row in db.execute(search_history_next,
        (*identity, *query, initial[5], initial[-1], 20))] == ["Old needle"]
gallery = db.execute(media).fetchall()
assert gallery[1:] == db.execute(media_next, (gallery[0][5], gallery[0][-1])).fetchall()
home_order = db.execute(home, (100,)).fetchall()
paged = []
while len(paged) < len(home_order):
    page = db.execute(home_next, (*paged[-1][-2:], 2)).fetchall() if paged else db.execute(home, (2,)).fetchall()
    assert page, "Home pagination stopped early"
    paged.extend(page)
assert paged == home_order
assert db.execute(home_next, (*paged[-1][-2:], 2)).fetchall() == []
assert len({row[:4] for row in paged}) == len(paged), "An older preview repeated a conversation"
assert db.execute(search, ("ee", "ee", "ee", 10)).fetchall() == db.execute(search, (*query, 10)).fetchall()
preview("com.whatsapp:wild", "com.whatsapp", "Symbols", "Exactly 5%_ saved", 24)
assert [row[2] for row in db.execute(search, ("%_", "%_", "%_", 10))] == ["com.whatsapp:wild"]
for text in ("needle", "absent", "ee", "%_", "team", "SENDER"):
    args = (text,) * 3
    expected = db.execute(search, (*args, 100)).fetchall()
    assert db.execute(search_common, (*args, 100)).fetchall() == expected
    if expected:
        anchor = expected[0][-2:]
        assert db.execute(search_common_next, (*args, *anchor, 100)).fetchall() == expected[1:]
print("Cursor paging passed: timestamp ties, Home, both search plans, history and gallery")

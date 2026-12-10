#!/usr/bin/env python3
"""Read an explicit JSONL export from WAView using Python's standard library."""
import argparse
import json
import sys
from datetime import datetime


def safe_text(value):
    return "".join(
        char if char.isprintable() else " "
        for char in str(value)
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", help="Path to your exported JSONL file")
    parser.add_argument("--search", default="", help="Match chat, sender or text")
    parser.add_argument("--limit", default=30, type=int, help="Maximum matches (0 = all)")
    args = parser.parse_args()
    if args.limit < 0:
        parser.error("--limit must be non-negative")

    needle = args.search.casefold()
    matched = 0
    try:
        with open(args.file, encoding="utf-8") as stream:
            for line in stream:
                if not line.strip():
                    continue
                row = json.loads(line)
                fields = [row["chat"], row["sender"], row["text"]]
                if not any(needle in field.casefold() for field in fields):
                    continue
                date = datetime.fromtimestamp(row["message_time_ms"] / 1000).strftime(
                    "%Y-%m-%d %H:%M"
                )
                chat = safe_text(row["chat"])
                sender = safe_text(row["sender"])
                print(f"{date}  {chat}" + (f" / {sender}" if sender != chat else ""))
                print(f"  {safe_text(row['text'])}")
                if row.get("media_available"):
                    print(f"  [Media: {safe_text(row.get('media_mime') or 'attachment')}]")
                elif row.get("media_mime"):
                    print(f"  [Media unavailable: {safe_text(row['media_mime'])}]")
                print()
                matched += 1
                if args.limit and matched >= args.limit:
                    break
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"Could not read export: {error}", file=sys.stderr)
        return 1
    if not matched:
        print("No matching previews.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

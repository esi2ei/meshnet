#!/usr/bin/env python3
"""Execute the exact v7 progress SQL against SQLite without Android dependencies."""
from __future__ import annotations

import sqlite3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
QUEUE = ROOT / "mobile/app/src/main/java/com/meshnet/app/MeshQueueStore.kt"
OUTBOX = ROOT / "roadmap-scaffold/P0/MSG-01/sender/SqliteAtomicGroupOutbox.kt"


def triple_before(source: str, position: int) -> str:
    start = source.rfind('"""', 0, position)
    end = source.index('""".trimIndent()', position)
    if start < 0:
        raise ValueError("opening Kotlin triple quote not found before marker")
    return source[start + 3 : end]

def triple_after_marker(source: str, position: int) -> str:
    start = source.index('"""', position)
    end = source.index('""".trimIndent()', start + 3)
    return source[start + 3 : end]


def main() -> None:
    queue_source = QUEUE.read_text(encoding="utf-8")
    outbox_source = OUTBOX.read_text(encoding="utf-8")
    db = sqlite3.connect(":memory:")

    for table in ("v7_group_outbox", "v7_group_recipients", "v7_group_receipt_events"):
        marker = f"CREATE TABLE IF NOT EXISTS {table}"
        pos = queue_source.index(marker)
        db.execute(triple_before(queue_source, pos))

    summary_marker = "val summaries = db.rawQuery("
    summary_pos = outbox_source.index(summary_marker)
    summary_sql = triple_after_marker(outbox_source, summary_pos)
    summary_sql = "\n".join(line.strip() for line in summary_sql.splitlines())

    cancel_marker = '"group_id = ? AND message_id = ? AND status = ? AND attempts = 0 AND expires_at > ?"'
    if cancel_marker not in outbox_source:
        raise AssertionError("cancellation must require OPEN, attempts=0 and unexpired message")

    group_a = "a" * 64
    group_b = "c" * 64
    db.execute(
        "INSERT INTO v7_group_outbox(message_id,group_id,frame,snapshot_payload,snapshot_signature,snapshot_digest,created_at,expires_at,attempts,status) VALUES(?,?,?,?,?,?,?,?,?,?)",
        ("msg-partial", group_a, b"f", b"s", b"sig", "b" * 64, 1000, 900000, 1, "OPEN"),
    )
    db.executemany(
        "INSERT INTO v7_group_recipients(message_id,member_id,expected_public_key,highest_receipt_type,highest_receipt_at) VALUES(?,?,?,?,?)",
        [("msg-partial", "peer-a", "key-a", "READ", 2000), ("msg-partial", "peer-b", "key-b", None, None)],
    )
    db.execute(
        "INSERT INTO v7_group_outbox(message_id,group_id,frame,snapshot_payload,snapshot_signature,snapshot_digest,created_at,expires_at,attempts,status) VALUES(?,?,?,?,?,?,?,?,?,?)",
        ("msg-queued", group_a, b"f2", b"s2", b"sig2", "d" * 64, 1100, 900000, 0, "OPEN"),
    )
    db.executemany(
        "INSERT INTO v7_group_recipients(message_id,member_id,expected_public_key) VALUES(?,?,?)",
        [("msg-queued", "peer-a", "key-a"), ("msg-queued", "peer-b", "key-b")],
    )
    db.execute(
        "INSERT INTO v7_group_outbox(message_id,group_id,frame,snapshot_payload,snapshot_signature,snapshot_digest,created_at,expires_at,attempts,status) VALUES(?,?,?,?,?,?,?,?,?,?)",
        ("msg-other-group", group_b, b"f3", b"s3", b"sig3", "e" * 64, 1200, 900000, 0, "OPEN"),
    )
    db.execute(
        "INSERT INTO v7_group_outbox(message_id,group_id,frame,snapshot_payload,snapshot_signature,snapshot_digest,created_at,expires_at,attempts,status) VALUES(?,?,?,?,?,?,?,?,?,?)",
        ("msg-expired", group_a, b"f4", b"s4", b"sig4", "f" * 64, 1300, 2000, 1, "OPEN"),
    )
    db.executemany(
        "INSERT INTO v7_group_recipients(message_id,member_id,expected_public_key,highest_receipt_type,highest_receipt_at) VALUES(?,?,?,?,?)",
        [("msg-expired", "peer-a", "key-a", "DELIVERED", 1500), ("msg-expired", "peer-b", "key-b", None, None)],
    )
    expiry_guard = '"group_id = ? AND status = ? AND expires_at <= ?"'
    if expiry_guard not in outbox_source:
        raise AssertionError("expiry projection must update only this group's OPEN, expired rows")
    db.execute("UPDATE v7_group_outbox SET status='EXPIRED' WHERE group_id=? AND status='OPEN' AND expires_at<=?", (group_a, 3000))

    rows = db.execute(summary_sql, (group_a, "50")).fetchall()
    by_id = {r[0]: r for r in rows}
    partial = by_id["msg-partial"]
    assert partial == ("msg-partial", "OPEN", 1000, 900000, 1, 2, 1, 1, 1), partial
    queued = by_id["msg-queued"]
    assert queued == ("msg-queued", "OPEN", 1100, 900000, 0, 2, 0, 0, 0), queued
    expired = by_id["msg-expired"]
    assert expired == ("msg-expired", "EXPIRED", 1300, 2000, 1, 2, 1, 1, 0), expired
    assert "msg-other-group" not in by_id, "group-scoped query leaked another group's message"

    members = db.execute(
        "SELECT member_id, highest_receipt_type, highest_receipt_at FROM v7_group_recipients WHERE message_id=? ORDER BY member_id",
        ("msg-partial",),
    ).fetchall()
    assert members == [("peer-a", "READ", 2000), ("peer-b", None, None)], members

    cancel = "UPDATE v7_group_outbox SET status='CANCELLED',completed_at=? WHERE group_id=? AND message_id=? AND status='OPEN' AND attempts=0 AND expires_at>?"
    assert db.execute(cancel, (3000, group_a, "msg-partial", 3000)).rowcount == 0
    assert db.execute(cancel, (3000, group_a, "msg-queued", 3000)).rowcount == 1
    assert db.execute("SELECT status FROM v7_group_outbox WHERE message_id='msg-queued'").fetchone()[0] == "CANCELLED"
    print("PASS: v7 progress aggregation, group isolation, ACCEPTED/DELIVERED/READ counters, expiry retention and pre-dispatch cancellation predicates")


if __name__ == "__main__":
    main()

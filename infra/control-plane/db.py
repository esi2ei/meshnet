"""Small DB adapter: SQLite for local tests; PostgreSQL for deployed infrastructure."""
from __future__ import annotations

import os
import sqlite3
from contextlib import contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parent


class Database:
    def __init__(self, url: str | None = None):
        self.url = url or os.environ.get("DATABASE_URL", f"sqlite:///{ROOT / 'data' / 'meshnet-control-plane.sqlite3'}")
        self.postgres = self.url.startswith(("postgres://", "postgresql://"))
        if not self.postgres and not self.url.startswith("sqlite:///"):
            raise ValueError("DATABASE_URL must use postgresql:// or sqlite:///")
        self.sqlite_path = self.url[len("sqlite:///"):] if not self.postgres else None
        if self.sqlite_path and self.sqlite_path != ":memory:":
            Path(self.sqlite_path).parent.mkdir(parents=True, exist_ok=True)

    def _connect(self):
        if self.postgres:
            try:
                import psycopg
                from psycopg.rows import dict_row
            except ImportError as exc:
                raise RuntimeError("PostgreSQL mode needs psycopg; install infra/control-plane/requirements.txt") from exc
            return psycopg.connect(self.url, row_factory=dict_row)
        conn = sqlite3.connect(self.sqlite_path, timeout=15, isolation_level=None, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys=ON")
        conn.execute("PRAGMA busy_timeout=15000")
        if self.sqlite_path != ":memory:":
            conn.execute("PRAGMA journal_mode=WAL")
        return conn

    def _sql(self, sql: str) -> str:
        return sql.replace("?", "%s") if self.postgres else sql

    @contextmanager
    def session(self, write: bool = False):
        conn = self._connect()
        try:
            if not self.postgres:
                conn.execute("BEGIN IMMEDIATE" if write else "BEGIN")
            else:
                conn.execute("BEGIN")
            yield conn
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()

    def execute(self, conn, sql: str, params=()):
        return conn.execute(self._sql(sql), params)

    def fetchone(self, conn, sql: str, params=()):
        row = self.execute(conn, sql, params).fetchone()
        return dict(row) if row is not None and not isinstance(row, dict) else row

    def fetchall(self, conn, sql: str, params=()):
        rows = self.execute(conn, sql, params).fetchall()
        return [dict(row) if not isinstance(row, dict) else row for row in rows]

    def initialize(self):
        schema = ROOT / ("schema.postgres.sql" if self.postgres else "schema.sqlite.sql")
        sql = schema.read_text(encoding="utf-8")
        conn = self._connect()
        try:
            if self.postgres:
                try:
                    for statement in sql.split(";"):
                        if statement.strip():
                            conn.execute(statement)
                    conn.commit()
                except Exception:
                    conn.rollback()
                    raise
            else:
                conn.executescript(sql)
        finally:
            # sqlite3.Connection.__exit__ commits/rolls back but does not close the handle.
            conn.close()
        # Idempotent additive migrations for E2EE identity fingerprints and OTK signatures.
        # Legacy unsigned one-time keys remain unusable; they are never silently trusted.
        if self.postgres:
            with self.session(write=True) as migration_conn:
                self.execute(migration_conn,
                    "ALTER TABLE signed_prekeys ADD COLUMN IF NOT EXISTS ed25519_public_key_b64 TEXT")
                self.execute(migration_conn,
                    "ALTER TABLE one_time_prekeys ADD COLUMN IF NOT EXISTS signature_b64 TEXT")
                self.execute(migration_conn,
                    "ALTER TABLE group_members ADD COLUMN IF NOT EXISTS joined_after_seq BIGINT NOT NULL DEFAULT 0")
                self.execute(migration_conn,
                    "INSERT INTO group_manager_records(group_id,manager_device_id,generation,state,suspended_at,updated_at) "
                    "SELECT group_id,device_id,0,'ACTIVE',NULL,joined_at FROM group_members WHERE role='manager' AND state='ACTIVE' "
                    "ON CONFLICT(group_id,manager_device_id) DO NOTHING")
                self.execute(migration_conn,
                    "INSERT INTO device_identity_roots(device_id,root_device_id,created_at,updated_at) "
                    "SELECT d.device_id,d.device_id,d.created_at,d.created_at FROM devices d "
                    "ON CONFLICT(device_id) DO NOTHING")
        else:
            migration_conn = self._connect()
            try:
                columns = {row["name"] for row in migration_conn.execute("PRAGMA table_info(signed_prekeys)").fetchall()}
                if "ed25519_public_key_b64" not in columns:
                    migration_conn.execute("ALTER TABLE signed_prekeys ADD COLUMN ed25519_public_key_b64 TEXT")
                otk_columns = {row["name"] for row in migration_conn.execute("PRAGMA table_info(one_time_prekeys)").fetchall()}
                if "signature_b64" not in otk_columns:
                    migration_conn.execute("ALTER TABLE one_time_prekeys ADD COLUMN signature_b64 TEXT")
                member_columns = {row["name"] for row in migration_conn.execute("PRAGMA table_info(group_members)").fetchall()}
                if "joined_after_seq" not in member_columns:
                    migration_conn.execute("ALTER TABLE group_members ADD COLUMN joined_after_seq INTEGER NOT NULL DEFAULT 0")
                migration_conn.execute(
                    "INSERT OR IGNORE INTO group_manager_records(group_id,manager_device_id,generation,state,suspended_at,updated_at) "
                    "SELECT group_id,device_id,0,'ACTIVE',NULL,joined_at FROM group_members WHERE role='manager' AND state='ACTIVE'"
                )
                migration_conn.execute(
                    "INSERT OR IGNORE INTO device_identity_roots(device_id,root_device_id,created_at,updated_at) "
                    "SELECT d.device_id,d.device_id,d.created_at,d.created_at FROM devices d"
                )
            finally:
                migration_conn.close()

"""SQLite WAL state store for paired devices, widget slots, and overrides."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import secrets
import sqlite3
import threading
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from .validator import canonical_json, validate_payload, validate_widget_id

def default_db_path() -> Path:
    explicit = os.environ.get("HERMES_WIDGET_DB")
    if explicit:
        return Path(explicit).expanduser()
    hermes_home = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).expanduser()
    return hermes_home / "widget" / "state.db"


DEFAULT_DB_PATH = default_db_path()

VALID_PUSH_MODES = frozenset({"widget", "background", "none"})
VALID_APNS_ENVS = frozenset({"sandbox", "production"})


def _hash_token(raw_token: str) -> str:
    return hashlib.sha256(raw_token.encode("utf-8")).hexdigest()


def _make_etag(revision: int, payload_json: str) -> str:
    digest = hashlib.sha256(payload_json.encode("utf-8")).hexdigest()[:16]
    return f'"{revision}-{digest}"'


@dataclass(frozen=True)
class DeviceRecord:
    device_id: str
    device_name: str
    platform: str
    os_version: str
    apns_token: str | None
    apns_environment: str
    push_mode: str
    active_slots: list[str]
    created_at: float
    last_seen_at: float

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "device_id": self.device_id,
            "device_name": self.device_name,
            "platform": self.platform,
            "os_version": self.os_version,
            "has_push_token": bool(self.apns_token),
            "apns_environment": self.apns_environment,
            "push_mode": self.push_mode,
            "active_slots": list(self.active_slots),
            "created_at": self.created_at,
            "last_seen_at": self.last_seen_at,
        }


@dataclass(frozen=True)
class WidgetRecord:
    widget_id: str
    device_id: str | None
    scope: str  # "shared" or "override"
    revision: int
    etag: str
    payload: dict[str, Any]
    updated_at: float

    def to_envelope(self) -> dict[str, Any]:
        return {
            "widget_id": self.widget_id,
            "device_id": self.device_id,
            "scope": self.scope,
            "revision": self.revision,
            "etag": self.etag,
            "updated_at": self.updated_at,
            "payload": self.payload,
        }


@dataclass(frozen=True)
class PairingResult:
    device: DeviceRecord
    bearer_token: str


class WidgetStoreError(ValueError):
    """Domain validation error raised by WidgetStore."""


class WidgetStore:
    """Thread-safe SQLite WAL store shared by Hermes tools, CLI, and API server."""

    def __init__(self, db_path: str | Path = DEFAULT_DB_PATH) -> None:
        self.db_path = Path(db_path).expanduser()
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.execute("PRAGMA busy_timeout=5000")
            self._conn.execute("PRAGMA foreign_keys=ON")
            self._migrate()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    def _migrate(self) -> None:
        self._conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS devices (
                device_id TEXT PRIMARY KEY,
                device_name TEXT NOT NULL,
                platform TEXT NOT NULL,
                os_version TEXT NOT NULL DEFAULT '',
                bearer_hash TEXT NOT NULL,
                apns_token TEXT,
                apns_environment TEXT NOT NULL DEFAULT 'sandbox',
                push_mode TEXT NOT NULL DEFAULT 'none',
                active_slots_json TEXT NOT NULL DEFAULT '[]',
                created_at REAL NOT NULL,
                last_seen_at REAL NOT NULL
            );

            CREATE TABLE IF NOT EXISTS pairing_tokens (
                token_hash TEXT PRIMARY KEY,
                label TEXT NOT NULL DEFAULT '',
                created_at REAL NOT NULL,
                expires_at REAL NOT NULL,
                used_at REAL,
                used_by_device_id TEXT
            );

            CREATE TABLE IF NOT EXISTS widget_slots (
                widget_id TEXT PRIMARY KEY,
                revision INTEGER NOT NULL,
                etag TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                updated_at REAL NOT NULL
            );

            CREATE TABLE IF NOT EXISTS slot_revisions (
                widget_id TEXT PRIMARY KEY,
                last_revision INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS widget_overrides (
                widget_id TEXT NOT NULL,
                device_id TEXT NOT NULL,
                revision INTEGER NOT NULL,
                etag TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                updated_at REAL NOT NULL,
                PRIMARY KEY (widget_id, device_id),
                FOREIGN KEY (device_id) REFERENCES devices(device_id) ON DELETE CASCADE
            );

            CREATE INDEX IF NOT EXISTS idx_devices_apns_token
                ON devices(apns_token) WHERE apns_token IS NOT NULL;
            """
        )
        self._conn.commit()

    def _row_to_device(self, row: sqlite3.Row) -> DeviceRecord:
        try:
            active_slots = json.loads(row["active_slots_json"])
            if not isinstance(active_slots, list):
                active_slots = []
        except json.JSONDecodeError:
            active_slots = []
        return DeviceRecord(
            device_id=row["device_id"],
            device_name=row["device_name"],
            platform=row["platform"],
            os_version=row["os_version"],
            apns_token=row["apns_token"],
            apns_environment=row["apns_environment"],
            push_mode=row["push_mode"],
            active_slots=[str(s) for s in active_slots],
            created_at=row["created_at"],
            last_seen_at=row["last_seen_at"],
        )

    # -- Pairing & Device Auth ----------------------------------------------

    def create_pairing_token(self, *, label: str = "", ttl_seconds: int = 600) -> tuple[str, float]:
        if ttl_seconds < 30 or ttl_seconds > 86_400:
            raise WidgetStoreError("ttl_seconds must be between 30 and 86400.")
        raw = f"hw_pair_{secrets.token_urlsafe(24)}"
        now = time.time()
        expires_at = now + ttl_seconds
        with self._lock:
            self._conn.execute(
                "INSERT INTO pairing_tokens (token_hash, label, created_at, expires_at) VALUES (?, ?, ?, ?)",
                (_hash_token(raw), label, now, expires_at),
            )
            self._conn.commit()
        return raw, expires_at

    def pair_device(
        self,
        *,
        pairing_token: str,
        device_name: str,
        platform: str,
        os_version: str = "",
        apns_environment: str = "sandbox",
        push_mode: str = "none",
        apns_token: str | None = None,
        active_slots: list[str] | None = None,
    ) -> PairingResult:
        if apns_environment not in VALID_APNS_ENVS:
            raise WidgetStoreError(f"Invalid apns_environment: {apns_environment!r}")
        if push_mode not in VALID_PUSH_MODES:
            raise WidgetStoreError(f"Invalid push_mode: {push_mode!r}")

        now = time.time()
        token_hash = _hash_token(pairing_token)
        device_id = f"dev_{secrets.token_hex(8)}"
        bearer_token = f"hw_dev_{secrets.token_urlsafe(32)}"
        slots_json = json.dumps(sorted(set(active_slots or [])))

        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE")
            try:
                row = self._conn.execute(
                    "SELECT token_hash, expires_at, used_at FROM pairing_tokens WHERE token_hash = ?",
                    (token_hash,),
                ).fetchone()
                if row is None:
                    raise WidgetStoreError("Invalid pairing token.")
                if row["used_at"] is not None:
                    raise WidgetStoreError("Pairing token has already been used.")
                if row["expires_at"] <= now:
                    raise WidgetStoreError("Pairing token has expired.")

                self._conn.execute(
                    """
                    INSERT INTO devices (
                        device_id, device_name, platform, os_version, bearer_hash,
                        apns_token, apns_environment, push_mode, active_slots_json,
                        created_at, last_seen_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        device_id,
                        device_name.strip() or "Apple Device",
                        platform.strip() or "unknown",
                        os_version.strip(),
                        _hash_token(bearer_token),
                        apns_token or None,
                        apns_environment,
                        push_mode,
                        slots_json,
                        now,
                        now,
                    ),
                )
                self._conn.execute(
                    "UPDATE pairing_tokens SET used_at = ?, used_by_device_id = ? WHERE token_hash = ?",
                    (now, device_id, token_hash),
                )
                self._conn.commit()
            except Exception:
                self._conn.rollback()
                raise

            dev_row = self._conn.execute(
                "SELECT * FROM devices WHERE device_id = ?", (device_id,)
            ).fetchone()
        assert dev_row is not None
        return PairingResult(device=self._row_to_device(dev_row), bearer_token=bearer_token)

    def authenticate_device(self, bearer_token: str) -> DeviceRecord | None:
        if not bearer_token:
            return None
        candidate_hash = _hash_token(bearer_token)
        with self._lock:
            rows = self._conn.execute("SELECT * FROM devices").fetchall()
            matched_row: sqlite3.Row | None = None
            for row in rows:
                if hmac.compare_digest(row["bearer_hash"], candidate_hash):
                    matched_row = row
                    break
            if matched_row is None:
                return None
            now = time.time()
            self._conn.execute(
                "UPDATE devices SET last_seen_at = ? WHERE device_id = ?",
                (now, matched_row["device_id"]),
            )
            self._conn.commit()
            refreshed = self._conn.execute(
                "SELECT * FROM devices WHERE device_id = ?",
                (matched_row["device_id"],),
            ).fetchone()
        return self._row_to_device(refreshed) if refreshed else None

    def get_device(self, device_id: str) -> DeviceRecord | None:
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM devices WHERE device_id = ?", (device_id,)
            ).fetchone()
        return self._row_to_device(row) if row else None

    def list_devices(self) -> list[DeviceRecord]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT * FROM devices ORDER BY last_seen_at DESC"
            ).fetchall()
        return [self._row_to_device(row) for row in rows]

    def update_device_push(
        self,
        device_id: str,
        *,
        apns_token: str | None,
        apns_environment: str,
        push_mode: str,
        os_version: str | None = None,
        active_slots: list[str] | None = None,
    ) -> DeviceRecord:
        if apns_environment not in VALID_APNS_ENVS:
            raise WidgetStoreError(f"Invalid apns_environment: {apns_environment!r}")
        if push_mode not in VALID_PUSH_MODES:
            raise WidgetStoreError(f"Invalid push_mode: {push_mode!r}")

        now = time.time()
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM devices WHERE device_id = ?", (device_id,)
            ).fetchone()
            if row is None:
                raise WidgetStoreError(f"Unknown device_id: {device_id}")
            new_os = os_version.strip() if os_version is not None else row["os_version"]
            new_slots = (
                json.dumps(sorted(set(active_slots)))
                if active_slots is not None
                else row["active_slots_json"]
            )
            self._conn.execute(
                """
                UPDATE devices
                SET apns_token = ?, apns_environment = ?, push_mode = ?,
                    os_version = ?, active_slots_json = ?, last_seen_at = ?
                WHERE device_id = ?
                """,
                (apns_token or None, apns_environment, push_mode, new_os, new_slots, now, device_id),
            )
            self._conn.commit()
            updated = self._conn.execute(
                "SELECT * FROM devices WHERE device_id = ?", (device_id,)
            ).fetchone()
        assert updated is not None
        return self._row_to_device(updated)

    def clear_apns_token(self, apns_token: str) -> int:
        if not apns_token:
            return 0
        with self._lock:
            cur = self._conn.execute(
                "UPDATE devices SET apns_token = NULL WHERE apns_token = ?",
                (apns_token,),
            )
            self._conn.commit()
            return cur.rowcount

    # -- Widgets & Overrides ------------------------------------------------

    def upsert_widget(
        self,
        widget_id: str,
        payload: dict[str, Any],
        *,
        device_id: str | None = None,
    ) -> WidgetRecord:
        id_err = validate_widget_id(widget_id)
        if id_err:
            raise WidgetStoreError(id_err)
        errors = validate_payload(payload)
        if errors:
            raise WidgetStoreError("Invalid widget payload: " + "; ".join(errors))

        payload_json = canonical_json(payload)
        now = time.time()

        with self._lock:
            self._conn.execute("BEGIN IMMEDIATE")
            try:
                rev_row = self._conn.execute(
                    "SELECT last_revision FROM slot_revisions WHERE widget_id = ?", (widget_id,)
                ).fetchone()
                floor_rev = rev_row["last_revision"] if rev_row else 0

                if device_id is not None:
                    exists = self._conn.execute(
                        "SELECT 1 FROM devices WHERE device_id = ?", (device_id,)
                    ).fetchone()
                    if exists is None:
                        raise WidgetStoreError(f"Unknown device_id: {device_id}")
                    prev = self._conn.execute(
                        "SELECT revision FROM widget_overrides WHERE widget_id = ? AND device_id = ?",
                        (widget_id, device_id),
                    ).fetchone()
                    shared = self._conn.execute(
                        "SELECT revision FROM widget_slots WHERE widget_id = ?", (widget_id,)
                    ).fetchone()
                    base_rev = max(
                        floor_rev,
                        prev["revision"] if prev else 0,
                        shared["revision"] if shared else 0,
                    )
                    revision = base_rev + 1
                    etag = _make_etag(revision, payload_json)
                    self._conn.execute(
                        """
                        INSERT INTO widget_overrides (widget_id, device_id, revision, etag, payload_json, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT(widget_id, device_id) DO UPDATE SET
                            revision = excluded.revision,
                            etag = excluded.etag,
                            payload_json = excluded.payload_json,
                            updated_at = excluded.updated_at
                        """,
                        (widget_id, device_id, revision, etag, payload_json, now),
                    )
                    scope = "override"
                else:
                    prev = self._conn.execute(
                        "SELECT revision FROM widget_slots WHERE widget_id = ?", (widget_id,)
                    ).fetchone()
                    max_override = self._conn.execute(
                        "SELECT MAX(revision) AS m FROM widget_overrides WHERE widget_id = ?",
                        (widget_id,),
                    ).fetchone()
                    base_rev = max(
                        floor_rev,
                        prev["revision"] if prev else 0,
                        max_override["m"] if max_override and max_override["m"] else 0,
                    )
                    revision = base_rev + 1
                    etag = _make_etag(revision, payload_json)
                    self._conn.execute(
                        """
                        INSERT INTO widget_slots (widget_id, revision, etag, payload_json, updated_at)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT(widget_id) DO UPDATE SET
                            revision = excluded.revision,
                            etag = excluded.etag,
                            payload_json = excluded.payload_json,
                            updated_at = excluded.updated_at
                        """,
                        (widget_id, revision, etag, payload_json, now),
                    )
                    scope = "shared"
                self._conn.execute(
                    """
                    INSERT INTO slot_revisions (widget_id, last_revision)
                    VALUES (?, ?)
                    ON CONFLICT(widget_id) DO UPDATE SET
                        last_revision = MAX(slot_revisions.last_revision, excluded.last_revision)
                    """,
                    (widget_id, revision),
                )
                self._conn.commit()
            except Exception:
                self._conn.rollback()
                raise

        return WidgetRecord(
            widget_id=widget_id,
            device_id=device_id,
            scope=scope,
            revision=revision,
            etag=etag,
            payload=json.loads(payload_json),
            updated_at=now,
        )

    def get_widget(self, widget_id: str, *, device_id: str | None = None) -> WidgetRecord | None:
        with self._lock:
            if device_id is not None:
                ov = self._conn.execute(
                    "SELECT * FROM widget_overrides WHERE widget_id = ? AND device_id = ?",
                    (widget_id, device_id),
                ).fetchone()
                if ov is not None:
                    return WidgetRecord(
                        widget_id=ov["widget_id"],
                        device_id=ov["device_id"],
                        scope="override",
                        revision=ov["revision"],
                        etag=ov["etag"],
                        payload=json.loads(ov["payload_json"]),
                        updated_at=ov["updated_at"],
                    )
            row = self._conn.execute(
                "SELECT * FROM widget_slots WHERE widget_id = ?", (widget_id,)
            ).fetchone()
        if row is None:
            return None
        return WidgetRecord(
            widget_id=row["widget_id"],
            device_id=None,
            scope="shared",
            revision=row["revision"],
            etag=row["etag"],
            payload=json.loads(row["payload_json"]),
            updated_at=row["updated_at"],
        )

    def clear_widget(self, widget_id: str, *, device_id: str | None = None) -> int:
        with self._lock:
            if device_id is not None:
                cur = self._conn.execute(
                    "DELETE FROM widget_overrides WHERE widget_id = ? AND device_id = ?",
                    (widget_id, device_id),
                )
                deleted = cur.rowcount
            else:
                cur1 = self._conn.execute(
                    "DELETE FROM widget_overrides WHERE widget_id = ?", (widget_id,)
                )
                cur2 = self._conn.execute(
                    "DELETE FROM widget_slots WHERE widget_id = ?", (widget_id,)
                )
                deleted = cur1.rowcount + cur2.rowcount
            self._conn.commit()
        return deleted

    def list_widgets(self, *, device_id: str | None = None) -> list[dict[str, Any]]:
        """List widget slot summaries resolved for an optional device_id."""
        with self._lock:
            shared_rows = {
                r["widget_id"]: r
                for r in self._conn.execute("SELECT * FROM widget_slots ORDER BY widget_id").fetchall()
            }
            override_rows: dict[str, sqlite3.Row] = {}
            override_counts: dict[str, int] = {}
            if device_id is not None:
                override_rows = {
                    r["widget_id"]: r
                    for r in self._conn.execute(
                        "SELECT * FROM widget_overrides WHERE device_id = ?", (device_id,)
                    ).fetchall()
                }
            else:
                for r in self._conn.execute(
                    "SELECT widget_id, COUNT(*) AS c FROM widget_overrides GROUP BY widget_id"
                ).fetchall():
                    override_counts[r["widget_id"]] = r["c"]

        all_ids = sorted(set(shared_rows.keys()) | set(override_rows.keys()) | set(override_counts.keys()))
        summaries: list[dict[str, Any]] = []
        for wid in all_ids:
            if device_id is not None and wid in override_rows:
                row = override_rows[wid]
                payload = json.loads(row["payload_json"])
                summaries.append(
                    {
                        "widget_id": wid,
                        "title": payload.get("title") or wid,
                        "scope": "override",
                        "revision": row["revision"],
                        "etag": row["etag"],
                        "updated_at": row["updated_at"],
                    }
                )
            elif wid in shared_rows:
                row = shared_rows[wid]
                payload = json.loads(row["payload_json"])
                entry: dict[str, Any] = {
                    "widget_id": wid,
                    "title": payload.get("title") or wid,
                    "scope": "shared",
                    "revision": row["revision"],
                    "etag": row["etag"],
                    "updated_at": row["updated_at"],
                }
                if device_id is None:
                    entry["override_count"] = override_counts.get(wid, 0)
                summaries.append(entry)
            elif device_id is None:
                summaries.append(
                    {
                        "widget_id": wid,
                        "title": wid,
                        "scope": "override_only",
                        "revision": 0,
                        "etag": "",
                        "updated_at": 0.0,
                        "override_count": override_counts.get(wid, 0),
                    }
                )
        return summaries

    def get_push_targets(
        self, widget_id: str, *, device_id: str | None = None
    ) -> list[DeviceRecord]:
        """Return devices that should receive an APNs push for this update."""
        with self._lock:
            if device_id is not None:
                rows = self._conn.execute(
                    """
                    SELECT * FROM devices
                    WHERE device_id = ? AND apns_token IS NOT NULL AND push_mode IN ('widget', 'background')
                    """,
                    (device_id,),
                ).fetchall()
                return [self._row_to_device(r) for r in rows]

            overridden = {
                r["device_id"]
                for r in self._conn.execute(
                    "SELECT device_id FROM widget_overrides WHERE widget_id = ?",
                    (widget_id,),
                ).fetchall()
            }
            rows = self._conn.execute(
                """
                SELECT * FROM devices
                WHERE apns_token IS NOT NULL AND push_mode IN ('widget', 'background')
                """
            ).fetchall()

        targets: list[DeviceRecord] = []
        for row in rows:
            dev = self._row_to_device(row)
            if dev.device_id in overridden:
                continue
            if dev.active_slots and widget_id not in dev.active_slots:
                continue
            targets.append(dev)
        return targets

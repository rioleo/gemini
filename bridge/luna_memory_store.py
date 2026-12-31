#!/usr/bin/env python3
"""
Gemini Luna Long-Term Memory Store (Zero-Dependency Python 3 + SQLite FTS5)

Provides durable, multi-year, cross-thread memory shared between Gemini Luna (Android)
and every spawned Antigravity conversation:
- Stored privately in ~/.gemini/luna_memory/memory.db (0700 dir, 0600 DB, WAL mode).
- Mirrors active long-term facts to ~/.gemini/luna_memory/MEMORY.md for easy human inspection.
- Sub-2ms hybrid retrieval via SQLite FTS5 (Porter stemming) + importance + reinforcement
  + slow multi-year decay floor (0.55) so memories from months/years ago stay recallable.
- Smart keyed upsert with superseding history (updating a fact archives the old version).
- Lightweight, zero-LLM-cost post-turn episode logging & explicit preference extraction.
"""

import argparse
import datetime as dt
import hashlib
import json
import math
import os
import re
import sqlite3
import sys
import threading
import time
from pathlib import Path

DEFAULT_MEMORY_DIR = Path.home() / ".gemini" / "luna_memory"

VALID_CATEGORIES = ("profile", "preference", "person", "project", "commitment", "fact", "episode")

_STOPWORDS = frozenset({
    "a", "an", "and", "are", "as", "at", "be", "been", "being", "but", "by", "can", "could",
    "did", "do", "does", "for", "from", "had", "has", "have", "he", "her", "hers", "him",
    "his", "how", "i", "if", "in", "into", "is", "it", "its", "just", "me", "my", "no", "not",
    "of", "on", "or", "our", "out", "please", "really", "say", "she", "should", "so", "some",
    "tell", "that", "the", "their", "them", "then", "there", "these", "they", "this", "those",
    "to", "too", "up", "us", "very", "was", "we", "were", "what", "when", "where", "which",
    "who", "why", "will", "with", "would", "you", "your", "about", "remember", "luna", "hey",
})

_TRIVIAL_TURNS = frozenset({
    "ok", "okay", "thanks", "thank you", "got it", "cool", "nice", "yes", "no", "yeah", "yep",
    "nope", "sure", "hi", "hello", "hey", "hey luna", "bye", "goodbye", "stop", "cancel",
    "never mind", "nevermind", "sounds good", "alright", "all right",
})

_MONTH_MAP = {
    "january": "01", "jan": "01", "february": "02", "feb": "02", "march": "03", "mar": "03",
    "april": "04", "apr": "04", "may": "05", "june": "06", "jun": "06", "july": "07", "jul": "07",
    "august": "08", "aug": "08", "september": "09", "sep": "09", "sept": "09",
    "october": "10", "oct": "10", "november": "11", "nov": "11", "december": "12", "dec": "12",
}

# High-precision explicit durable statement patterns for zero-cost background distillation
_AUTO_EXTRACT_RULES = [
    ("fact", 4, re.compile(r"\b(?:remember that|don't forget(?: that)?|keep in mind(?: that)?|note that)\s+(.{8,240})", re.I)),
    ("preference", 4, re.compile(r"\b(i(?:'m| am)\s+allergic\s+to\s+[^.!?\n]{3,120})", re.I)),
    ("preference", 4, re.compile(r"\b(my\s+favorite\s+[a-z0-9 ]{2,30}\s+is\s+[^.!?\n]{2,120})", re.I)),
    ("preference", 4, re.compile(r"\b(i\s+(?:always\s+)?prefer\s+[^.!?\n]{5,140})", re.I)),
    ("profile", 5, re.compile(r"\b(i\s+live\s+in\s+[^.!?\n]{2,100})", re.I)),
    ("profile", 5, re.compile(r"\b(my\s+(?:wife|husband|partner|daughter|son|kids?|children|mom|dad|brother|sister)(?:'s name)?\s+(?:is|are|named)\s+[^.!?\n]{2,120})", re.I)),
]


def _normalize_key(raw: str) -> str:
    cleaned = re.sub(r"[^a-z0-9]+", "_", raw.lower()).strip("_")
    return cleaned[:64]


def _content_hash(text: str) -> str:
    norm = re.sub(r"\s+", " ", text.lower()).strip()
    return hashlib.sha1(norm.encode("utf-8")).hexdigest()


def _extract_query_tokens(query: str) -> list:
    words = re.findall(r"[A-Za-z0-9']+", query.lower())
    out = []
    seen = set()
    for w in words:
        w = w.strip("'")
        if len(w) < 2 or w in _STOPWORDS or w in seen:
            continue
        seen.add(w)
        out.append(w)
        if len(out) >= 12:
            break
    return out


def _extract_date_prefixes(query: str, now_ts: int) -> list:
    """Detects optional date/month/year hints like '2025', 'October', 'last month', 'last week'."""
    q = query.lower()
    now_dt = dt.datetime.fromtimestamp(now_ts)
    prefixes = []

    for m in re.finditer(r"\b(20\d{2})(?:-(\d{2}))?\b", q):
        yr, mo = m.group(1), m.group(2)
        prefixes.append(f"{yr}-{mo}" if mo else yr)

    for name, num in _MONTH_MAP.items():
        if re.search(rf"\b{name}\b", q):
            # Match either explicitly mentioned year or current/previous year
            explicit_yr = re.search(r"\b(20\d{2})\b", q)
            if explicit_yr:
                prefixes.append(f"{explicit_yr.group(1)}-{num}")
            else:
                prefixes.append(f"{now_dt.year}-{num}")
                if int(num) > now_dt.month:
                    prefixes.append(f"{now_dt.year - 1}-{num}")

    if "last month" in q:
        first_this = now_dt.replace(day=1)
        prev_mo = first_this - dt.timedelta(days=1)
        prefixes.append(prev_mo.strftime("%Y-%m"))
    if "yesterday" in q:
        yest = now_dt - dt.timedelta(days=1)
        prefixes.append(yest.strftime("%Y-%m-%d"))
    if "last year" in q:
        prefixes.append(str(now_dt.year - 1))

    return list(dict.fromkeys(prefixes))


class LunaMemoryStore:
    def __init__(self, base_dir: Path = DEFAULT_MEMORY_DIR):
        self.base_dir = Path(base_dir)
        self.base_dir.mkdir(parents=True, exist_ok=True)
        try:
            os.chmod(self.base_dir, 0o700)
        except OSError:
            pass
        self.db_path = self.base_dir / "memory.db"
        self.md_path = self.base_dir / "MEMORY.md"
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False, timeout=15.0)
        self._conn.row_factory = sqlite3.Row
        try:
            os.chmod(self.db_path, 0o600)
        except OSError:
            pass
        self._init_schema()

    def close(self):
        with self._lock:
            self._conn.close()

    def _init_schema(self):
        with self._lock:
            cur = self._conn.cursor()
            cur.execute("PRAGMA journal_mode=WAL;")
            cur.execute("PRAGMA synchronous=NORMAL;")
            cur.execute(
                """
                CREATE TABLE IF NOT EXISTS memories (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    category TEXT NOT NULL DEFAULT 'fact',
                    memory_key TEXT NOT NULL DEFAULT '',
                    content TEXT NOT NULL,
                    content_hash TEXT NOT NULL,
                    tags TEXT NOT NULL DEFAULT '',
                    importance INTEGER NOT NULL DEFAULT 3,
                    source TEXT NOT NULL DEFAULT 'luna',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    last_accessed_at INTEGER NOT NULL,
                    reinforced_count INTEGER NOT NULL DEFAULT 1,
                    status TEXT NOT NULL DEFAULT 'active',
                    superseded_by INTEGER
                );
                """
            )
            cur.execute("CREATE INDEX IF NOT EXISTS idx_memories_status_imp ON memories(status, importance DESC, updated_at DESC);")
            cur.execute("CREATE INDEX IF NOT EXISTS idx_memories_key ON memories(memory_key, status);")
            cur.execute("CREATE INDEX IF NOT EXISTS idx_memories_hash ON memories(content_hash, status);")

            cur.execute(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS memories_fts USING fts5(
                    category,
                    memory_key,
                    content,
                    tags,
                    content='memories',
                    content_rowid='id',
                    tokenize='porter unicode61'
                );
                """
            )
            cur.execute(
                """
                CREATE TRIGGER IF NOT EXISTS memories_ai AFTER INSERT ON memories BEGIN
                    INSERT INTO memories_fts(rowid, category, memory_key, content, tags)
                    VALUES (new.id, new.category, new.memory_key, new.content, new.tags);
                END;
                """
            )
            cur.execute(
                """
                CREATE TRIGGER IF NOT EXISTS memories_ad AFTER DELETE ON memories BEGIN
                    INSERT INTO memories_fts(memories_fts, rowid, category, memory_key, content, tags)
                    VALUES ('delete', old.id, old.category, old.memory_key, old.content, old.tags);
                END;
                """
            )
            cur.execute(
                """
                CREATE TRIGGER IF NOT EXISTS memories_au AFTER UPDATE ON memories BEGIN
                    INSERT INTO memories_fts(memories_fts, rowid, category, memory_key, content, tags)
                    VALUES ('delete', old.id, old.category, old.memory_key, old.content, old.tags);
                    INSERT INTO memories_fts(rowid, category, memory_key, content, tags)
                    VALUES (new.id, new.category, new.memory_key, new.content, new.tags);
                END;
                """
            )

            cur.execute(
                """
                CREATE TABLE IF NOT EXISTS episodes (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    happened_at INTEGER NOT NULL,
                    date_iso TEXT NOT NULL,
                    thread_id TEXT NOT NULL DEFAULT '',
                    source TEXT NOT NULL DEFAULT 'luna',
                    user_summary TEXT NOT NULL,
                    assistant_summary TEXT NOT NULL DEFAULT '',
                    topics TEXT NOT NULL DEFAULT '',
                    dedupe_hash TEXT NOT NULL
                );
                """
            )
            cur.execute("CREATE INDEX IF NOT EXISTS idx_episodes_time ON episodes(happened_at DESC);")
            cur.execute("CREATE INDEX IF NOT EXISTS idx_episodes_date ON episodes(date_iso DESC);")
            cur.execute(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS episodes_fts USING fts5(
                    date_iso,
                    user_summary,
                    assistant_summary,
                    topics,
                    content='episodes',
                    content_rowid='id',
                    tokenize='porter unicode61'
                );
                """
            )
            cur.execute(
                """
                CREATE TRIGGER IF NOT EXISTS episodes_ai AFTER INSERT ON episodes BEGIN
                    INSERT INTO episodes_fts(rowid, date_iso, user_summary, assistant_summary, topics)
                    VALUES (new.id, new.date_iso, new.user_summary, new.assistant_summary, new.topics);
                END;
                """
            )
            cur.execute(
                """
                CREATE TRIGGER IF NOT EXISTS episodes_ad AFTER DELETE ON episodes BEGIN
                    INSERT INTO episodes_fts(episodes_fts, rowid, date_iso, user_summary, assistant_summary, topics)
                    VALUES ('delete', old.id, old.date_iso, old.user_summary, old.assistant_summary, old.topics);
                END;
                """
            )
            cur.execute(
                """
                CREATE TABLE IF NOT EXISTS capability_gaps (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    category TEXT NOT NULL DEFAULT 'FAILED_TOOL',
                    summary TEXT NOT NULL,
                    user_request TEXT NOT NULL DEFAULT '',
                    tool_name TEXT NOT NULL DEFAULT '',
                    error_detail TEXT NOT NULL DEFAULT '',
                    dedupe_hash TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'open',
                    created_at INTEGER NOT NULL,
                    resolved_at INTEGER
                );
                """
            )
            cur.execute("CREATE INDEX IF NOT EXISTS idx_gaps_status ON capability_gaps(status, created_at DESC);")
            self._conn.commit()

    def remember(
        self,
        content: str,
        category: str = "fact",
        key: str = "",
        importance: int = 3,
        tags: str = "",
        source: str = "luna",
        timestamp: int = None,
    ) -> dict:
        clean = " ".join(str(content).split()).strip()
        if not clean:
            return {"status": "ignored", "reason": "empty"}
        cat = category.strip().lower()
        if cat not in VALID_CATEGORIES:
            cat = "fact"
        norm_key = _normalize_key(key) if key else ""
        imp = max(1, min(5, int(importance)))
        now = int(timestamp if timestamp is not None else time.time())
        chash = _content_hash(clean)
        clean_tags = ", ".join(t.strip() for t in str(tags).split(",") if t.strip())[:160]

        with self._lock:
            cur = self._conn.cursor()

            # 1. Exact duplicate content -> reinforce instead of creating duplicate row
            row = cur.execute(
                "SELECT id, importance, reinforced_count FROM memories WHERE content_hash = ? AND status = 'active' LIMIT 1",
                (chash,),
            ).fetchone()
            if row:
                new_imp = max(row["importance"], imp)
                cur.execute(
                    """
                    UPDATE memories
                    SET updated_at = ?, last_accessed_at = ?, reinforced_count = reinforced_count + 1,
                        importance = ?, memory_key = CASE WHEN memory_key = '' THEN ? ELSE memory_key END
                    WHERE id = ?
                    """,
                    (now, now, new_imp, norm_key, row["id"]),
                )
                self._conn.commit()
                self._export_markdown_locked()
                return {"status": "reinforced", "id": row["id"], "key": norm_key, "content": clean}

            # 2. Same canonical key with updated value -> insert new active row & supersede old row
            prev_row = None
            if norm_key:
                prev_row = cur.execute(
                    "SELECT id FROM memories WHERE memory_key = ? AND status = 'active' ORDER BY updated_at DESC LIMIT 1",
                    (norm_key,),
                ).fetchone()

            cur.execute(
                """
                INSERT INTO memories(
                    category, memory_key, content, content_hash, tags, importance,
                    source, created_at, updated_at, last_accessed_at, reinforced_count, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, 'active')
                """,
                (cat, norm_key, clean, chash, clean_tags, imp, source, now, now, now),
            )
            new_id = cur.lastrowid
            if prev_row:
                cur.execute(
                    "UPDATE memories SET status = 'superseded', superseded_by = ?, updated_at = ? WHERE id = ?",
                    (new_id, now, prev_row["id"]),
                )
            self._conn.commit()
            self._export_markdown_locked()
            return {
                "status": "superseded_previous" if prev_row else "stored",
                "id": new_id,
                "category": cat,
                "key": norm_key,
                "content": clean,
            }

    def forget(self, memory_id: int = None, key: str = "", query: str = "") -> int:
        now = int(time.time())
        with self._lock:
            cur = self._conn.cursor()
            if memory_id is not None:
                cur.execute("UPDATE memories SET status = 'deleted', updated_at = ? WHERE id = ?", (now, int(memory_id)))
                changed = cur.rowcount
            elif key.strip():
                nk = _normalize_key(key)
                cur.execute(
                    "UPDATE memories SET status = 'deleted', updated_at = ? WHERE status = 'active' AND (memory_key = ? OR LOWER(memory_key) = LOWER(?))",
                    (now, nk, key.strip()),
                )
                changed = cur.rowcount
            elif query.strip():
                like = f"%{query.strip()}%"
                cur.execute(
                    "UPDATE memories SET status = 'deleted', updated_at = ? WHERE status = 'active' AND (content LIKE ? OR memory_key LIKE ?)",
                    (now, like, like),
                )
                changed = cur.rowcount
            else:
                changed = 0
            self._conn.commit()
            if changed > 0:
                self._export_markdown_locked()
            return changed

    def record_episode(
        self,
        user_text: str,
        assistant_text: str = "",
        source: str = "luna",
        thread_id: str = "",
        timestamp: int = None,
    ) -> dict:
        u = " ".join(str(user_text).split()).strip()
        a = " ".join(str(assistant_text).split()).strip()
        if not u:
            return {"status": "ignored"}
        norm_u = re.sub(r"[^a-z0-9 ]+", "", u.lower()).strip()
        if norm_u in _TRIVIAL_TURNS or (len(u) < 16 and len(a) < 28):
            return {"status": "ignored_trivial"}

        now = int(timestamp if timestamp is not None else time.time())
        date_iso = dt.datetime.fromtimestamp(now).strftime("%Y-%m-%d")
        u_clip = u[:360]
        a_clip = a[:440]
        topics = ", ".join(_extract_query_tokens(f"{u_clip} {a_clip}")[:8])
        dhash = _content_hash(f"{date_iso}|{u_clip}")

        with self._lock:
            cur = self._conn.cursor()
            recent = cur.execute(
                "SELECT id FROM episodes WHERE dedupe_hash = ? AND happened_at >= ? LIMIT 1",
                (dhash, now - 300),
            ).fetchone()
            if recent:
                return {"status": "deduplicated", "id": recent["id"]}
            cur.execute(
                """
                INSERT INTO episodes(happened_at, date_iso, thread_id, source, user_summary, assistant_summary, topics, dedupe_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (now, date_iso, str(thread_id)[:80], source, u_clip, a_clip, topics, dhash),
            )
            ep_id = cur.lastrowid
            self._conn.commit()
            return {"status": "recorded", "id": ep_id, "date": date_iso}

    def ingest_turn(
        self,
        user_text: str,
        assistant_text: str = "",
        source: str = "luna",
        thread_id: str = "",
        timestamp: int = None,
    ) -> dict:
        """
        Records a dated episode AND extracts any explicit durable facts/preferences/profile info
        zero-cost locally (no extra LLM call needed!).
        """
        ep = self.record_episode(
            user_text=user_text,
            assistant_text=assistant_text,
            source=source,
            thread_id=thread_id,
            timestamp=timestamp,
        )
        extracted = []
        clean_u = " ".join(str(user_text).split()).strip()
        for cat, imp, pattern in _AUTO_EXTRACT_RULES:
            for m in pattern.finditer(clean_u):
                fact_text = m.group(1).strip(" .,;:\"'")
                if len(fact_text) < 6:
                    continue
                res = self.remember(
                    content=fact_text,
                    category=cat,
                    importance=imp,
                    source=f"{source}_auto",
                    timestamp=timestamp,
                )
                if res.get("status") in ("stored", "superseded_previous", "reinforced"):
                    extracted.append(res)
        return {"episode": ep, "extractedFacts": extracted}

    def recall(self, query: str, limit: int = 8, now_ts: int = None) -> dict:
        now = int(now_ts if now_ts is not None else time.time())
        tokens = _extract_query_tokens(query)
        date_prefixes = _extract_date_prefixes(query, now)
        fts_expr = " OR ".join(f'"{t}"' for t in tokens)

        mem_hits = []
        ep_hits = []

        with self._lock:
            cur = self._conn.cursor()

            # 1. Search active durable memories via FTS5 BM25 + importance + slow multi-year recency floor
            if fts_expr:
                rows = cur.execute(
                    """
                    SELECT m.*, bm25(memories_fts) AS rank
                    FROM memories_fts
                    JOIN memories m ON m.id = memories_fts.rowid
                    WHERE memories_fts MATCH ? AND m.status = 'active'
                    ORDER BY rank
                    LIMIT ?
                    """,
                    (fts_expr, max(limit * 3, 16)),
                ).fetchall()
                for r in rows:
                    age_days = max(0.0, (now - r["updated_at"]) / 86400.0)
                    # Gentle multi-year decay with 0.55 permanent floor so 2-year-old memories still surface
                    recency = 0.55 + 0.45 * math.exp(-age_days / 180.0)
                    bm25_pos = 1.0 / (1.0 + max(0.0, float(r["rank"]) + 10.0) * 0.1) if float(r["rank"]) < 0 else 1.0 / (1.0 + float(r["rank"]))
                    # Standard SQLite bm25() returns more-negative for better matches
                    relevance = max(0.2, -float(r["rank"])) if float(r["rank"]) < 0 else 0.25
                    score = relevance * (1.0 + 0.22 * r["importance"] + 0.08 * min(r["reinforced_count"], 5)) * recency
                    mem_hits.append((score, dict(r)))

            # 2. Search episodic history across months/years via FTS5 + optional date prefixes
            seen_ep_ids = set()
            if fts_expr:
                rows = cur.execute(
                    """
                    SELECT e.*, bm25(episodes_fts) AS rank
                    FROM episodes_fts
                    JOIN episodes e ON e.id = episodes_fts.rowid
                    WHERE episodes_fts MATCH ?
                    ORDER BY rank
                    LIMIT ?
                    """,
                    (fts_expr, max(limit * 3, 16)),
                ).fetchall()
                for r in rows:
                    seen_ep_ids.add(r["id"])
                    age_days = max(0.0, (now - r["happened_at"]) / 86400.0)
                    recency = 0.50 + 0.50 * math.exp(-age_days / 150.0)
                    relevance = max(0.2, -float(r["rank"])) if float(r["rank"]) < 0 else 0.25
                    date_bonus = 2.0 if any(r["date_iso"].startswith(p) for p in date_prefixes) else 1.0
                    ep_hits.append((relevance * recency * date_bonus, dict(r)))

            if date_prefixes:
                for pref in date_prefixes[:3]:
                    rows = cur.execute(
                        "SELECT * FROM episodes WHERE date_iso LIKE ? ORDER BY happened_at DESC LIMIT ?",
                        (f"{pref}%", limit),
                    ).fetchall()
                    for r in rows:
                        if r["id"] in seen_ep_ids:
                            continue
                        seen_ep_ids.add(r["id"])
                        ep_hits.append((1.8, dict(r)))

            mem_hits.sort(key=lambda x: x[0], reverse=True)
            ep_hits.sort(key=lambda x: x[0], reverse=True)

            top_mems = [m for _, m in mem_hits[:limit]]
            top_eps = [e for _, e in ep_hits[: max(3, limit // 2)]]

            # Touch last_accessed_at for recalled memories
            if top_mems:
                cur.executemany(
                    "UPDATE memories SET last_accessed_at = ? WHERE id = ?",
                    [(now, m["id"]) for m in top_mems],
                )
                self._conn.commit()

        return {
            "query": query,
            "memories": [
                {
                    "id": m["id"],
                    "category": m["category"],
                    "key": m["memory_key"],
                    "content": m["content"],
                    "importance": m["importance"],
                    "date": dt.datetime.fromtimestamp(m["updated_at"]).strftime("%Y-%m-%d"),
                }
                for m in top_mems
            ],
            "episodes": [
                {
                    "id": e["id"],
                    "date": e["date_iso"],
                    "user": e["user_summary"],
                    "assistant": e["assistant_summary"],
                }
                for e in top_eps
            ],
        }

    def get_core_profile(self, limit: int = 12) -> list:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, category, memory_key, content, importance, updated_at
                FROM memories
                WHERE status = 'active'
                ORDER BY
                    CASE WHEN category IN ('profile', 'preference', 'person') THEN 0 ELSE 1 END,
                    importance DESC,
                    reinforced_count DESC,
                    updated_at DESC
                LIMIT ?
                """,
                (limit,),
            ).fetchall()
            return [
                {
                    "id": r["id"],
                    "category": r["category"],
                    "key": r["memory_key"],
                    "content": r["content"],
                    "importance": r["importance"],
                    "date": dt.datetime.fromtimestamp(r["updated_at"]).strftime("%Y-%m-%d"),
                }
                for r in rows
            ]

    def get_recent_episodes(self, limit: int = 5) -> list:
        with self._lock:
            rows = self._conn.execute(
                "SELECT id, date_iso, user_summary, assistant_summary FROM episodes ORDER BY happened_at DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [
                {
                    "id": r["id"],
                    "date": r["date_iso"],
                    "user": r["user_summary"],
                    "assistant": r["assistant_summary"],
                }
                for r in rows
            ]

    def record_gap(
        self,
        summary: str,
        category: str = "FAILED_TOOL",
        user_request: str = "",
        tool_name: str = "",
        error_detail: str = "",
        timestamp: int = None,
    ) -> dict:
        clean_sum = " ".join(str(summary).split()).strip()[:240]
        if not clean_sum:
            return {"status": "ignored", "reason": "empty"}
        cat = str(category or "FAILED_TOOL").strip().upper()[:40]
        req = " ".join(str(user_request).split()).strip()[:280]
        tool = str(tool_name or "").strip()[:80]
        detail = " ".join(str(error_detail).split()).strip()[:280]
        now = int(timestamp if timestamp is not None else time.time())
        dhash = _content_hash(f"{cat}|{tool}|{clean_sum}")

        with self._lock:
            cur = self._conn.cursor()
            existing = cur.execute(
                "SELECT id FROM capability_gaps WHERE dedupe_hash = ? AND status = 'open' AND created_at >= ? LIMIT 1",
                (dhash, now - 600),
            ).fetchone()
            if existing:
                cur.execute(
                    "UPDATE capability_gaps SET user_request = ?, error_detail = ?, created_at = ? WHERE id = ?",
                    (req, detail, now, existing["id"]),
                )
                self._conn.commit()
                return {"status": "updated", "id": existing["id"], "summary": clean_sum}

            cur.execute(
                """
                INSERT INTO capability_gaps(category, summary, user_request, tool_name, error_detail, dedupe_hash, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'open', ?)
                """,
                (cat, clean_sum, req, tool, detail, dhash, now),
            )
            gap_id = cur.lastrowid
            self._conn.commit()
            return {"status": "recorded", "id": gap_id, "category": cat, "summary": clean_sum}

    def list_open_gaps(self, limit: int = 10) -> list:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, category, summary, user_request, tool_name, error_detail, created_at
                FROM capability_gaps
                WHERE status = 'open'
                ORDER BY created_at DESC
                LIMIT ?
                """,
                (max(1, min(30, int(limit))),),
            ).fetchall()
            return [
                {
                    "id": r["id"],
                    "category": r["category"],
                    "summary": r["summary"],
                    "userRequest": r["user_request"],
                    "toolName": r["tool_name"],
                    "errorDetail": r["error_detail"],
                    "date": dt.datetime.fromtimestamp(r["created_at"]).strftime("%Y-%m-%d"),
                }
                for r in rows
            ]

    def resolve_gaps(self, gap_ids: list = None, resolution_note: str = "") -> int:
        now = int(time.time())
        with self._lock:
            cur = self._conn.cursor()
            if gap_ids:
                clean_ids = [int(x) for x in gap_ids if str(x).isdigit()]
                if not clean_ids:
                    return 0
                placeholders = ",".join("?" for _ in clean_ids)
                cur.execute(
                    f"UPDATE capability_gaps SET status = 'resolved', resolved_at = ? WHERE status = 'open' AND id IN ({placeholders})",
                    [now] + clean_ids,
                )
            else:
                cur.execute(
                    "UPDATE capability_gaps SET status = 'resolved', resolved_at = ? WHERE status = 'open'",
                    (now,),
                )
            changed = cur.rowcount
            self._conn.commit()
        if changed > 0 and resolution_note.strip():
            self.remember(
                content=f"Self-upgrade resolved {changed} capability gap(s): {resolution_note.strip()[:220]}",
                category="project",
                key="last_self_evolution_fix",
                importance=4,
                source="antigravity_self_improve",
            )
        return changed

    def stats(self) -> dict:
        with self._lock:
            mem_count = self._conn.execute("SELECT COUNT(*) FROM memories WHERE status = 'active'").fetchone()[0]
            ep_count = self._conn.execute("SELECT COUNT(*) FROM episodes").fetchone()[0]
            oldest_row = self._conn.execute("SELECT MIN(date_iso) FROM episodes").fetchone()
            return {
                "activeMemories": mem_count,
                "episodes": ep_count,
                "oldestEpisodeDate": oldest_row[0] if oldest_row and oldest_row[0] else "",
                "dbPath": str(self.db_path),
            }

    def bootstrap_bundle(self, max_profile: int = 14, max_episodes: int = 5) -> dict:
        return {
            "stats": self.stats(),
            "coreMemories": self.get_core_profile(limit=max_profile),
            "recentEpisodes": self.get_recent_episodes(limit=max_episodes),
        }

    def build_prompt_memory_block(self, query: str, max_profile: int = 6, max_recalled: int = 5) -> str:
        """
        Builds a compact, token-budgeted (~120-260 tokens) long-term memory block to inject into
        Antigravity prompts so every spawned conversation remembers the owner across months & years.
        """
        profile = self.get_core_profile(limit=max_profile)
        recalled = self.recall(query, limit=max_recalled)

        seen_ids = set()
        lines = []
        for m in profile:
            seen_ids.add(m["id"])
            label = f"{m['category']}" + (f"/{m['key']}" if m["key"] else "")
            lines.append(f"- [{label}] {m['content']}")

        for m in recalled["memories"]:
            if m["id"] in seen_ids:
                continue
            seen_ids.add(m["id"])
            label = f"{m['category']}" + (f"/{m['key']}" if m["key"] else "")
            lines.append(f"- [{label}, {m['date']}] {m['content']}")

        for e in recalled["episodes"][:3]:
            u_short = e["user"][:140]
            a_short = e["assistant"][:140]
            ep_line = f"- [episode {e['date']}] User: {u_short}"
            if a_short:
                ep_line += f" -> {a_short}"
            lines.append(ep_line)

        if not lines:
            return ""
        return "Long-term memory (cross-thread, multi-year):\n" + "\n".join(lines[:14]) + "\n"

    def _export_markdown_locked(self):
        """Keeps a clean, human-readable ~/.gemini/luna_memory/MEMORY.md mirror of active facts."""
        try:
            rows = self._conn.execute(
                """
                SELECT id, category, memory_key, content, importance, updated_at
                FROM memories
                WHERE status = 'active'
                ORDER BY category, importance DESC, updated_at DESC
                """
            ).fetchall()
            out = ["# Gemini Luna Long-Term Memory", ""]
            cur_cat = None
            for r in rows:
                if r["category"] != cur_cat:
                    cur_cat = r["category"]
                    out.append(f"## {cur_cat.title()}")
                d = dt.datetime.fromtimestamp(r["updated_at"]).strftime("%Y-%m-%d")
                k = f"**{r['memory_key']}**: " if r["memory_key"] else ""
                out.append(f"- [{d}] {k}{r['content']} *(id={r['id']})*")
            out.append("")
            self.md_path.write_text("\n".join(out), encoding="utf-8")
            try:
                os.chmod(self.md_path, 0o600)
            except OSError:
                pass
        except OSError:
            pass


def main():
    parser = argparse.ArgumentParser(description="Gemini Luna Long-Term Memory CLI")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_rem = sub.add_parser("remember", help="Store or update a durable long-term memory")
    p_rem.add_argument("content", help="Durable fact, preference, person, or project note")
    p_rem.add_argument("--category", default="fact", choices=VALID_CATEGORIES)
    p_rem.add_argument("--key", default="", help="Optional canonical key for smart upsert/superseding")
    p_rem.add_argument("--importance", type=int, default=3)
    p_rem.add_argument("--tags", default="")
    p_rem.add_argument("--source", default="antigravity")

    p_rec = sub.add_parser("recall", help="Search multi-year memories and episodes via FTS5")
    p_rec.add_argument("query", help="Natural language search query or date hint")
    p_rec.add_argument("--limit", type=int, default=8)

    p_fgt = sub.add_parser("forget", help="Delete a memory by ID, key, or search substring")
    p_fgt.add_argument("--id", type=int, default=None)
    p_fgt.add_argument("--key", default="")
    p_fgt.add_argument("--query", default="")

    sub.add_parser("stats", help="Show long-term memory store statistics")
    sub.add_parser("bootstrap", help="Dump core profile and recent episodes")
    sub.add_parser("gaps", help="List open capability gaps in the self-improvement feedback loop")

    p_gap = sub.add_parser("gap", help="Record a capability gap or tool failure for future self-evolution")
    p_gap.add_argument("summary")
    p_gap.add_argument("--category", default="FAILED_TOOL")
    p_gap.add_argument("--user-request", default="")
    p_gap.add_argument("--tool", default="")
    p_gap.add_argument("--detail", default="")

    p_res = sub.add_parser("resolve-gaps", help="Mark open capability gaps as resolved")
    p_res.add_argument("--note", default="")

    args = parser.parse_args()
    store = LunaMemoryStore()
    try:
        if args.cmd == "remember":
            res = store.remember(
                content=args.content,
                category=args.category,
                key=args.key,
                importance=args.importance,
                tags=args.tags,
                source=args.source,
            )
        elif args.cmd == "recall":
            res = store.recall(args.query, limit=args.limit)
        elif args.cmd == "forget":
            changed = store.forget(memory_id=args.id, key=args.key, query=args.query)
            res = {"deleted": changed}
        elif args.cmd == "stats":
            res = store.stats()
        elif args.cmd == "gaps":
            res = {"openGaps": store.list_open_gaps(limit=15)}
        elif args.cmd == "gap":
            res = store.record_gap(
                summary=args.summary,
                category=args.category,
                user_request=args.user_request,
                tool_name=args.tool,
                error_detail=args.detail,
            )
        elif args.cmd == "resolve-gaps":
            res = {"resolved": store.resolve_gaps(resolution_note=args.note)}
        else:
            res = store.bootstrap_bundle()
        print(json.dumps(res, indent=2))
    finally:
        store.close()


if __name__ == "__main__":
    main()

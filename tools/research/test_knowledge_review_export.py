"""Synthetic, offline review/validity regressions. No ignored research package is required."""
import copy
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import official_library as library


class KnowledgeReviewExportTest(unittest.TestCase):
    def fixture(self):
        source = {"id": "S1", "title": "图书馆服务指南", "url": "https://school.example/library",
                  "publishedAt": "2023-01-01", "evidence": "page_text",
                  "limitation": "仅核读公开缓存；原站403，未核实原站当前字节"}
        card = {"id": "C1", "question": "图书馆几点关门", "answer": "22:00关门。",
                "category": "图书馆", "boundary": "常规开放安排，临时公告另行核对。",
                "sourceIds": ["S1"], "reviewAfter": "2026-11-20", "validThrough": None}
        return {"sources": [source]}, {"checkedAt": "2026-11-13", "cards": [card]}

    def test_review_deadline_is_not_business_expiry_and_provenance_is_preserved(self):
        with patch.object(library, "load_and_validate", return_value=self.fixture()):
            row = library.export(1, "2026-11-13")[0]
        self.assertIsNone(row["expiresAt"])
        self.assertEqual(row["publishedAt"], "2023-01-01T00:00:00")
        self.assertEqual(row["reviewedAt"], "2026-11-13T00:00:00")
        self.assertEqual(row["reviewAfter"], "2026-11-21T00:00:00")
        self.assertIn("未核实原站当前字节", row["reviewNote"])

    def test_actual_end_date_includes_that_day_without_being_extended_by_review(self):
        fixture = self.fixture()
        fixture[1]["cards"][0]["validThrough"] = "2026-11-15"
        with patch.object(library, "load_and_validate", return_value=fixture):
            row = library.export(1, "2026-11-15")[0]
            self.assertEqual(row["expiresAt"], "2026-11-16T00:00:00")
            self.assertEqual(library.export(1, "2026-11-16"), [])

    def test_old_review_package_is_not_silently_republished_with_no_expiry(self):
        with patch.object(library, "load_and_validate", return_value=self.fixture()):
            self.assertEqual(library.export(1, "2026-11-12"), [])
            self.assertEqual(len(library.export(1, "2026-11-20")), 1)
            self.assertEqual(library.export(1, "2026-11-21"), [])

    def test_merged_cards_keep_independent_earliest_dates(self):
        fixture = self.fixture()
        card = copy.deepcopy(fixture[1]["cards"][0])
        card.update(id="C2", reviewAfter="2026-11-18", validThrough="2026-12-12")
        fixture[1]["cards"].append(card)
        with patch.object(library, "load_and_validate", return_value=fixture):
            rows = library.export(1, "2026-11-13")
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["expiresAt"], "2026-12-13T00:00:00")
        self.assertEqual(rows[0]["reviewAfter"], "2026-11-19T00:00:00")

    def test_offline_search_keeps_review_due_cards_marked_and_excludes_ended_windows(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "synthetic.sqlite3"
            with sqlite3.connect(path) as db:
                db.executescript("""
                    CREATE TABLE knowledge_cards(id TEXT,question TEXT,keywords TEXT,answer TEXT,
                      checked_at TEXT,review_after TEXT,valid_through TEXT);
                    CREATE TABLE sources(id TEXT,url TEXT);
                    CREATE TABLE card_sources(card_id TEXT,source_id TEXT);
                    CREATE TABLE pending_questions(question TEXT,source_ids TEXT,reason TEXT);
                    INSERT INTO sources VALUES('S1','https://school.example/library');
                    INSERT INTO card_sources VALUES('C1','S1');
                    INSERT INTO knowledge_cards VALUES('C1','图书馆','图书馆','服务指南','2026-11-01','2026-11-12',NULL);
                    INSERT INTO knowledge_cards VALUES('C2','图书馆','图书馆','限期活动','2026-11-01','2026-11-20','2026-11-12');
                """)
            before = path.read_bytes()
            with patch.object(library, "DATABASE", path):
                result = library.search("图书馆", "2026-11-13")
            self.assertEqual([row["id"] for row in result["answerCards"]], ["C1"])
            self.assertEqual(result["answerCards"][0]["reviewStatus"], "DUE")
            self.assertIn("需重新核读", result["answerCards"][0]["reviewNotice"])
            self.assertEqual(path.read_bytes(), before)


if __name__ == "__main__":
    unittest.main()

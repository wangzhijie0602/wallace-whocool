import base64
import os
import unittest
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from unittest.mock import MagicMock, Mock, patch

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

import migrate as m


class HistoryTests(unittest.TestCase):
    def test_table_coverage(self):
        self.assertFalse(m.SKIP & m.TABLES.keys())
        self.assertEqual(len(m.SKIP | m.TABLES.keys()), 42)
        for pk, columns in m.TABLES.values():
            self.assertTrue(set(pk.split()) <= set(columns.split()))

    def test_confirmation_before_connect(self):
        with patch.object(m, "source") as source:
            for invalid in (None, "", "other"):
                with self.assertRaises(m.Blocked):
                    m.run("apply", invalid)
            source.assert_not_called()

    def test_wrong_database(self):
        pg, my = Mock(), Mock()
        pg.fetchall.return_value = [("other", "on")]
        with self.assertRaises(m.Blocked):
            m.begin(pg, my, True)
        my.execute.assert_not_called()
        pg.fetchall.return_value = [(m.DB, "on")]
        my.fetchall.return_value = [("other",)]
        with self.assertRaises(m.Blocked):
            m.begin(pg, my, True)
        my.execute.assert_called_once_with("SELECT DATABASE()", None)

    def test_decimal(self):
        meta = ("decimal", None, 50, 20, "")
        for text in ("1E30", "1E-21", "NaN", "Infinity"):
            with self.assertRaises(m.Blocked):
                m.normalize(Decimal(text), meta)
        number = Decimal("9" * 30 + "." + "9" * 20 + "00")
        self.assertEqual(m.normalize(number, meta), number)

    def test_utc(self):
        date = datetime(2026, 1, 1, 1, 0, 0, 123456, timezone(timedelta(hours=8)))
        self.assertEqual(m.normalize(date, ("datetime", None, None, None, "")),
                         datetime(2025, 12, 31, 17, 0, 0, 123456))

    def test_json(self):
        self.assertEqual(m.exact_json('{"b":null,"a":1}'), m.exact_json('{"a":1.0,"b":null}'))
        self.assertNotEqual(m.exact_json('[true]'), m.exact_json('[1]'))
        self.assertNotEqual(m.exact_json('123456789012.12345678'), m.exact_json('123456789012.12344'))

    def test_binding_owner(self):
        key, nonce = os.urandom(32), os.urandom(12)
        data = nonce + AESGCM(key).encrypt(nonce, b"test", b"1:store")
        row = dict(owner_id=1, username="store",
                   password_ciphertext="v1:" + base64.b64encode(data).decode())
        with patch.dict(os.environ, MANYIBAO_ENCRYPTION_KEY=base64.b64encode(key).decode()):
            m.check_binding(row)
            with self.assertRaises(m.Blocked):
                m.check_binding(dict(row, owner_id=2))

    def test_pending_version(self):
        pg, my = Mock(), Mock()
        pg.fetchall.return_value = [("53",)]
        my.fetchall.return_value = [(8,)]
        row = dict(target_table="catalog_delivery_suppliers", action="update",
                   record_key='{"delivery_code":"001"}', base_version="53")
        m.pending(pg, my, row, set(), "apply")
        self.assertEqual(row["base_version"], "8")
        with self.assertRaises(m.Blocked):
            m.pending(pg, my, row, set(), "apply")

    def test_legacy_delivery_key(self):
        pg = Mock()
        pg.fetchall.return_value = []
        row = dict(target_table="catalog_delivery_options", action="create", base_version=None,
                   record_key='{"delivery_code":"001"}',
                   data='{"delivery_code":"001","delivery_unit":null}')
        seen = set()
        m.pending(pg, None, row, seen, "plan")
        for key in (row["record_key"], '{"delivery_code":1,"delivery_unit":null}'):
            with self.assertRaises(m.Blocked):
                m.pending(pg, None, dict(row, record_key=key), seen, "plan")
        row["record_key"] = '{"delivery_code":"001","delivery_unit":""}'
        m.pending(pg, None, row, seen, "plan")

    def test_inflight(self):
        for table, row in [("background_tasks", {"status": "QUEUED"}),
                           ("ai_call_usage", {"outcome": "RUNNING"}),
                           ("ai_business_actions", {"state": "PENDING"}),
                           ("ai_messages", {"status": "RUNNING"}),
                           ("app_users", {"id": 1, "created_by_user_id": 1})]:
            with self.assertRaises(m.Blocked):
                m.prepare(table, row, None, None, set(), "apply")
        task = dict(status="FAILED", lease_until=1, execution_token="old")
        m.prepare("background_tasks", task, None, None, set(), "apply")
        self.assertIsNone(task["lease_until"])
        self.assertIsNone(task["execution_token"])

    def test_write_failure_never_commits(self):
        src, dst = Mock(), Mock()
        src.cursor.return_value = MagicMock()
        dst.cursor.return_value = MagicMock()
        with patch.object(m, "source", return_value=src), patch.object(m, "target", return_value=dst), \
                patch.object(m, "begin"), patch.object(m, "inspect", return_value=({}, {})), \
                patch.object(m, "preflight", return_value={}), patch.object(m, "SKIP", set()), \
                patch.object(m, "transfer", side_effect=ValueError("sensitive")):
            with self.assertRaises(m.Blocked) as failure:
                m.run("apply", m.DB)
            self.assertNotIn("sensitive", str(failure.exception))
            dst.commit.assert_not_called()
            dst.rollback.assert_called_once()

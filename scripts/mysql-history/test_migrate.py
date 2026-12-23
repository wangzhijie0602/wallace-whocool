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

    def test_restored_snapshot(self):
        manifest = {"tables": {"t": [1, "hash"]}, "versions": [[3, "42", "42"]]}
        current = [[3, "42", "103"]]
        proof = m.checked_versions(manifest, manifest["tables"], current)
        pg, my = Mock(), Mock()
        pg.fetchall.return_value = [("103",)]
        my.fetchall.return_value = [(1,)]
        row = dict(id=3, target_table="catalog_delivery_suppliers", action="update",
                   record_key='{"delivery_code":"001"}', base_version="42")
        with self.assertRaises(m.Blocked):
            m.pending(pg, my, row, set(), "apply")
        m.pending(pg, my, row, set(), "apply", proof)
        self.assertEqual(row["base_version"], "1")

    def test_restored_snapshot_rejects_drift(self):
        tables = {"t": [1, "hash"]}
        original = {"tables": tables, "versions": [[3, "42", "42"]]}
        for current in ([], [[4, "42", "103"]], [[3, "45", "103"]], [[3, "42", None]]):
            with self.assertRaises(ValueError):
                m.checked_versions(original, tables, current)
        with self.assertRaises(ValueError):
            m.checked_versions(original, {"t": [1, "changed"]}, [[3, "42", "103"]])
        with self.assertRaises(ValueError):
            m.checked_versions(dict(original, versions=[[3, "42", "43"]]), tables, [[3, "42", "103"]])

    def test_backup_authenticated_roundtrip(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory
        from cryptography.exceptions import InvalidTag
        from backup_file import transform

        with TemporaryDirectory() as directory:
            key, source, archive, output = [Path(directory) / name for name in
                                            ("key", "source", "archive", "output")]
            source.write_bytes(os.urandom(512))
            transform("seal", key, source, archive)
            transform("open", key, archive, output)
            self.assertEqual(source.read_bytes(), output.read_bytes())
            with self.assertRaises(FileExistsError):
                transform("open", key, archive, output)
            damaged = bytearray(archive.read_bytes())
            damaged[-1] ^= 1
            archive.write_bytes(damaged)
            rejected = Path(directory) / "rejected"
            with self.assertRaises(InvalidTag):
                transform("open", key, archive, rejected)
            self.assertFalse(rejected.exists())

    def test_preserve_only_builtin_display_names(self):
        defaults = {(1, "ADMIN", "管理员"), (2, "USER", "普通用户"), (3, "SUPER_ADMIN", "超级管理员")}
        renamed = defaults - {(1, "ADMIN", "管理员")} | {(1, "ADMIN", "门店管理")}
        self.assertEqual(m.role_names(renamed, defaults), [("门店管理", 1, "ADMIN", "管理员")])
        with self.assertRaises(m.Blocked):
            m.role_names(defaults, renamed)
        for source in (defaults - {(2, "USER", "普通用户")},
                       defaults - {(3, "SUPER_ADMIN", "超级管理员")} | {(3, "SUPER_ADMIN", "其他")},
                       defaults - {(1, "ADMIN", "管理员")} | {(1, "OTHER", "管理员")}):
            with self.assertRaises(m.Blocked):
                m.role_names(source, defaults)

    def test_retired_defaults_require_exact_target_and_absent_source(self):
        current = {(3, "SUPER_ADMIN", "超级管理员"), (5, "CUSTOM", "自定义")}
        m.check_retired_roles(current, m.DEFAULT_ROLES, m.DEFAULT_GRANTS)
        for extra in [(1, "CUSTOM_2", "其他"), (4, "ADMIN", "管理员"), (2, "USER", "普通用户")]:
            with self.assertRaises(m.Blocked):
                m.check_retired_roles(current | {extra}, m.DEFAULT_ROLES, m.DEFAULT_GRANTS)
        with self.assertRaises(m.Blocked):
            m.check_retired_roles(set(), m.DEFAULT_ROLES, m.DEFAULT_GRANTS)
        with self.assertRaises(m.Blocked):
            m.check_retired_roles(current, current, m.DEFAULT_GRANTS)
        with self.assertRaises(m.Blocked):
            m.check_retired_roles(current, m.DEFAULT_ROLES, m.DEFAULT_GRANTS | {(2, 21)})

    def test_retired_defaults_require_manifest_and_exclude_renaming(self):
        with patch.object(m, "source") as source:
            with self.assertRaises(m.Blocked):
                m.run("apply", m.DB, retired=True)
            with self.assertRaises(m.Blocked):
                m.run("apply", m.DB, "manifest", preserve_names=True, retired=True)
            source.assert_not_called()

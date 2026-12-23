"""在 pg_dump 的同一快照中保存逐表摘要和更新待办的原始版本证据。"""
import hashlib
import json
import os
import subprocess
import sys
from contextlib import closing
from pathlib import Path


def fingerprints(pg, tables):
    # 表名仅来自仓库白名单。先排序行摘要再散列，保留重复行，不依赖扫描顺序。
    result = {}
    for table in sorted(tables):
        pg.execute(f"SELECT sha256(convert_to(to_jsonb(r)::text,'UTF8')) "
                   f"FROM public.{table} r ORDER BY 1")
        digest = hashlib.sha256()
        for item, in pg:
            digest.update(item)
        result[table] = [pg.rowcount, digest.hexdigest()]
    return result


def versions(pg):
    # V81 开发快照只出现过供应商更新。其他类型保留为缺失匹配，恢复时拒绝推断。
    pg.execute("""
        SELECT p.id,p.base_version,s.xmin::text
        FROM catalog_pending_items p
        LEFT JOIN catalog_delivery_suppliers s
          ON p.target_table='catalog_delivery_suppliers'
         AND s.delivery_code=p.record_key->>'delivery_code'
        WHERE p.action='update' ORDER BY p.id
    """)
    return [list(row) for row in pg]


def checked_versions(manifest, current, restored):
    if manifest["tables"] != current:
        raise ValueError("恢复数据与快照不一致")
    original = manifest["versions"]
    if len(original) != len(restored):
        raise ValueError("待办数量不一致")
    result = {}
    for (key, base, previous), (row_id, old, new) in zip(original, restored):
        if (key != row_id or key in result or not previous or base != previous
                or base != old or not new):
            raise ValueError("更新待办过期、缺失或类型不支持")
        result[key] = (base, new)
    return result


def export(directory):
    from migrate import DB, TABLES, SKIP, port, source

    directory.mkdir(mode=0o700)
    archive = directory / "pg.dump"
    with closing(source()) as db, db.cursor() as pg:
        pg.execute("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY")
        pg.execute("SET LOCAL row_security=off")
        pg.execute("SET LOCAL search_path=pg_catalog,public")
        pg.execute("SET LOCAL TIME ZONE 'UTC'")
        pg.execute("SELECT current_database(),current_setting('transaction_read_only')")
        if pg.fetchone() != (DB, "on"):
            raise ValueError("源库错误")
        pg.execute("SELECT tablename FROM pg_tables WHERE schemaname='public'")
        tables = set(TABLES) | SKIP | {"flyway_schema_history"}
        if {name for name, in pg} != tables:
            raise ValueError("源表集合不匹配")
        pg.execute("SELECT pg_export_snapshot()")
        snapshot = pg.fetchone()[0]
        env = dict(PATH=os.environ["PATH"], PGHOSTADDR="127.0.0.1", PGHOST="127.0.0.1",
                   PGUSER=os.environ["PG_DEV_USER"], PGPASSWORD=os.environ["PG_DEV_PASSWORD"],
                   PGPORT=str(port("PG_DEV_PORT")), PGOPTIONS="-c default_transaction_read_only=on")
        subprocess.run(["pg_dump", "--no-password", "--dbname=" + DB, "--format=custom",
                        "--schema=public", "--no-owner", "--no-acl", "--snapshot=" + snapshot,
                        "--file=" + str(archive)], env=env, stderr=subprocess.DEVNULL, check=True)
        manifest = dict(tables=fingerprints(pg, tables), versions=versions(pg))
        (directory / "pg.json.manifest").write_text(json.dumps(manifest), encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("用法 python pg_snapshot.py 新目录")
    try:
        export(Path(sys.argv[1]))
    except Exception as error:
        sys.exit(f"备份未完成，请勿使用该目录。{type(error).__name__}")

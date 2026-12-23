"""将 V81 开发快照导入空的 V13 开发库。只接受本机或隧道端口。"""
import argparse
import base64
import json
import os
import sys
from contextlib import closing, suppress
from datetime import datetime, timezone
from decimal import Decimal
from uuid import UUID

import psycopg
import pymysql
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from psycopg.rows import dict_row

from pg_snapshot import checked_versions, fingerprints, versions as snapshot_versions
from schema import TABLES

DB = "wallace-whocool-dev"
SKIP = {"spring_session", "spring_session_attributes", "manyibao_account_proxies",
        "manyibao_business_cache", "daily_sales_cache"}
KEYS = {"catalog_products": ("code",), "catalog_materials": ("code",),
        "catalog_delivery_suppliers": ("delivery_code",),
        "catalog_supplier_materials": ("manyibao_material_id",),
        "catalog_delivery_options": ("delivery_code", "delivery_unit")}
VERSIONED = set(KEYS) | {"catalog_recipe_lines", "catalog_pending_items"}
SEEDS = {"app_roles": 3, "app_permissions": 22, "app_role_permissions": 15}


class Blocked(Exception):
    """只包含允许输出的静态诊断，禁止附加业务值或驱动异常。"""


def require(ok, message):
    if not ok:
        raise Blocked(message)


def port(name):
    number = int(os.environ[name])
    require(0 < number < 65536, "端口无效")
    return number


def source():
    # 显式指定 hostaddr，防止 libpq 从 PGHOSTADDR 取得另一个地址。
    return psycopg.connect(hostaddr="127.0.0.1", host="127.0.0.1", dbname=DB,
                           port=port("PG_DEV_PORT"), connect_timeout=8,
                           user=os.environ["PG_DEV_USER"], password=os.environ["PG_DEV_PASSWORD"],
                           options="-c default_transaction_read_only=on", autocommit=True)


def target():
    return pymysql.connect(host="127.0.0.1", database=DB, port=port("MYSQL_DEV_PORT"),
                           user=os.environ["MYSQL_DEV_USER"], password=os.environ["MYSQL_DEV_PASSWORD"],
                           connect_timeout=8, read_timeout=120, write_timeout=120,
                           charset="utf8mb4", binary_prefix=True, autocommit=True,
                           ssl={"check_hostname": False})


def rows(cursor, sql, args=None):
    cursor.execute(sql, args)
    return cursor.fetchall()


def scalar(cursor, sql, args=None):
    return rows(cursor, sql, args)[0][0]


def begin(pg, my, write):
    pg.execute("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY")
    pg.execute("SET LOCAL row_security=off")
    pg.execute("SET LOCAL search_path = pg_catalog, public")
    pg.execute("SET LOCAL TIME ZONE 'UTC'")
    pg.execute("SET LOCAL statement_timeout = '90s'")
    require(rows(pg, "SELECT current_database(),current_setting('transaction_read_only')")
            == [(DB, "on")], "源库或只读状态错误")
    require(scalar(my, "SELECT DATABASE()") == DB, "目标库错误")
    require(scalar(my, "SELECT VERSION()").startswith("8.4."), "目标需要 MySQL 8.4")
    require(rows(my, "SHOW SESSION STATUS LIKE 'Ssl_cipher'")[0][1], "MySQL 连接未加密")
    my.execute("SET SESSION time_zone='+00:00', sql_mode='STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION', "
               "foreign_key_checks=1, unique_checks=1, "
               "innodb_lock_wait_timeout=10, information_schema_stats_expiry=0")
    my.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ")
    my.execute("START TRANSACTION READ WRITE" if write else "START TRANSACTION READ ONLY")
    for cur, version in ((pg, 81), (my, 13)):
        history = rows(cur, "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank")
        require(list(history) == [(str(i), True) for i in range(1, version + 1)],
                "Flyway 版本或成功状态不匹配")


def inspect(pg, my):
    expected = set(TABLES) | SKIP | {"flyway_schema_history"}
    tables = rows(pg, "SELECT table_name FROM information_schema.tables "
                      "WHERE table_schema='public' AND table_type='BASE TABLE'")
    require({t for t, in tables} == expected, "源表集合已变化")
    engines = rows(my, "SELECT table_name,engine FROM information_schema.tables "
                       "WHERE table_schema=DATABASE() AND table_type='BASE TABLE'")
    require({t.lower() for t, _ in engines} == expected | {"application_locks"}
            and all(engine == "InnoDB" for _, engine in engines), "目标表集合或事务引擎错误")
    primary = rows(my, "SELECT table_name, column_name FROM information_schema.key_column_usage "
                       "WHERE table_schema=DATABASE() AND constraint_name='PRIMARY' "
                       "ORDER BY table_name, ordinal_position")
    source_types = {(t, c): typ for t, c, typ in rows(pg,
        "SELECT table_name,column_name,data_type FROM information_schema.columns WHERE table_schema='public'")}
    limits = {(t, c): meta for t, c, *meta in rows(my,
        "SELECT table_name,column_name,data_type,character_maximum_length,numeric_precision,"
        "numeric_scale,extra FROM information_schema.columns WHERE table_schema=DATABASE() "
        "AND generation_expression=''")}
    for table, (key, names) in TABLES.items():
        require([c for t, c in primary if t == table] == key.split(), table + " 目标主键不匹配")
        fields = set(names.split())
        require({c for t, c in source_types if t == table} == fields, table + " 源列不匹配")
        if table in VERSIONED:
            fields.add("row_version")
        require({c for t, c in limits if t == table} == fields, table + " 目标列不匹配")
    return source_types, limits


DEFAULT_ROLES = {(1, "ADMIN", "管理员"), (2, "USER", "普通用户"), (3, "SUPER_ADMIN", "超级管理员")}
DEFAULT_GRANTS = {(r, p) for r in (1, 2) for p in range(5, 12)} | {(1, 20)}


def check_retired_roles(source_roles, target_roles, grants):
    # 已撤销的默认角色不能因迁移而重新获得授权。编号或编码有任何复用都需人工处理。
    require(target_roles == DEFAULT_ROLES and grants == DEFAULT_GRANTS, "目标角色或授权已定制")
    require((3, "SUPER_ADMIN", "超级管理员") in source_roles, "保护角色不符")
    require(all(i not in (1, 2) and code.upper() not in ("ADMIN", "USER")
                for i, code, _ in source_roles), "默认角色未全部撤销或编号已复用")


def role_names(source_roles, target_roles):
    # 只允许从空库 V2 默认名称单向迁入，禁止通过改名合并角色或改写自定义目标。
    defaults = DEFAULT_ROLES
    require(target_roles == defaults, "目标角色已定制")
    mapped = {(i, code): name for i, code, name in source_roles}
    changes = []
    for i, code, old in defaults:
        name = mapped.get((i, code))
        require(name and name.strip(), "内置角色编号或编码冲突")
        if name != old:
            require(i != 3 and name not in {n for _, _, n in defaults}, "保护角色或名称冲突")
            changes.append((name, i, code, old))
    return changes


def preflight(pg, my, mode, preserve_names=False, retired=False):
    # 写入时按固定顺序锁定全部范围（包括空表的间隙），等待锁后再读取种子。
    lock = " FOR UPDATE" if mode == "apply" else ""
    locks = rows(my, "SELECT lock_name FROM application_locks" + lock)
    require(set(locks) == {("background_tasks.capacity",), ("catalog_pending_items.write",)},
            "应用锁记录异常")
    if mode != "verify":
        for t in sorted(set(TABLES) | SKIP):
            name = t.upper() if t.startswith("spring_session") else t
            count = scalar(my, f"SELECT COUNT(*) FROM `{name}`" + lock)
            require(count == SEEDS.get(t, 0), t + " 目标非空或初始化状态不符")
    changes = []
    seeds, original = {}, {}
    for t in SEEDS:
        cols = TABLES[t][1].replace(" ", ",")
        original[t] = set(rows(pg, f"SELECT {cols} FROM {t}"))
        # 当前读与上方范围锁保持一致，避免早期快照掩盖其他事务刚提交的种子变更。
        seeds[t] = set(rows(my, f"SELECT {cols} FROM {t}" + lock))
    if mode != "verify":
        require({(i, code) for i, code, _ in seeds["app_roles"]} ==
                {(1, "ADMIN"), (2, "USER"), (3, "SUPER_ADMIN")}, "内置角色不符")
        require(seeds["app_role_permissions"] == DEFAULT_GRANTS, "种子授权已变更")
        if retired:
            check_retired_roles(original["app_roles"], seeds["app_roles"], seeds["app_role_permissions"])
            require(original["app_permissions"] == seeds["app_permissions"], "权限目录不符")
            require(scalar(pg, "SELECT count(*) FROM app_users") > 0, "源端用户为空")
            seeds["app_roles"] = {r for r in seeds["app_roles"] if r[0] == 3}
            seeds["app_role_permissions"] = set()
        elif preserve_names:
            changes = role_names(original["app_roles"], seeds["app_roles"])
            seeds["app_roles"] = {row for row in original["app_roles"] if row[0] in (1, 2, 3)}
    for t in SEEDS:
        require(seeds[t] <= original[t], t + " 内置编号、名称或授权冲突")
    if scalar(pg, "SELECT count(*) FROM app_users"):
        require(scalar(pg, "SELECT count(*) FROM app_user_roles r JOIN app_users u ON u.id=r.user_id "
                           "WHERE role_id=3 AND enabled") == 1, "缺少唯一启用的超级管理员")
    for field, table in (("sales", "sales_records"), ("ledger", "inventory_ledgers"),
                         ("marinade", "marinade_sales_records"), ("demand", "demand_records"),
                         ("scrap", "scrap_records")):
        require(not scalar(pg, f"SELECT EXISTS(SELECT 1 FROM ai_conversations a JOIN {table} b "
                               f"ON b.id=a.{field}_id WHERE (a.owner_id,a.account_id) "
                               "IS DISTINCT FROM (b.owner_id,b.account_id))"), "AI 来源归属不符")
    if retired and mode != "verify":
        print(("预计移除" if mode == "plan" else "事务内移除") + "空库 ADMIN、USER 及 15 条默认授权")
        if mode == "apply":
            # 只在导入事务内清理精确匹配的 V2 种子，后续任一失败都会连同种子一起回滚。
            my.execute("DELETE FROM app_role_permissions WHERE role_id IN (1,2)")
            require(my.rowcount == len(DEFAULT_GRANTS), "授权种子已变化")
            my.execute("DELETE FROM app_roles WHERE (id,code) IN ((1,'ADMIN'),(2,'USER'))")
            require(my.rowcount == 2, "角色种子已变化")
    if changes:
        print(f"保留源端内置角色显示名称 {len(changes)} 项")
        if mode == "apply":
            for change in changes:
                my.execute("UPDATE app_roles SET name=%s WHERE id=%s AND code=%s AND name=%s", change)
                require(my.rowcount == 1, "角色种子已变化")
    return seeds


def check_binding(row):
    # 与 ManyibaoPasswordCipher 的 v1 封装和 AAD 保持一致，只验证认证标签。
    try:
        key = base64.b64decode(os.environ["MANYIBAO_ENCRYPTION_KEY"], validate=True)
        value = row["password_ciphertext"]
        require(len(key) == 32 and value.startswith("v1:"), "绑定密钥或格式错误")
        data = base64.b64decode(value[3:], validate=True)
        aad = f"{row['owner_id']}:{row['username']}".encode()
        AESGCM(key).decrypt(data[:12], data[12:], aad)
    except Exception:
        raise Blocked("绑定凭据校验失败，请核对原密钥及账号归属") from None


def pending(pg, my, row, seen, mode, restored=None):
    table = row["target_table"]
    key = json.loads(row["record_key"])
    # V18 配送待办仅以编码为键，单位保存在 data。统一后才可检查碰撞。
    if table == "catalog_delivery_options" and isinstance(key, dict) and set(key) == {"delivery_code"}:
        data = json.loads(row["data"], parse_float=Decimal)
        require(data.get("delivery_code") == key["delivery_code"] and "delivery_unit" in data,
                "旧配送待办无法确认单位")
        key["delivery_unit"] = data["delivery_unit"]
        row["record_key"] = json.dumps(key, ensure_ascii=False)
    require(table in KEYS and isinstance(key, dict) and set(key) == set(KEYS[table]),
            "待办表或键结构未知")
    values = tuple(key[c] for c in KEYS[table])
    require(all(isinstance(key[c], str) or (c == "delivery_unit" and key[c] is None)
                for c in KEYS[table]), "待办键不是字符串或允许的空值")
    require((table, values) not in seen, "待办业务键重复")
    seen.add((table, values))
    predicate = " AND ".join(f"{c} IS NOT DISTINCT FROM %s" for c in KEYS[table])
    matches = rows(pg, f"SELECT xmin::text FROM {table} WHERE {predicate}", values)
    if row["action"] == "create":
        require(not matches and row["base_version"] is None, "新增待办已存在或带有旧版本")
        return
    expected = row["base_version"]
    if restored is not None:
        # 逻辑恢复会重写 xmin。仅在同一只读事务已核对完整快照和旧版本时接受新版本。
        old, expected = restored.get(row["id"], (None, None))
        require(old == row["base_version"] and expected, "恢复版本证据缺失")
    require(row["action"] == "update"
            and matches == [(expected,)], "更新待办已过期、缺失或不支持")
    if mode != "plan":
        where = " AND ".join(f"{c} <=> %s" for c in KEYS[table])
        versions = rows(my, f"SELECT row_version FROM {table} WHERE {where}", values)
        require(len(versions) == 1, "正式行版本不唯一或缺失")
        row["base_version"] = str(versions[0][0])


def exact_json(text):
    # bool 是 Python int 的子类，单独标记，避免 true 与 1 通过比较。
    def typed(value):
        if isinstance(value, bool):
            return ("bool", value)
        if isinstance(value, list):
            return [typed(v) for v in value]
        if isinstance(value, dict):
            return {k: typed(v) for k, v in value.items()}
        return value
    return typed(json.loads(text, parse_float=Decimal, parse_int=Decimal))


def normalize(value, meta):
    kind, length, precision, scale, extra = meta
    if value is None:
        return None
    if "auto_increment" in extra:
        require(value > 0, "不能保留非正自增 ID")
    if isinstance(value, UUID):
        return str(value)
    if isinstance(value, datetime):
        value = value.astimezone(timezone.utc).replace(tzinfo=None)
    if kind in ("datetime", "date"):
        require(value.year >= 1000, "日期越界")
    if kind in ("varchar", "char"):
        require(len(value) <= length, "字符长度越界")
    if kind == "decimal":
        require(value.is_finite() and value.adjusted() < precision - scale, "定点数范围越界")
        # 只允许舍弃尾零，避免 Decimal 默认上下文在 28 位处先行舍入。
        parts = value.as_tuple()
        excess = -parts.exponent - scale
        require(excess <= 0 or not any(parts.digits[-excess:]), "定点数精度越界")
    return value


def prepare(table, row, pg, my, seen, mode, restored=None):
    if table == "app_users":
        require(row["id"] != row["created_by_user_id"], "创建人不能为本人")
    elif table == "manyibao_accounts":
        check_binding(row)
    elif table == "catalog_pending_items":
        pending(pg, my, row, seen, mode, restored)
    elif table == "background_tasks":
        require(row["status"] in ("SUCCEEDED", "FAILED"), "任务尚未结束")
        row["execution_token"] = row["lease_until"] = None
    elif table == "ai_messages":
        require(row["status"] != "RUNNING", "消息仍在生成")
    elif table == "ai_call_usage":
        require(row["outcome"] != "RUNNING", "AI 调用仍在运行")
    elif table == "ai_business_actions":
        require(row["state"] != "PENDING", "业务动作尚未处理")


def batches(pg, table, fields, types, limits):
    # JSONB 以文本跨驱动传递，避免驱动先转为浮点数。
    select = ",".join(f'"{c}"::text AS "{c}"' if types[table, c] == "jsonb"
                      else f'"{c}"' for c in fields)
    with pg.connection.cursor(name="history", row_factory=dict_row) as stream:
        stream.execute(f"SELECT {select} FROM public.{table}")
        while batch := stream.fetchmany(100):
            yield [{c: normalize(row[c], limits[table, c]) for c in fields} for row in batch]


def quoted(names):
    return ",".join(f"`{name}`" for name in names)


def verify_batch(my, table, pk, fields, batch, json_fields):
    def key(row):
        return tuple(row[c] for c in pk)

    columns = fields + (["row_version"] if table in VERSIONED else [])
    placeholders = ",".join(["(" + ",".join(["%s"] * len(pk)) + ")"] * len(batch))
    sql = f"SELECT {quoted(columns)} FROM {table} WHERE ({quoted(pk)}) IN ({placeholders})"
    found = {}
    for values in rows(my, sql, [v for row in batch for v in key(row)]):
        item = dict(zip(columns, values))
        found[key(item)] = item
    for row in batch:
        other = found.get(key(row))
        require(other and other.get("row_version", 1) == 1, "主键缺失或初始行版本错误")
        for c, val in row.items():
            actual = other[c]
            if c in json_fields and val is not None and actual is not None:
                val, actual = exact_json(val), exact_json(actual)
            require(val == actual, c + " 回读不一致")


def transfer(pg, my, mode, table, types, limits, seeds, restored):
    keys, names = TABLES[table]
    fields = names.split()
    json_fields = {c for c in fields if types[table, c] == "jsonb"}
    insert = f"INSERT INTO {table} ({quoted(fields)}) VALUES ({','.join(['%s'] * len(fields))})"
    seen = set()
    count = 0
    for batch in batches(pg, table, fields, types, limits):
        count += len(batch)
        new = []
        for row in batch:
            prepare(table, row, pg, my, seen, mode, restored)
            for c in json_fields:
                if mode == "plan" and limits[table, c][0] == "json" and row[c] is not None:
                    encoded = scalar(my, "SELECT CAST(%s AS JSON)", (row[c],))
                    require(exact_json(encoded) == exact_json(row[c]), c + " JSON 数值失真")
            if mode == "apply" and (table not in seeds or tuple(row.values()) not in seeds[table]):
                if table == "app_users":
                    row["created_by_user_id"] = None
                new.append(tuple(row.values()))
        if new:
            my.executemany(insert, new)
        if mode != "plan" and table != "app_users":
            verify_batch(my, table, keys.split(), fields, batch, json_fields)
    if table == "app_users" and mode != "plan":
        # 同表外键不保证按主键顺序满足，所有账号落库后再补创建人。
        for batch in batches(pg, table, fields, types, limits):
            if mode == "apply":
                my.executemany("UPDATE app_users SET created_by_user_id=%s WHERE id=%s",
                               [(r["created_by_user_id"], r["id"]) for r in batch
                                if r["created_by_user_id"] is not None])
            verify_batch(my, table, keys.split(), fields, batch, json_fields)
    if mode != "plan":
        require(scalar(my, f"SELECT COUNT(*) FROM {table}") == count, "总行数不一致")
        if count and "id" in fields and "auto_increment" in limits[table, "id"][-1]:
            next_id = scalar(my, "SELECT AUTO_INCREMENT FROM information_schema.tables "
                                 "WHERE table_schema=DATABASE() AND table_name=%s", (table,))
            require(next_id > scalar(my, f"SELECT MAX(id) FROM {table}"), "自增值不安全")
    print(f"{table}  {count}")


def run(mode, confirm, manifest_path=None, preserve_names=False, retired=False):
    require(not retired or (manifest_path and not preserve_names), "撤销默认角色需要独立恢复清单，且不能同时改名")
    require(mode in ("plan", "apply", "verify"), "未知模式")
    write = mode == "apply"
    require(not write or confirm == DB, "写入需要 --confirm wallace-whocool-dev")
    committed = False
    with closing(source()) as src, closing(target()) as dst, src.cursor() as pg, dst.cursor() as my:
        try:
            begin(pg, my, write)
            types, limits = inspect(pg, my)
            restored = None
            if manifest_path:
                with open(manifest_path, encoding="utf-8") as file:
                    manifest = json.load(file)
                tables = set(TABLES) | SKIP | {"flyway_schema_history"}
                try:
                    restored = checked_versions(manifest, fingerprints(pg, tables), snapshot_versions(pg))
                except ValueError:
                    raise Blocked("恢复快照摘要或待办版本证据不匹配") from None
                print(f"已校验恢复快照 {len(tables)} 表，更新待办 {len(restored)} 条")
            seeds = preflight(pg, my, mode, preserve_names, retired)
            for t in sorted(SKIP):
                print(f"跳过 {t}  {scalar(pg, f'SELECT COUNT(*) FROM {t}')}")
            for table in TABLES:
                try:
                    transfer(pg, my, mode, table, types, limits, seeds, restored)
                except Blocked as exc:
                    raise Blocked(f"{table} {exc}") from None
                except Exception as exc:
                    raise Blocked(f"{table} {type(exc).__name__}") from None
            if write:
                try:
                    dst.commit()
                    committed = True
                except Exception:
                    raise Blocked("提交结果未知，请先用 verify 核对") from None
        finally:
            # 提交时如已断线，关闭连接并保留“结果未知”诊断。
            if not committed and dst.open:
                with suppress(pymysql.MySQLError):
                    dst.rollback()
    print({"plan": "只读预检通过，尚未验证写入约束", "apply": "回读通过，已提交",
           "verify": "只读对账通过"}[mode])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["plan", "apply", "verify"], nargs="?", default="plan")
    parser.add_argument("--confirm")
    parser.add_argument("--restored-manifest", help="仅用于隔离恢复副本的同快照清单")
    parser.add_argument("--preserve-role-names", action="store_true", help="保留源端 ADMIN 和 USER 显示名称")
    parser.add_argument("--retired-default-roles", action="store_true", help="仅在隔离空库按源快照移除已撤销的 ADMIN 和 USER")
    args = parser.parse_args()
    try:
        run(args.mode, args.confirm, args.restored_manifest, args.preserve_role_names, args.retired_default_roles)
    except Exception as error:
        # 驱动异常可能回显 SQL、参数或凭据。
        sys.exit(str(error) if isinstance(error, Blocked) else type(error).__name__)

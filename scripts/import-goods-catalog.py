"""Read the source workbook; generate a reviewable, immutable Flyway seed.

Requires openpyxl for extraction only. The running Java application needs no Python.
Existing output files are never overwritten with changed contents.
"""
import argparse
from collections import Counter
from contextlib import closing
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import warnings

import openpyxl


HEADERS = {
    "配方总览": ["商品编码", "商品名称", "物料种类数", "明细记录情况", "配方摘要"],
    "配方明细": ["商品编码", "商品名称", "物料编码", "物料名称", "用量", "单位", "条目摘要", "备注"],
    "商品表": ["商品编码", "商品名称", "明细记录情况", "备注"],
    "物料表": ["物料编码", "物料名称", "标准单位", "备注"],
    "配送表": ["物料编码", "货盘物料名称", "货盘单位", "配送物料编码", "配送物料名称", "规格", "配送单位", "换算系数", "换算单位"],
    "台账表": ["物料Id", "产品名称", "供应商", "联系电话", "保存条件"],
}


def sql(value):
    if value is None or value == "":
        return "NULL"
    if isinstance(value, (int, float, Decimal)) and not isinstance(value, bool):
        number = Decimal(str(value))
        if not number.is_finite():
            raise ValueError("Non-finite number")
        return str(number)
    return "'" + str(value).replace("'", "''") + "'"


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def identifier(value):
    if value is None or str(value).strip() == "":
        raise ValueError("Missing identifier")
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value)


def write_once(path, content):
    """Create the output exclusively, or accept an identical existing file."""
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        with path.open("x", encoding="utf-8", newline="\n") as output:
            output.write(content)
    except FileExistsError:
        if path.read_text(encoding="utf-8") != content:
            raise ValueError(f"Refusing to modify an existing migration/report: {path}")


def generate(source, output, report_path):
    source = Path(source)
    output = Path(output).resolve()
    report_path = Path(report_path).resolve()
    if len({source.resolve(), output, report_path}) != 3:
        raise ValueError("The source workbook, SQL output, and report must use different paths")
    digest = hashlib.sha256(source.read_bytes()).hexdigest()
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", UserWarning)
        with (
            closing(openpyxl.load_workbook(source, read_only=True, data_only=True)) as values_book,
            closing(openpyxl.load_workbook(source, read_only=True, data_only=False)) as formulas_book,
        ):
            if set(values_book.sheetnames) != set(HEADERS):
                raise ValueError("Unexpected worksheet set")
            data, formulas = {}, {}
            for name, expected in HEADERS.items():
                sheet = values_book[name]
                if list(next(sheet.iter_rows(min_row=4, max_row=4, values_only=True))) != expected:
                    raise ValueError(f"Unexpected headers: {name}")
                data[name] = {i: list(row) for i, row in enumerate(sheet.iter_rows(min_row=5, values_only=True), 5)
                              if any(v is not None and v != "" for v in row)}
                formulas[name] = {i: {str(c): v for c, v in enumerate(row)
                                     if isinstance(v, str) and v.startswith("=")}
                                  for i, row in enumerate(formulas_book[name].iter_rows(min_row=5, values_only=True), 5)
                                  if i in data[name]}

    def unique_rows(sheet):
        result = {}
        for i, row in data[sheet].items():
            key = identifier(row[0])
            if key in result:
                raise ValueError(f"Duplicate key in {sheet} row {i}: {key}")
            result[key] = row
        return result

    products = unique_rows("商品表")
    materials = unique_rows("物料表")
    unique_rows("台账表")
    counts = {name: len(rows) for name, rows in data.items()}
    statements = ["-- Generated from database.xlsx; authoritative master data, no Excel formula execution.",
                  f"-- SHA-256: {digest}",
                  "INSERT INTO catalog_imports(source_filename,source_sha256,sheet_counts) VALUES ("
                  + ",".join(map(sql, [source.name, digest, encode(counts)])) + "::jsonb);"]
    import_ref = f"(SELECT id FROM catalog_imports WHERE source_sha256={sql(digest)})"

    def insert(table, columns, rows):
        if not rows:
            return
        statements.append(f"INSERT INTO {table}(import_id,{columns}) VALUES\n" + ",\n".join(
            "(" + import_ref + "," + ",".join(sql(v) for v in row) + ")" for row in rows) + ";")

    insert("catalog_source_rows", "sheet_name,source_row,values_json,formulas_json",
           [(name, i, encode(row), encode(formulas[name][i]))
            for name, rows in data.items() for i, row in rows.items()])
    insert("catalog_products", "code,name,source_status,notes,source_row",
           [(identifier(r[0]), r[1], r[2], r[3], i) for i, r in data["商品表"].items()])
    insert("catalog_materials", "code,name,standard_unit,notes,source_row",
           [(identifier(r[0]), r[1], r[2], r[3], i) for i, r in data["物料表"].items()])
    recipe_counts = Counter()
    for i, r in data["配方明细"].items():
        if identifier(r[0]) not in products or identifier(r[2]) not in materials:
            raise ValueError(f"Unresolved recipe reference: row {i}")
        if isinstance(r[4], bool) or not isinstance(r[4], (int, float)) or r[4] < 0:
            raise ValueError(f"Invalid recipe quantity: row {i}")
        if any(c in formulas["配方明细"][i] for c in ("0", "2", "4")):
            raise ValueError(f"Recipe inputs must not depend on cached formulas: row {i}")
        recipe_counts[identifier(r[0])] += 1
    insert("catalog_recipe_lines", "product_code,material_code,quantity,notes,source_row",
           [(identifier(r[0]), identifier(r[2]), r[4], r[7], i) for i, r in data["配方明细"].items()])
    issues = []
    for i, r in data["配送表"].items():
        material = materials.get(identifier(r[0]))
        if material is None or isinstance(r[7], bool) or not isinstance(r[7], (int, float)) or r[7] <= 0:
            raise ValueError(f"Invalid delivery reference/factor: row {i}")
        if material[2] != r[2] or material[2] != r[8] or not material[2] or not r[6]:
            issues.append(("配送表", i, "UNIT_MISMATCH",
                           f"物料 {r[0]}：标准单位={material[2]}，货盘单位={r[2]}，换算单位={r[8]}；确认前不可直接换算"))
    insert("catalog_delivery_options", "material_code,inventory_name,inventory_unit,delivery_code,delivery_name,specification,delivery_unit,conversion_factor,conversion_unit,source_row",
           [(identifier(r[0]), r[1], r[2], identifier(r[3]), *r[4:], i) for i, r in data["配送表"].items()])
    insert("catalog_ledger_materials", "remote_material_id,name,supplier,contact_phone,storage_condition,source_row",
           [(identifier(r[0]), *r[1:], i) for i, r in data["台账表"].items()])
    for i, r in data["商品表"].items():
        has_recipe = recipe_counts.get(identifier(r[0]), 0) > 0
        if r[2] == "未记录明细" and not has_recipe:
            issues.append(("商品表", i, "RECIPE_MISSING", f"商品 {r[0]}（{r[1]}）尚无配方；用量不可按零处理"))
        elif (r[2] == "已记录明细" and not has_recipe) or (r[2] == "未记录明细" and has_recipe):
            issues.append(("商品表", i, "RECIPE_STATUS_MISMATCH", f"商品 {r[0]}（{r[1]}）原状态={r[2]}，实际配方行数={recipe_counts.get(identifier(r[0]), 0)}"))
    insert("catalog_import_issues", "sheet_name,source_row,issue_code,message", issues)
    report = {
        "source_filename": source.name, "source_sha256": digest, "sheet_counts": counts,
        "raw_row_count": sum(counts.values()), "products_with_recipes": len(recipe_counts),
        "products_without_recipes": len(products) - len(recipe_counts),
        "delivery_options_with_unit_issues": sum(i[2] == "UNIT_MISMATCH" for i in issues),
        "delivery_materials_with_multiple_options": [code for code, n in Counter(identifier(r[0]) for r in data["配送表"].values()).items() if n > 1],
        "issues": [dict(zip(["sheet", "row", "code", "message"], row)) for row in issues],
    }
    # Preflight both files before creating either of them.
    outputs = [(output, "\n\n".join(statements) + "\n"),
               (report_path, json.dumps(report, ensure_ascii=False, indent=2) + "\n")]
    for path, content in outputs:
        if path.exists() and path.read_text(encoding="utf-8") != content:
            raise ValueError(f"Refusing to overwrite existing output: {path}")
    for path, content in outputs:
        write_once(path, content)
    print(json.dumps({k: v for k, v in report.items() if k != "issues"}, ensure_ascii=False))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args()
    generate(args.source, args.output, args.report)

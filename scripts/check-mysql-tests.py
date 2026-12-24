"""在 backend 目录执行，防止 CI 漏跑 MySQL 测试类或跳过数据库用例。"""

from argparse import ArgumentParser
from pathlib import Path
from xml.etree import ElementTree


REPORTS = Path("build/test-results")
MINIMUM_TESTS = {
    "com.wallace.whocool.MysqlApplicationTests": 99,
    "com.wallace.whocool.migration.MysqlMigrationTests": 16,
}


def check(task, minimum):
    missing = set(minimum)
    for path in sorted((REPORTS / task).glob("TEST-*.xml")):
        suite = ElementTree.parse(path).getroot()
        name = suite.attrib["name"]
        count = int(suite.attrib["tests"])
        if count < minimum.get(name, 1):
            raise SystemExit(f"{name} 只执行了 {count} 项，请检查测试发现和过滤条件")
        for field in ("skipped", "failures", "errors"):
            if int(suite.attrib[field]) != 0:
                raise SystemExit(f"{name} {field}={suite.attrib[field]}")
        missing.discard(name)
        print(f"{task} {name} 通过 {count} 项")
    if missing:
        raise SystemExit(f"缺少 {task} 测试报告 {sorted(missing)}")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--browser", action="store_true", help="同时检查桌面和移动端联调报告")
    parser.add_argument("--database", action="store_true", help="检查独立库迁移、并发和 HTTP 验证")
    args = parser.parse_args()
    if args.database:
        check("databaseCheck", {"com.wallace.whocool.migration.DatabaseChecks": 5})
    check("integrationTest", MINIMUM_TESTS)
    if args.browser:
        check("browserTest", {"com.wallace.whocool.MysqlApplicationTests": 2})

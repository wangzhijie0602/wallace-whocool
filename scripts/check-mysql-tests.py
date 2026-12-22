"""在 backend 目录执行，防止 CI 漏跑 MySQL 测试类或跳过数据库用例。"""

from pathlib import Path
from xml.etree import ElementTree


REPORTS = Path("build/test-results/mysqlIntegrationTest")
MINIMUM_TESTS = {
    "com.wallace.whocool.MysqlApplicationTests": 99,
    "com.wallace.whocool.migration.MysqlMigrationTests": 16,
}


def main():
    missing = set(MINIMUM_TESTS)
    for path in sorted(REPORTS.glob("TEST-*.xml")):
        suite = ElementTree.parse(path).getroot()
        name = suite.attrib["name"]
        count = int(suite.attrib["tests"])
        if count < MINIMUM_TESTS.get(name, 1):
            raise SystemExit(f"{name} 只执行了 {count} 项，请检查测试发现和过滤条件")
        for field in ("skipped", "failures", "errors"):
            if int(suite.attrib[field]) != 0:
                raise SystemExit(f"{name} {field}={suite.attrib[field]}")
        missing.discard(name)
        print(f"{name} 通过 {count} 项")
    if missing:
        raise SystemExit(f"缺少 MySQL 测试报告 {sorted(missing)}")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""直接执行 DAO 原 SQL 的内存 SQLite 探针，不覆盖 Android/Room 集成。"""

import datetime as dt
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import sys
import tempfile
import traceback


ROOT = Path(__file__).resolve().parents[1]
DAO = ROOT / "app/src/main/java/io/legado/app/data/dao/ReadRecordDao.kt"
ENTITY = ROOT / "app/src/main/java/io/legado/app/data/entities/readRecord/ReadRecordSession.kt"
OUTPUT = ROOT / "app/build/read-timeline-sql-probe"
PAGE_SIZE = 50


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def extract_query(source):
    # 只接受目标函数紧邻的 @Query 字符串拼接；不接受插值或其他 Kotlin 表达式。
    declaration = re.search(r"\bsuspend\s+fun\s+getFilteredSessionsBefore\s*\(", source)
    if declaration is None:
        raise AssertionError("Target DAO method not found")
    annotation_start = source.rfind("@Query(", 0, declaration.start())
    if annotation_start < 0:
        raise AssertionError("Target @Query not found")
    annotation = source[annotation_start:declaration.start()]
    body = re.fullmatch(r"@Query\(\s*(.*?)\s*\)\s*", annotation, re.S)
    if body is None:
        raise AssertionError("@Query is not immediately before target method")
    expression = body.group(1)
    literal = r'"(?:[^"\\]|\\.)*"'
    if re.fullmatch(rf"\s*{literal}(?:\s*\+\s*{literal})*\s*", expression) is None:
        raise AssertionError("Unsupported Kotlin @Query expression; do not rewrite SQL")
    pieces = re.findall(literal, expression)
    if any("$" in piece for piece in pieces):
        raise AssertionError("Kotlin string interpolation is not supported")
    sql = "".join(json.loads(piece) for piece in pieces)
    return sql, source.count("\n", 0, annotation_start) + 1


def ordered_ids(rows):
    # 期望顺序只由独立构造的预期记录集合排序产生，不模拟 SQL 过滤器。
    return [row[0] for row in sorted(rows, key=lambda row: (row[4], row[0]), reverse=True)]


def probe_case(connection, sql, name, rows, expected_rows, query="", date_filter=None):
    connection.execute("DELETE FROM readRecordSession")
    connection.executemany(
        "INSERT INTO readRecordSession (id,deviceId,bookName,bookAuthor,startTime) VALUES (?,?,?,?,?)",
        rows,
    )
    expected = ordered_ids(expected_rows)
    actual = []
    keys = []
    pages = []
    before_time = None
    before_id = None
    # 有界循环确保失效的游标不会无限重复读取。
    for _ in range(len(rows) + 2):
        params = {
            "query": query,
            "dateFilter": date_filter,
            "beforeTimestamp": before_time,
            "beforeId": before_id,
            "limit": PAGE_SIZE,
        }
        page = connection.execute(sql, params).fetchall()
        assert len(page) <= PAGE_SIZE, f"{name}: page exceeds requested limit"
        page_ids = [row[0] for row in page]
        pages.append({"cursor": [before_time, before_id], "ids": page_ids})
        if not page:
            break
        for row in page:
            key = (row[4], row[0])
            if keys:
                assert keys[-1] > key, f"{name}: not strictly descending: {keys[-1]} -> {key}"
            keys.append(key)
            actual.append(row[0])
        before_time, before_id = page[-1][4], page[-1][0]
    else:
        raise AssertionError(f"{name}: cursor did not terminate")
    assert len(actual) == len(set(actual)), f"{name}: duplicate ids"
    assert set(actual) == set(expected), f"{name}: missing or unexpected ids"
    assert actual == expected, f"{name}: order mismatch"
    assert pages[-1]["ids"] == [], f"{name}: terminal page not empty"
    return {
        "name": name,
        "query": query,
        "dateFilter": date_filter,
        "fixtureCount": len(rows),
        "expectedCount": len(expected),
        "actualCount": len(actual),
        "pageSizes": [len(page["ids"]) for page in pages],
        "pages": pages,
        "status": "PASS",
    }


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    run = Path(tempfile.mkdtemp(prefix="run-", dir=OUTPUT))
    log_file = (run / "probe.log").open("w", encoding="utf-8")

    def log(message):
        print(message, flush=True)
        log_file.write(message + "\n")
        log_file.flush()

    inputs = {path: path.read_bytes() for path in (DAO, ENTITY)}
    before = {str(path.relative_to(ROOT)): digest(raw) for path, raw in inputs.items()}
    (run / "sources-before.json").write_text(json.dumps(before, indent=2) + "\n", encoding="utf-8")
    result = 1
    cases = []
    try:
        sql, line = extract_query(inputs[DAO].decode("utf-8"))
        (run / "extracted-query.sql").write_text(sql, encoding="utf-8")
        (run / "dao-source.kt").write_bytes(inputs[DAO])
        command = f'"{sys.executable}" "{Path(__file__).resolve()}"'
        (run / "command.txt").write_text(command + "\n", encoding="utf-8")
        log(f"Command: {command}")
        log(f"Artifacts: {run}")
        log(f"Python: {sys.version}")
        log(f"SQLite: {sqlite3.sqlite_version}")
        log(f"Source: {DAO}:{line}; SHA256={before[str(DAO.relative_to(ROOT))]}")
        log(f"SQL SHA256: {digest(sql.encode('utf-8'))}")
        log("Scope: actual SQLite in-memory executes DAO @Query SQL; NOT Android/Room integration")
        log("Docs: Context7 monthly quota exhausted; sqlite3 documentation not checked online")
        with sqlite3.connect(":memory:") as connection:
            # 按真实实体字段建立最小表；不假装验证 Room 注解、迁移或生成 DAO。
            connection.execute(
                "CREATE TABLE readRecordSession ("
                "id INTEGER PRIMARY KEY, deviceId TEXT NOT NULL DEFAULT '', "
                "bookName TEXT NOT NULL DEFAULT '', bookAuthor TEXT NOT NULL DEFAULT '', "
                "startTime INTEGER NOT NULL DEFAULT 0, endTime INTEGER NOT NULL DEFAULT 0, "
                "words INTEGER NOT NULL DEFAULT 0, durChapterTitle TEXT NOT NULL DEFAULT '')"
            )
            same = [(i, "device", "same", "author", 1705320000000) for i in range(1, 128)]
            mixed = [(i, "device", "mixed", "author", 1705320000000 + (i % 7) * 1000) for i in range(1, 204)]
            fixtures = []
            buckets = {}
            next_id = 1001
            for label, day, count, title, author in (
                ("d1_name", 15, 73, "Needle title marker", "other"),
                ("d1_author", 15, 67, "other", "Needle author marker"),
                ("d1_other", 15, 11, "other", "other"),
                ("d2_name", 16, 59, "Needle title marker", "other"),
                ("d2_other", 16, 17, "other", "other"),
                ("d3_author", 17, 19, "other", "Needle author marker"),
            ):
                base = int(dt.datetime(2024, 1, day, 12).timestamp() * 1000)
                # 让日期预期在本机时区明确，并记录 SQLite localtime 实际结果。
                sqlite_day = connection.execute(
                    "SELECT date(? / 1000, 'unixepoch', 'localtime')", (base,)
                ).fetchone()[0]
                assert sqlite_day == f"2024-01-{day}", (label, sqlite_day)
                group = [(next_id + i, "device", title, author, base + (i % 3) * 1000) for i in range(count)]
                next_id += count
                fixtures.extend(group)
                buckets[label] = group
            day1 = buckets["d1_name"] + buckets["d1_author"] + buckets["d1_other"]
            matches = buckets["d1_name"] + buckets["d1_author"] + buckets["d2_name"] + buckets["d3_author"]
            scenarios = [
                ("same_timestamp_127_page_50", same, same, "", None),
                ("mixed_timestamps_203", mixed, mixed, "", None),
                ("exact_two_pages_then_empty", same[:100], same[:100], "", None),
                ("empty_table", [], [], "", None),
                ("query_name_or_author", fixtures, matches, "Needle", None),
                ("query_name_only", fixtures, buckets["d1_name"] + buckets["d2_name"], "title marker", None),
                ("query_author_only", fixtures, buckets["d1_author"] + buckets["d3_author"], "author marker", None),
                ("date_only", fixtures, day1, "", "2024-01-15"),
                ("query_and_date", fixtures, buckets["d1_name"] + buckets["d1_author"], "Needle", "2024-01-15"),
                ("query_no_match", fixtures, [], "No such book", None),
                ("date_no_match", fixtures, [], "", "2024-01-18"),
            ]
            for name, rows, expected, query, date_filter in scenarios:
                case = probe_case(connection, sql, name, rows, expected, query, date_filter)
                cases.append(case)
                log(f"PASS {name}: records={case['actualCount']}; pages={case['pageSizes']}")
        result = 0
    except Exception:
        log(traceback.format_exc())
    finally:
        after = {str(path.relative_to(ROOT)): digest(path.read_bytes()) for path in inputs}
        (run / "sources-after.json").write_text(json.dumps(after, indent=2) + "\n", encoding="utf-8")
        if before != after:
            log("FAIL: source changed during execution; rerun required")
            result = 3
        (run / "results.json").write_text(json.dumps(cases, indent=2) + "\n", encoding="utf-8")
        log(f"Exit: {result}; completed cases: {len(cases)}; input hashes unchanged: {before == after}")
        log_file.close()
    return result


if __name__ == "__main__":
    sys.exit(main())

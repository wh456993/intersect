#!/usr/bin/env python3
"""Intersect 的死代码 / 重复块自查.

只做字面与正则层面的检查,不解析 Kotlin 语法:输出的是「值得人看一眼的清单」,
不是编译器的判定.发现问题也不以非零码退出,方便挂在任何流水线上当报告用.

用法:
    python3 tools/deadcode_scan.py              Markdown 到 stdout
    python3 tools/deadcode_scan.py --limit 60   每节最多列多少条(默认 40)

检查项:
    1 顶层声明全仓零引用(main 声明,test / androidTest / Manifest 也算引用来源)
    2 未使用 import(排除 getValue / setValue 这两个委托操作符)
    3 未被引用的 res/ 文件(values 里的 key 逐个查)
    4 EnStrings 里未被引用的 key
    5 归一化 14 行窗口的重复块统计
"""

import collections
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main")
TEST_DIRS = [
    os.path.join(ROOT, "app", "src", "test"),
    os.path.join(ROOT, "app", "src", "androidTest"),
]
RES = os.path.join(MAIN, "res")
MANIFEST = os.path.join(MAIN, "AndroidManifest.xml")
EN_STRINGS = os.path.join(MAIN, "java", "com", "reimei", "intersect", "i18n", "EnStrings.kt")

WINDOW = 14

# Compose 的委托操作符由编译器使用,源码里不出现名字,不能算未使用
IMPORT_DELEGATES = {"getValue", "setValue"}

MODIFIERS = (
    "internal|public|private|protected|expect|actual|inline|abstract|open|sealed|data|value|"
    "enum|annotation|const|suspend|operator|infix|tailrec|external|lateinit|override"
)

DECL = re.compile(
    r"^(?:@[A-Za-z_][\w.]*(?:\([^)]*\))?\s+)?"
    r"(?:(?:" + MODIFIERS + r")\s+)*"
    r"(class|object|interface|fun|val|var)\s+(.+)$"
)

IMPORT = re.compile(r"^import\s+([\w.]+)(?:\s+as\s+(\w+))?\s*$")

VALUES_ENTRY = re.compile(
    r"<(?:string|color|dimen|style|bool|integer|string-array|integer-array|plurals|array)"
    r"\s+name=\"([^\"]+)\""
)

EXACT_ENTRY = re.compile(r'^\s*"((?:[^"\\]|\\.)*)"\s+to\s', re.MULTILINE)


def read(path):
    """读文本;读不到就给空串(缺文件不该让整份报告挂掉)."""
    try:
        with open(path, "r", encoding="utf-8") as handle:
            return handle.read()
    except (OSError, UnicodeDecodeError):
        return ""


def walk(directory, suffixes):
    found = []
    if not os.path.isdir(directory):
        return found
    for base, _dirs, files in os.walk(directory):
        for name in files:
            if name.endswith(suffixes):
                found.append(os.path.join(base, name))
    found.sort()
    return found


def rel(path):
    return os.path.relpath(path, ROOT).replace(os.sep, "/")


def word_pattern(token):
    # Kotlin 里的引用不只出现在行内,还会以 `"$NAME"` 的字符串模板形式出现,
    # 所以边界只按标识符字符划,不把 `$` 算进边界
    return re.compile(r"(?<![A-Za-z0-9_])" + re.escape(token) + r"(?![A-Za-z0-9_])")


# ---- 语料 ----
MAIN_KT = walk(os.path.join(MAIN, "java"), (".kt",))
TEST_KT = []
for _dir in TEST_DIRS:
    TEST_KT.extend(walk(_dir, (".kt",)))
ALL_KT = MAIN_KT + TEST_KT

TEXTS = {}
for _path in ALL_KT:
    TEXTS[_path] = read(_path)

CORPUS = "\n".join(TEXTS.values()) + "\n" + read(MANIFEST)


def decl_name(kind, rest):
    """从声明行的剩余部分里取出名字(不含泛型参数、接收者与参数表)."""
    rest = rest.strip()
    # `fun interface Foo` 是 SAM 接口,不是函数
    if rest.startswith("interface "):
        rest = rest[len("interface "):].strip()
        kind = "interface"
    if rest.startswith("<"):
        close = rest.find(">")
        if close > 0:
            rest = rest[close + 1:].strip()
    if kind in ("fun", "val", "var"):
        head = re.split(r"[(<:=]", rest, maxsplit=1)[0].strip()
        if not head:
            return ""
        return head.split(".")[-1].strip()
    match = re.match(r"[A-Za-z_]\w*", rest)
    return match.group(0) if match else ""


def section_unreferenced_decls(limit):
    print("## 1 顶层声明全仓零引用\n")
    rows = []
    seen = set()
    for path in MAIN_KT:
        for raw in TEXTS[path].split("\n"):
            if not raw or raw[0].isspace():
                continue
            line = raw.strip()
            if line.startswith(("//", "*", "/*", "*/")):
                continue
            match = DECL.match(line)
            if not match:
                continue
            kind = match.group(1)
            name = decl_name(kind, match.group(2))
            if len(name) < 3 or name in seen:
                continue
            seen.add(name)
            hits = len(word_pattern(name).findall(CORPUS))
            if hits <= 1:
                rows.append((rel(path), kind, name))
    if not rows:
        print("没有发现零引用的顶层声明.\n")
        return
    print("共 %d 条(声明自身算一次引用,计到 1 即零引用):\n" % len(rows))
    for path, kind, name in rows[:limit]:
        print("- `%s` %s %s" % (name, kind, path))
    if len(rows) > limit:
        print("- ... 还有 %d 条" % (len(rows) - limit))
    print("")


def section_unused_imports(limit):
    print("## 2 未使用 import\n")
    rows = []
    for path in MAIN_KT:
        lines = TEXTS[path].split("\n")
        body = "\n".join([line for line in lines if not line.startswith("import ")])
        for raw in lines:
            match = IMPORT.match(raw.strip())
            if not match:
                continue
            full = match.group(1)
            alias = match.group(2)
            if full.endswith(".*"):
                continue
            simple = alias if alias else full.split(".")[-1]
            if simple in IMPORT_DELEGATES:
                continue
            if word_pattern(simple).search(body):
                continue
            rows.append((rel(path), full))
    if not rows:
        print("没有发现未使用的 import.\n")
        return
    print("共 %d 条:\n" % len(rows))
    for path, full in rows[:limit]:
        print("- `%s`  %s" % (full, path))
    if len(rows) > limit:
        print("- ... 还有 %d 条" % (len(rows) - limit))
    print("")


def section_unused_res(limit):
    print("## 3 未被引用的 res/ 文件\n")
    res_files = walk(RES, (".xml", ".png", ".webp", ".jpg", ".jpeg"))
    res_texts = {}
    for path in res_files:
        if path.endswith(".xml"):
            res_texts[path] = read(path)
    blob = "\n".join([TEXTS[p] for p in MAIN_KT]) + "\n"
    blob += "\n".join(res_texts.values()) + "\n" + read(MANIFEST)

    rows = []
    for path in res_files:
        folder = os.path.basename(os.path.dirname(path))
        stem = os.path.splitext(os.path.basename(path))[0]
        if folder.startswith("values"):
            # values 里的每一条 key 单独判定:定义本身算一次出现,计到 1 即没人引用
            for token in VALUES_ENTRY.findall(res_texts.get(path, "")):
                if len(word_pattern(token).findall(blob)) <= 1:
                    rows.append((rel(path), token))
            continue
        token = stem.split(".")[0]
        if not token:
            continue
        if not word_pattern(token).search(blob):
            rows.append((rel(path), token))
    if not rows:
        print("没有发现未被引用的资源.\n")
        return
    print("共 %d 条:\n" % len(rows))
    for path, token in rows[:limit]:
        print("- `%s`  %s" % (token, path))
    if len(rows) > limit:
        print("- ... 还有 %d 条" % (len(rows) - limit))
    print("")


def section_unused_strings(limit):
    print("## 4 EnStrings 未被引用的 key\n")
    text = read(EN_STRINGS)
    start = text.find("val exact")
    end = text.find("val patterns")
    block = text[start:end] if start >= 0 and end > start else text
    keys = EXACT_ENTRY.findall(block)
    corpus = "\n".join([TEXTS[p] for p in MAIN_KT if p != EN_STRINGS])
    rows = []
    for key in keys:
        if len(key) < 2:
            continue
        # 中文原文即 key. 只要求出现 `"key`(左引号 + key):不少文案是
        # `"备份失败:${message}"` 这种拼接写法,只比整串字面量会把它们全算成未引用
        if ('"' + key) in corpus:
            continue
        rows.append(key)
    if not rows:
        print("没有发现未被引用的 key.\n")
        return
    print("共 %d 条(共 %d 个 key):\n" % (len(rows), len(keys)))
    for key in rows[:limit]:
        print("- `%s`" % key)
    if len(rows) > limit:
        print("- ... 还有 %d 条" % (len(rows) - limit))
    print("")


def normalize(line):
    return re.sub(r"\s+", " ", line.strip())


def is_noise(line):
    if not line:
        return True
    if line.startswith(("import ", "package ", "//", "/*", "*/", "*", "@")):
        return True
    if re.fullmatch(r"[(){}\[\],;:.=<>|&+\-/]+", line):
        return True
    return False


def section_duplicate_blocks(limit):
    print("## 5 归一化 %d 行窗口的重复块\n" % WINDOW)
    windows = collections.defaultdict(list)
    total = 0
    for path in MAIN_KT:
        lines = []
        for raw in TEXTS[path].split("\n"):
            line = normalize(raw)
            if is_noise(line):
                continue
            lines.append(line)
        for index in range(0, len(lines) - WINDOW + 1):
            windows[tuple(lines[index:index + WINDOW])].append((rel(path), index))
            total += 1
    if total == 0:
        print("窗口数为 0,检查目录是否指对了.\n")
        return
    duplicated = [(chunk, places) for chunk, places in windows.items() if len(places) > 1]
    duplicated.sort(key=lambda item: (-len(item[1]), item[1][0][0]))
    dup_windows = sum(len(places) for _chunk, places in duplicated)
    print(
        "窗口总数 %d,重复窗口 %d(%d 组),占比 %.1f%%. 每组列出前两处位置与首行:\n"
        % (total, dup_windows, len(duplicated), 100.0 * dup_windows / total)
    )
    if not duplicated:
        print("没有跨位置的重复窗口.\n")
        return
    for chunk, places in duplicated[:limit]:
        first = places[0]
        second = places[1]
        print(
            "- %d 处: %s:%d 与 %s:%d  首行 `%s`"
            % (len(places), first[0], first[1] + 1, second[0], second[1] + 1, chunk[0][:70])
        )
    if len(duplicated) > limit:
        print("- ... 还有 %d 组" % (len(duplicated) - limit))
    print("")


def main(argv):
    limit = 40
    if "--limit" in argv:
        index = argv.index("--limit")
        if index + 1 < len(argv):
            try:
                limit = max(1, int(argv[index + 1]))
            except ValueError:
                limit = 40
    print("# Intersect 死代码 / 重复块自查\n")
    print("扫描 main 源文件 %d 个,test/androidTest %d 个.窗口 %d 行.\n"
          % (len(MAIN_KT), len(TEST_KT), WINDOW))
    checks = (
        ("顶层声明", section_unreferenced_decls),
        ("未使用 import", section_unused_imports),
        ("未引用资源", section_unused_res),
        ("未引用文案", section_unused_strings),
        ("重复块", section_duplicate_blocks),
    )
    for title, check in checks:
        try:
            check(limit)
        except Exception as error:  # noqa: BLE001 - 单项检查失败不该拖垮整份报告
            print("## %s\n" % title)
            print("> 本节检查失败: %r\n" % (error,))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

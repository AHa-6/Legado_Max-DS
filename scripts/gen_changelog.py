#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""根据 git 提交生成更新日志，写入应用内 assets 的 updateLog.md。

设计要点：
1. 只取「约定式提交」里对用户可见的类型（feat / fix / perf），
   chore、ci、docs、style、refactor、test 一律丢弃 —— 它们对用户没有意义。
2. 以日期分组，格式沿用仓库既有写法：
       **2026/12/2**
       - fix(debug): 修正泄漏产物导出路径
3. 顶部有固定头（版本号、SDK、依赖版本），生成内容插在头之后的第一个日期块之前。
4. 幂等：若某条提交的文本已存在于文件中，则不重复写入。这样即使同一批
   提交被反复处理，也不会堆出重复条目。
5. 不修改历史条目，只往最前面插新日期块。

用法（CI 中）：
    python3 tools/gen_changelog.py --from <base_sha> --to HEAD --write
仅预览不写盘：
    python3 tools/gen_changelog.py --from <base_sha> --to HEAD
"""
import argparse
import re
import subprocess
import sys
from datetime import datetime, timezone, timedelta

# 对用户可见的类型；其余全部丢弃
KEEP_TYPES = {"feat", "fix", "perf"}
TYPE_LABEL = {"feat": "feat", "fix": "fix", "perf": "perf"}

LOG_PATH = "app/src/main/assets/web/help/md/updateLog.md"
CST = timezone(timedelta(hours=8))

# 约定式提交：type(scope)!: subject
CONV_RE = re.compile(r"^(?P<type>[a-zA-Z]+)(?:\((?P<scope>[^)]*)\))?(?P<bang>!)?:\s*(?P<subject>.+)$")

# 判定「这条提交是同步上游」：subject 或 scope 里出现这些词。
UPSTREAM_RE = re.compile(r"合并上游|同步上游|合入上游|上游同步")

# 日志里的日期标题行：**2026/11/19**
DATE_RE = re.compile(r"^\*\*\d{4}/\d{1,2}/\d{1,2}\*\*$")


def run_git(args):
    out = subprocess.run(
        ["git"] + args, capture_output=True, text=True, encoding="utf-8", errors="replace"
    )
    if out.returncode != 0:
        raise SystemExit(f"git {' '.join(args)} failed: {out.stderr.strip()}")
    return out.stdout


def commits_between(base, head):
    """返回 [(sha, date_str, message)]，按时间正序。"""
    # %x00 作为字段分隔，%x1e 作为提交分隔，避免消息里的换行干扰解析
    fmt = "%H%x00%aI%x00%B%x1e"
    raw = run_git(["log", f"{base}..{head}", f"--pretty=format:{fmt}"])
    items = []
    for chunk in raw.split("\x1e"):
        chunk = chunk.strip("\n")
        if not chunk:
            continue
        parts = chunk.split("\x00")
        if len(parts) < 3:
            continue
        sha, iso, msg = parts[0], parts[1], parts[2]
        items.append((sha, iso, msg.strip()))
    items.reverse()
    return items


def parse_entry(msg):
    """把一条提交消息转成 (date_str, line) 或 None（不可见则丢弃）。"""
    first = msg.split("\n")[0].strip()
    m = CONV_RE.match(first)
    if not m:
        return None
    ctype = m.group("type").lower()
    if ctype not in KEEP_TYPES:
        return None
    scope = (m.group("scope") or "").strip()
    subject = m.group("subject").strip().rstrip("。.")
    if not subject:
        return None
    # 合并上游的提交单独标注来源，便于区分「蝶书自己改的」和「跟着上游走的」
    if UPSTREAM_RE.search(subject) or UPSTREAM_RE.search(scope):
        return f"- （合并上游）{subject}"
    prefix = TYPE_LABEL[ctype] + (f"({scope})" if scope else "")
    return f"- {prefix}: {subject}"


def date_of(iso):
    dt = datetime.fromisoformat(iso).astimezone(CST)
    # 仓库既有写法不补零：2026/11/8、2026/11/19
    return f"{dt.year}/{dt.month}/{dt.day}"


def build_blocks(commits):
    """按日期聚合，返回 [(date_str, [line, ...])]，日期新→旧。"""
    order = []
    grouped = {}
    for _sha, iso, msg in commits:
        line = parse_entry(msg)
        if not line:
            continue
        d = date_of(iso)
        if d not in grouped:
            grouped[d] = []
            order.append(d)
        if line not in grouped[d]:  # 同日去重
            grouped[d].append(line)
    # 按真实日期排序（字符串排序不可靠）
    def key(d):
        y, m, dd = d.split("/")
        return (int(y), int(m), int(dd))
    order.sort(key=key, reverse=True)
    return [(d, grouped[d]) for d in order]


def insert_into_log(text, blocks):
    """把新日期块插到头之后、第一个日期块之前；已存在的行不重复写。"""
    lines = text.split("\n")
    # 找第一个日期行：形如 **2026/11/19**
    date_re = re.compile(r"^\*\*\d{4}/\d{1,2}/\d{1,2}\*\*$")
    first_date_idx = None
    for i, ln in enumerate(lines):
        if date_re.match(ln.strip()):
            first_date_idx = i
            break
    if first_date_idx is None:
        # 没有历史日期块，直接追加到末尾
        head = text.rstrip("\n")
        body = []
        for d, items in blocks:
            body.append("")
            body.append(f"**{d}**")
            body.extend(items)
        return head + "\n" + "\n".join(body) + "\n"

    # 收集文件里已有的条目文本，用于幂等去重
    existing = set()
    for ln in lines:
        s = ln.strip()
        if s.startswith("- "):
            existing.add(s)

    new_lines = []
    for d, items in blocks:
        fresh = [x for x in items if x not in existing]
        if not fresh:
            continue
        new_lines.append(f"**{d}**")
        new_lines.extend(fresh)
        new_lines.append("")
        existing.update(fresh)

    if not new_lines:
        return text

    # 同一天已经在日志里出现过：直接把新条目并进那一段，不要再起一个同名日期标题。
    # 否则一天连续推几次就会堆出多个 **2026/12/6**，读起来像不同的日子。
    merged = merge_same_day(lines, new_lines)
    if merged is not None:
        return merged

    head_part = lines[:first_date_idx]
    tail_part = lines[first_date_idx:]
    # 去掉头尾多余的空白，保证拼接后只有一个空行分隔
    while head_part and head_part[-1].strip() == "":
        head_part.pop()
    out = head_part + [""] + new_lines + tail_part
    return "\n".join(out)


def merge_same_day(lines, new_lines):
    """把同日新条目并入已有日期块；没有可并入的日期时返回 None。"""
    # 把 new_lines 拆成 {日期: [条目...]}，保持出现顺序
    pending = {}
    order = []
    cur = None
    for ln in new_lines:
        s = ln.strip()
        m = DATE_RE.match(s)
        if m:
            cur = s[2:-2]
            if cur not in pending:
                pending[cur] = []
                order.append(cur)
        elif s.startswith("- ") and cur:
            pending[cur].append(ln)
    if not pending:
        return None

    out = list(lines)
    merged_any = False
    for d in order:
        items = pending[d]
        if not items:
            continue
        header = f"**{d}**"
        # 找已有同名日期块
        idx = None
        for i, ln in enumerate(out):
            if ln.strip() == header:
                idx = i
                break
        if idx is None:
            continue
        # 插到该块最后一条 "- " 之后，保持块内连续
        insert_at = idx + 1
        for i in range(idx + 1, len(out)):
            s = out[i].strip()
            if DATE_RE.match(s):
                break
            if s.startswith("- "):
                insert_at = i + 1
        out[insert_at:insert_at] = items
        merged_any = True

    if not merged_any:
        return None
    return "\n".join(out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="base", required=True)
    ap.add_argument("--to", dest="head", default="HEAD")
    ap.add_argument("--write", action="store_true")
    ap.add_argument("--path", default=LOG_PATH)
    ap.add_argument(
        "--release-notes",
        default=None,
        help="把本次变更写成 GitHub Release 说明，写入该文件（不带日期标题）",
    )
    args = ap.parse_args()

    commits = commits_between(args.base, args.head)
    blocks = build_blocks(commits)
    if not blocks:
        print("NO_VISIBLE_CHANGES")
        if args.release_notes:
            # Release 说明不能为空，给一句占位
            with open(args.release_notes, "w", encoding="utf-8") as f:
                f.write("本次提交没有影响用户可见行为的改动。\n")
        return

    for d, items in blocks:
        print(f"**{d}**")
        for it in items:
            print(it)

    if args.release_notes:
        # Release 说明：读者是在决定要不要下载，所以只列条目，不加日期分节
        lines = []
        for _d, items in blocks:
            for it in items:
                lines.append(it)
        with open(args.release_notes, "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        print("RELEASE_NOTES", args.release_notes)

    if not args.write:
        return

    try:
        with open(args.path, encoding="utf-8") as f:
            text = f.read()
    except FileNotFoundError:
        print(f"LOG_NOT_FOUND: {args.path}", file=sys.stderr)
        raise SystemExit(1)

    updated = insert_into_log(text, blocks)
    if updated == text:
        print("UNCHANGED")
        return
    with open(args.path, "w", encoding="utf-8") as f:
        f.write(updated)
    print("WROTE", args.path)


if __name__ == "__main__":
    main()
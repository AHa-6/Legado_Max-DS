#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""对 gen_changelog.py 的核心纯函数做离线自测（不需要 git）。

覆盖：
1. 约定式提交解析：feat/fix/perf 保留，chore/ci/docs 丢弃
2. scope 与无 scope 两种前缀
3. 中文标点收尾被去掉
4. 按日期插入到第一个日期块之前
5. 幂等：同样输入跑两次，文件不变
"""
import importlib.util
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("gen_changelog", HERE / "gen_changelog.py")
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

failures = []


def check(name, got, want):
    if got != want:
        failures.append(f"{name}\n  got : {got!r}\n  want: {want!r}")
    else:
        print(f"OK  {name}")


# --- 1. 解析 ---
check(
    "feat 带 scope",
    mod.parse_entry("feat(debug): 新增 LEAK 分类"),
    "- feat(debug): 新增 LEAK 分类",
)
check(
    "fix 无 scope",
    mod.parse_entry("fix: 修正导出路径"),
    "- fix: 修正导出路径",
)
check("chore 丢弃", mod.parse_entry("chore: 清理临时文件"), None)
check("ci 丢弃", mod.parse_entry("ci: 改工作流触发方式"), None)
check("docs 丢弃", mod.parse_entry("docs: 更新说明"), None)
check("非约定式丢弃", mod.parse_entry("随便写一句"), None)
check(
    "中文句号收尾被去掉",
    mod.parse_entry("fix(阅读): 修复某个问题。"),
    "- fix(阅读): 修复某个问题",
)
check(
    "多行只取首行",
    mod.parse_entry("fix: 首行标题\n\n正文说明\n第二段"),
    "- fix: 首行标题",
)
check(
    "perf 保留",
    mod.parse_entry("perf(渲染): 减少一次布局"),
    "- perf(渲染): 减少一次布局",
)

# --- 2. 日期格式（不补零）---
check(
    "日期不补零",
    mod.date_of("2026-12-02T15:13:28Z"),
    "2026/12/2",
)
check(
    "日期双位月日",
    mod.date_of("2026-11-19T03:00:00Z"),
    "2026/11/19",
)

# --- 3. 插入与幂等 ---
sample = """# 更新日志
### cronet版本: 128.0.6613.40

**2026/11/19**
- fix(阅读界面): 旧条目甲
- fix(阅读界面): 旧条目乙
"""
blocks = [("2026/12/2", ["- fix(debug): 新条目一", "- feat(debug): 新条目二"])]
once = mod.insert_into_log(sample, blocks)

expect_head = "# 更新日志\n### cronet版本: 128.0.6613.40\n\n**2026/12/2**\n- fix(debug): 新条目一\n- feat(debug): 新条目二\n\n**2026/11/19**"
check("新块插在旧日期之前", once.startswith(expect_head), True)
check("旧条目保留", "- fix(阅读界面): 旧条目甲" in once, True)

# 幂等：再跑一次同样的 blocks，不应该重复插入
twice = mod.insert_into_log(once, blocks)
check("幂等（重复不新增）", twice, once)

# 已存在部分行时只补新的
blocks2 = [("2026/12/2", ["- fix(debug): 新条目一", "- fix(debug): 第三条"])]
three = mod.insert_into_log(once, blocks2)
check("增量补新条目", "- fix(debug): 第三条" in three, True)
check("不重复已有条目", three.count("- fix(debug): 新条目一"), 1)

# --- 4. 无历史日期块 ---
empty_log = "# 更新日志\n### 头部\n"
gone = mod.insert_into_log(empty_log, blocks)
check("无日期块时追加到末尾", "**2026/12/2**" in gone, True)

print()
if failures:
    print(f"FAILED {len(failures)}")
    for f in failures:
        print("-", f)
    sys.exit(1)
print("ALL PASSED")
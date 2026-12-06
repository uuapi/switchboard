#!/usr/bin/env python3
"""Switchboard 一致性自检（无需 Android SDK / 不编译）。

检查四类容易在"加功能/删功能"时悄悄失配的东西：
  1. flag_presets.json 的组 key 是否有对应的设置开关 flag_<key>
  2. 设置页里每个 flag_<key> 开关是否真的能在预设表里找到同名组
  3. 预设表内是否有重名 flag（跨组重复）
  4. 设置页默认值是否与 hook 侧 Config 的默认值一致

用法: python compat-test/check_settings.py   （退出码 1 = 有问题）
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
MAIN = REPO / "app/src/main"
SETTINGS = MAIN / "java/com/switchboard/gboard/ui/SettingsModel.kt"
CONFIG = MAIN / "java/com/switchboard/gboard/Config.kt"
PRESETS = MAIN / "assets/flag_presets.json"

# FlagEngine.groupEnabled() 里特殊处理、不需要 flag_<key> 的组
SPECIAL_GROUPS = {"writing_core", "writing_v2"}

# 不直接对应预设组的开关：值 = 它实际驱动的组（None 表示只是个修饰开关）
NON_GROUP_SWITCHES = {
    "flag_engine_enabled": None,
    "flag_writing_tools": "writing_core",
    "flag_writing_tools_v2": "writing_v2",
    "flag_all_keyboards": None,
}

ITEM_RE = re.compile(r'Item\.(Switch|Num|Text|Choice)\("([^"]+)"[^\n]*')
CONFIG_RE = re.compile(r'get\(\) = (bool|int|str)\("([^"]+)"(?:,\s*([^)]+))?\)')
SWITCH_DEF_RE = re.compile(r",\s*(true|false)\)")
NUM_DEF_RE = re.compile(r",\s*(-?\d+)\)")


def model_defaults(text: str) -> dict[str, str]:
    """设置项 key -> 默认值（字符串形式，只取 Switch / Num）"""
    out: dict[str, str] = {}
    for m in ITEM_RE.finditer(text):
        kind, key, line = m.group(1), m.group(2), m.group(0)
        if kind == "Switch":
            out[key] = (SWITCH_DEF_RE.search(line) or [None, "false"])[1] if SWITCH_DEF_RE.search(line) else "false"
        elif kind == "Num":
            mm = NUM_DEF_RE.search(line)
            out[key] = mm.group(1) if mm else "0"
    return out


def config_defaults(text: str) -> dict[str, str]:
    out: dict[str, str] = {}
    for m in CONFIG_RE.finditer(text):
        out[m.group(2)] = (m.group(3) or "").strip()
    return out


def main() -> int:
    model = SETTINGS.read_text(encoding="utf-8")
    config = CONFIG.read_text(encoding="utf-8")
    presets = json.loads(PRESETS.read_text(encoding="utf-8"))

    model_keys = [m.group(2) for m in ITEM_RE.finditer(model)]
    model_set = set(model_keys)
    groups = [g["key"] for g in presets["groups"]]
    problems: list[str] = []

    # 1) 预设组 -> 设置开关
    for key in groups:
        if key in SPECIAL_GROUPS:
            continue
        if f"flag_{key}" not in model_set:
            problems.append(f"预设组 '{key}' 没有对应的设置开关 flag_{key}（该组永远打不开）")

    # 2) 设置开关 -> 预设组
    for key in model_keys:
        if not key.startswith("flag_"):
            continue
        if key in NON_GROUP_SWITCHES:
            target = NON_GROUP_SWITCHES[key]
            if target is not None and target not in groups:
                problems.append(f"设置开关 '{key}' 驱动的组 '{target}' 不在预设表里")
            continue
        if key[len("flag_"):] not in groups:
            problems.append(f"设置开关 '{key}' 在预设表里找不到同名组")

    # 3) 跨组重名
    seen: dict[str, str] = {}
    for group in presets["groups"]:
        for name in group["flags"]:
            if name in seen:
                problems.append(f"flag '{name}' 同时出现在 '{seen[name]}' 与 '{group['key']}'")
            seen[name] = group["key"]

    # 4) 默认值一致性
    md, cd = model_defaults(model), config_defaults(config)
    for key, value in md.items():
        if key in cd and cd[key] not in ("", value):
            problems.append(f"默认值不一致 '{key}': 设置页={value} Config={cd[key]}")

    if problems:
        print(f"发现 {len(problems)} 个问题：")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(
        f"OK: {len(groups)} 组 / {len(seen)} 条 flag / {len(model_set)} 个设置项，"
        "组-开关映射、重名与默认值全部一致"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

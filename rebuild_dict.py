#!/usr/bin/env python3
# 合并原始字典 txt（带拼音首字母缩写）与现有 assets 字典，重建内置字典。
import re, os, io

ATT = "/home/user/.doubao/agent_mode/workspace/.sessions/38455566318880514/attachments"
ASSET = "/home/user/Doubao/chats/38455566318880514/TicketOcrApp/app/src/main/assets"

def norm(s: str) -> str:
    s = s.strip()
    s = s.replace("(", "（").replace(")", "）")
    s = re.sub(r"\s+", "", s)
    return s.lower()

def clean_name(raw: str) -> str:
    s = raw
    s = s.replace("🍀", "").replace("💊", "")
    s = s.replace("*", "")
    s = s.replace("[中药饮片]", "").replace("［中药饮片］", "")
    s = re.sub(r"\s+", "", s)
    return s.strip(" 　")

# 1. 解析原始药品清单
orig_drug = {}  # key -> (name, category, abbrev)
with io.open(os.path.join(ATT, "药品清单.txt"), encoding="utf-8") as f:
    for line in f:
        line = line.rstrip("\n")
        if not line.strip():
            continue
        cat = "饮片" if "🍀" in line else "成药"
        body, _, abbr = line.partition("‖")
        name = clean_name(body)
        abbr = abbr.strip().lower()
        if not name:
            continue
        orig_drug[norm(name)] = (name, cat, abbr)

# 2. 解析原始企业
orig_comp = {}
with io.open(os.path.join(ATT, "企业.txt"), encoding="utf-8") as f:
    for line in f:
        line = line.rstrip("\n")
        if not line.strip():
            continue
        body, _, abbr = line.partition("‖")
        name = clean_name(body)
        abbr = abbr.strip().lower()
        if not name:
            continue
        orig_comp[norm(name)] = (name, abbr)

# 3. 读现有 assets 药品，保留类别
existing_drug = {}
with io.open(os.path.join(ASSET, "drugs.txt"), encoding="utf-8") as f:
    for line in f:
        if line.startswith("#") or not line.strip():
            continue
        parts = line.rstrip("\n").split("\t")
        name = parts[0].strip()
        cat = parts[1].strip() if len(parts) > 1 else "成药"
        existing_drug[norm(name)] = (name, cat, "")

# 合并药品：现有优先保留类别，原始补缩写；原始新增条目追加
merged_drug = {}
for k, (name, cat, _) in existing_drug.items():
    abbr = orig_drug.get(k, ("", "", ""))[2]
    merged_drug[k] = (name, cat, abbr)
for k, (name, cat, abbr) in orig_drug.items():
    if k not in merged_drug:
        merged_drug[k] = (name, cat, abbr)

# 4. 读现有企业
existing_comp = {}
with io.open(os.path.join(ASSET, "companies.txt"), encoding="utf-8") as f:
    for line in f:
        if line.startswith("#") or not line.strip():
            continue
        parts = line.rstrip("\n").split("\t")
        existing_comp[norm(parts[0])] = (parts[0].strip(), "")

merged_comp = {}
for k, (name, _) in existing_comp.items():
    abbr = orig_comp.get(k, ("", ""))[1]
    merged_comp[k] = (name, abbr)
for k, (name, abbr) in orig_comp.items():
    if k not in merged_comp:
        merged_comp[k] = (name, abbr)

# 5. 写出
drug_lines = ["# 内置药品名库（格式：药品名<TAB>类别（饮片/成药）<TAB>拼音首字母缩写）"]
for k in sorted(merged_drug):
    name, cat, abbr = merged_drug[k]
    drug_lines.append(f"{name}\t{cat}\t{abbr}")

comp_lines = ["# 内置药企名称库（格式：企业名<TAB>拼音首字母缩写；括号统一全角）"]
for k in sorted(merged_comp):
    name, abbr = merged_comp[k]
    comp_lines.append(f"{name}\t{abbr}")

with io.open(os.path.join(ASSET, "drugs.txt"), "w", encoding="utf-8") as f:
    f.write("\n".join(drug_lines) + "\n")
with io.open(os.path.join(ASSET, "companies.txt"), "w", encoding="utf-8") as f:
    f.write("\n".join(comp_lines) + "\n")

print("drugs:", len(merged_drug), "with abbr:", sum(1 for v in merged_drug.values() if v[2]))
print("companies:", len(merged_comp), "with abbr:", sum(1 for v in merged_comp.values() if v[1]))
print("drugs 饮片:", sum(1 for v in merged_drug.values() if v[1] == "饮片"))

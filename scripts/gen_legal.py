#!/usr/bin/env python3
"""把 docs/legal/*.md 生成 App 里的 LegalTexts.kt（改了协议文字后运行一次：python scripts/gen_legal.py）"""
import pathlib
root = pathlib.Path(__file__).resolve().parent.parent
out = root / "app/src/main/java/com/yang/jianyin/ui/settings/LegalTexts.kt"
parts = ["package com.yang.jianyin.ui.settings\n",
         "// 由 scripts/gen_legal.py 根据 docs/legal/*.md 生成，不要手改\n",
         "internal object LegalTexts {"]
for name, const in [("privacy", "PRIVACY"), ("terms", "TERMS"), ("licenses", "LICENSES")]:
    text = (root / f"docs/legal/{name}.md").read_text(encoding="utf-8").strip()
    text = text.replace("$", "${'$'}")
    assert '"""' not in text
    parts.append(f'    val {const}: String = """\n{text}\n"""\n')
parts.append("}\n")
out.write_text("\n".join(parts), encoding="utf-8")
print("written", out)

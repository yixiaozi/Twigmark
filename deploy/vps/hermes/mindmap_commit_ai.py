#!/usr/bin/env python3
"""Call OpenRouter for an intent-first mindmap commit message.

Live on VPS: /root/.hermes/scripts/mindmap_commit_ai.py
"""
from __future__ import annotations

import json
import os
import re
import sys
import urllib.error
import urllib.request

SYSTEM = """你在给「个人思维导图知识库」写这一小时的 Git 提交说明。
这是自动备份，但读者是用户自己：他要一眼认出刚做过的事。用直陈或「你」，不要「您」。

必须做到：
1. 推测意图，写成这一小时在干什么。结合路径含义和线索：工作（SPO 单据/接口/上线）、改站点或域名、整理仓库、跟 AI 讨论某个主题，或仅样式微调。有工作导图时工作是主线。
2. 概括，禁止罗列。正文 2～4 句。禁止 ### 路径，禁止抄节点标题/单据号/图片名/时间戳/URL。
3. 主题要点出具体事项，不要空套话。
   好：处理贸易合规冻结单，准备 BU 第二方案上线
   好：在改导图库页面，并看 NameSilo 域名
   好：把自己的 GitHub 仓库收成一张总表
   坏：更新 SPO日志与 AI 对话记录
   坏：更新 2026-08-18 对话记录
   坏：备份思维导图文件 test.mm
   坏：处理奥林巴斯 SPO 相关事务
   坏：整理 GitHub 开发计划与仓库信息
4. 全文禁止这些词：归档、备份、更新了、对话记录、对话流水、相关事务、影响范围、思维导图文件、文件清单。daily 导图只说聊了什么主题。
5. 多条线索合成一条主线。信息不足就写「导图小改」，不要编造。
6. 禁止写出密钥、token、密码、手机号。有的话只写「清掉误贴的密钥」。
7. 不要 Markdown 代码块包裹全文。

输出格式：
SUBJECT: <一行，不超过 32 个汉字>
BODY:
<2～4 句中文>
"""

MECHANICAL = re.compile(
    r"(归档|备份|更新了|对话记录|对话流水|相关事务|相关问题|相关工作|"
    r"影响范围|思维导图文件|文件清单|更新 \d{4}|备份思维|工作进展)",
)

RETRY_HINT = (
    "上一稿主题太空（相关事务/相关问题/工作进展）或仍在用「归档/备份/更新了」。"
    "主题必须点出线索里的具体事项（冻结单、上线、域名、界面、仓库总表等），"
    "正文只概括在做什么，不要提文件。"
)


def fallback_from_context(ctx: str) -> None:
    """Short fallback — never dump the raw node list into the commit."""
    subject = "导图小改"
    if "工作（奥林巴斯 SPO）" in ctx:
        subject = "继续处理今天的 SPO 工作"
    elif "克里希那穆提" in ctx:
        subject = "继续与克的那轮对话"
    elif "GitHub" in ctx:
        subject = "整理自己的 GitHub 仓库"
    elif "对话流水" in ctx:
        subject = "继续刚才那轮对话"
    print(f"SUBJECT: {subject}")
    print("BODY:")
    print("摘要生成失败，这一小时有导图改动。")


def complete(key: str, model: str, messages: list[dict]) -> str:
    payload = {
        "model": model,
        "messages": messages,
        "max_tokens": 400,
        "temperature": 0.45,
    }
    req = urllib.request.Request(
        "https://openrouter.ai/api/v1/chat/completions",
        data=json.dumps(payload).encode(),
        headers={
            "Authorization": f"Bearer {key}",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=90) as r:
        data = json.load(r)
    return data["choices"][0]["message"]["content"].strip()


def is_mechanical(text: str) -> bool:
    if MECHANICAL.search(text):
        return True
    if "### " in text:
        return True
    if text.count("\n- ") >= 4:
        return True
    return False


def main() -> None:
    ctx_path = sys.argv[1]
    ctx = open(ctx_path, encoding="utf-8", errors="replace").read()[:8000]
    key = os.environ.get("OPENROUTER_API_KEY", "")
    if not key:
        fallback_from_context(ctx)
        return

    model = os.environ.get("MINDMAP_COMMIT_MODEL", "deepseek/deepseek-chat")
    messages = [
        {"role": "system", "content": SYSTEM},
        {"role": "user", "content": ctx},
    ]
    try:
        text = complete(key, model, messages)
        if is_mechanical(text):
            messages.append({"role": "assistant", "content": text})
            messages.append({"role": "user", "content": RETRY_HINT})
            text = complete(key, model, messages)
    except urllib.error.HTTPError as e:
        sys.stderr.write(f"OpenRouter HTTP {e.code}: commit AI skipped\n")
        fallback_from_context(ctx)
        return
    except urllib.error.URLError as e:
        sys.stderr.write(f"OpenRouter network error: {e}\n")
        fallback_from_context(ctx)
        return

    print(text)


if __name__ == "__main__":
    main()

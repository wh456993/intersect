"""把一份 chat_store.xml / 备份 json 数清楚:几个会话、每个会话几条消息。

只用来看"恢复后盘上到底有没有数据",所以只输出统计,不打印消息正文。
用法:python3 tools/count_chats.py <file> [<file> ...]
"""
import json
import re
import sys
import xml.etree.ElementTree as ET


def chats_from_store_xml(path):
    root = ET.parse(path).getroot()
    raw = None
    for node in root.findall("string"):
        if node.get("name") == "chats":
            raw = node.text or ""
    if raw is None:
        return None
    return json.loads(raw)


def chats_from_backup(path):
    with open(path, encoding="utf-8") as f:
        doc = json.load(f)
    # 备份信封:section/payload,或直接是 payload
    payload = doc.get("payload", doc)
    if isinstance(payload, str):
        payload = json.loads(payload)
    return payload.get("chats")


def report(path, chats):
    if chats is None:
        print(f"{path}: 没有 chats 字段")
        return
    total = 0
    print(f"{path}: {len(chats)} 个会话")
    for chat in chats:
        friend = chat.get("friend") or {}
        msgs = chat.get("msgs") or []
        total += len(msgs)
        print(f"  - id={friend.get('id')} name={friend.get('name')!r} msgs={len(msgs)}")
    print(f"  合计消息 {total} 条")


def main(argv):
    for path in argv[1:]:
        if path.endswith(".json"):
            report(path, chats_from_backup(path))
        else:
            report(path, chats_from_store_xml(path))


if __name__ == "__main__":
    main(sys.argv)

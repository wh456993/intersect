"""列出 friends_store.xml 里的角色 id / name,以及每个 id 是否被某个会话引用。

用来核对「会话里有、通讯录里没有」这种撕裂状态 —— 界面拿不到角色就画不出这一条。
用法:python3 tools/check_friends.py <friends_store.xml> <chat_store.xml>
"""
import json
import sys
import xml.etree.ElementTree as ET


def strings_of(path):
    root = ET.parse(path).getroot()
    return {n.get("name"): n.text or "" for n in root.findall("string")}


def main(friends_path, chats_path):
    friends = json.loads(strings_of(friends_path).get("friends") or "[]")
    chats = json.loads(strings_of(chats_path).get("chats") or "[]")
    friend_ids = {f.get("id") for f in friends}
    chat_ids = {(c.get("friend") or {}).get("id") for c in chats}
    print(f"通讯录 {len(friends)} 个角色: {sorted(friend_ids)}")
    print(f"会话 {len(chats)} 个: {sorted(chat_ids)}")
    missing = chat_ids - friend_ids
    orphan = friend_ids - chat_ids
    print(f"会话有但通讯录没有(画不出来): {sorted(missing)}")
    print(f"通讯录有但没有会话(空会话): {len(orphan)} 个 {sorted(orphan)}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

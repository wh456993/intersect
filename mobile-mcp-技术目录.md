# mobile-mcp 接入技术目录

## 1. 连接信息

| 项 | 值 |
|---|---|
| 传输方式 | **SSE**(先 GET 拿 endpoint,再 POST 消息) |
| 地址 | `http://127.0.0.1:8765/sse` |
| 协议版本 | `2025-03-26` |
| 健康检查 | `GET http://127.0.0.1:8765/health` |
| 备用直连 | `POST http://127.0.0.1:8765/mcp`(单次 JSON-RPC,返回 JSON,便于调试) |

只实现了 SSE / HTTP,**不要选 stdio**。

## 2. 工具清单

### mem_status
读取设备内存水位与前 N 个占用最高的进程(RSS),不占应用堆。
```json
{"type":"object","properties":{"top":{"type":"integer","description":"返回前几个进程,默认 5"}}}
```

### image_resize
用 ffmpeg 按最长边缩放图片并落盘,返回前后尺寸与体积。
```json
{"type":"object","properties":{
  "path":{"type":"string","description":"源图片路径"},
  "max_dim":{"type":"integer","description":"最长边像素上限,默认 1600"},
  "out":{"type":"string","description":"输出路径,可选;默认同目录 _mcp<max_dim> 后缀"},
  "quality":{"type":"integer","description":"jpg 质量 2-31,越小越好,默认 4"}
},"required":["path"]}
```

### read_file_chunked
按字节范围分段读取文本文件,返回内容、总大小、是否还有更多、下一段偏移。

```json
{"type":"object","properties":{
  "path":{"type":"string"},
  "offset":{"type":"integer","description":"起始字节,默认 0"},
  "max_bytes":{"type":"integer","description":"默认 65536,上限 1048576"},
  "with_line_numbers":{"type":"boolean","description":"是否带行号(offset ≤ 64MB 时有效)"}
},"required":["path"]}
```

返回字段:`path` / `total_bytes` / `offset` / `returned_bytes` / `has_more` / `next_offset` / `content`。

**切片语义(2026-12-06 修复后)**:
- 片段一定在 UTF-8 字符边界结束,不会把汉字、emoji(含 4 字节星面字符)劈成两半,**不会出现 `U+FFFD` 替换符**。
- 因此 `returned_bytes` 常常略小于 `max_bytes`(尾部被切断的残字节留到下一段)。
- 极端情况:`max_bytes` 小于单个字符的字节数时,会补读到该字符完整为止,`returned_bytes` 可能比 `max_bytes` 多 1–3 字节。
- **续读只认 `next_offset`**,不要自己 `offset += max_bytes`,否则重复读或漏读。

### grep_file
在文件(含二进制)中搜索,返回命中行号与上下文,由 grep 在进程外执行。
```json
{"type":"object","properties":{
  "pattern":{"type":"string"},
  "path":{"type":"string"},
  "max_matches":{"type":"integer","description":"默认 50"},
  "context":{"type":"integer","description":"上下文行数 0-10,默认 0"},
  "fixed":{"type":"boolean","description":"true = 纯字符串匹配"}
},"required":["pattern","path"]}
```

## 3. 使用规则(重点)

1. 超过 1 MB 的文本**不要一次性读**,用 `read_file_chunked`,单次 64–128 KB,每次都用返回的 `next_offset` 续读。
2. 找内容用 `grep_file`,不要先读完再找。
3. 大于 1600 px 的图片先 `image_resize`(截图/照片 1280 足够),再用返回的 `out` 继续,不要整图解码。
4. 判断内存压力用 `mem_status`,不要猜。
5. **路径限制**:只能访问 `/storage/emulated/0`(=`/sdcard`)、`/data/local/tmp`、`/workspace`、`/tmp`;`/data/adb`、`/data/data`、`/system` 不可见。

## 4. 调用示例

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"clientInfo":{"name":"AndroidCodeStudio","version":"1.0.0"}}}
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list"}
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"image_resize","arguments":{"path":"/sdcard/DCIM/a.jpg","max_dim":1280}}}
```

返回结构为 `{"content":[{"type":"text","text":"<JSON 字符串>"}],"isError":false}`,业务数据在 `text` 里再解析一次。

## 5. 运维

| 操作 | 命令 |
|---|---|
| 自检 | `curl -s http://127.0.0.1:8765/health` |
| 停止 | `kill $(cat /data/local/tmp/eta/daemon/dm_fcae2ef8.pid)`(或 Eta 任务 `dm_fcae2ef8`) |
| 源码(容器内) | `/workspace/mcp/mobile_mcp.py` |
| 源码(宿主机) | `/data/local/tmp/eta/mcp/mobile_mcp.py` —— **与上面是同一个文件**(同 inode;容器里的 `/workspace` 就是它的 bind) |
| 改前的备份 | `/data/local/tmp/eta/mcp/mobile_mcp.py.bak` |

### 启动(宿主机 root,可直接复制)

```sh
R=/data/data/io.github.mangi.eta/files/terminal/debian/rootfs
mount --bind /data/local/tmp/eta "$R/workspace"
mount -t proc proc "$R/proc"
mount --bind /storage/emulated/0 "$R/storage/emulated/0"
mount --bind /data/local/tmp "$R/data/local/tmp"
setsid chroot "$R" /bin/sh -c 'export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; cd /workspace/mcp && exec python3 mobile_mcp.py --host 127.0.0.1 --port 8765' \
  >> "$R/workspace/daemon/dm_fcae2ef8.log" 2>&1 < /dev/null &
echo $! > /data/local/tmp/eta/daemon/dm_fcae2ef8.pid
```

三条注意:

1. **四个挂载都是必需的**:缺 `/proc` → `mem_status` 失败;缺 `/storage/emulated/0` 或 `/data/local/tmp` → `read_file_chunked` / `grep_file` / `image_resize` 一律报「文件不存在」(chroot 里看不到宿主机路径)。
2. 现在服务是上面这条 `chroot` 命令直接拉起的(pid 见 `/data/local/tmp/eta/daemon/dm_fcae2ef8.pid`),**不再是 Eta 任务的子进程**。若要从 Eta UI 恢复由它启停,先在 UI 里停掉该任务再启动,否则 8765 被占会启动失败。
3. 脚本改动**必须重启进程**才生效(Python 已把代码读进内存)。

服务只绑定 `127.0.0.1`,仅本机可访问。

## 6. 自测结果

- `initialize` / `notifications/initialized` / `tools/list` / `tools/call` 全通过(SSE 与直连两种方式都测了)
- `image_resize`:1080×1920 → 360×640,1.06 MB → 19 KB
- `grep_file`:命中行号与上下文正确(含中文 pattern)
- `mem_status`:拿到 MemAvailable 与 top RSS
- `read_file_chunked`(修复后):同一份中文文档按 17 / 120 / 4096 三种字节窗口分段,HTTP 侧拼接结果与原文**完全一致**,无 `U+FFFD`;另测 `max_bytes=1..7`、emoji 与星面字符、非法字节文件、越过 EOF —— 全部通过
- 修复前的缺陷:按字节硬切会把多字节字符劈成两半,`content` 尾部出现替换符,且 `next_offset` 直接跳过残字节(中文日志按 64 KB 分片几乎必踩)

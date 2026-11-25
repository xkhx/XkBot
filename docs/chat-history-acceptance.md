# 聊天历史 · OneBot 真实环境验收教程

本教程只覆盖 **OneBot 协议**（NapCat / go-cqhttp / Lagrange 等兼容实现）。
官方 Bot 的真机验收按当前决定**暂缓**，其代码侧合同已由 `QqChunkObserverTest` 覆盖，等需要时再单独跑。

目标是证明这条链路在真实环境成立：
**开启记录 → 收消息 → 发消息 → API 查询 → 撤回 → 重启后仍可查**。

---

## 0. 准备（一次性，约 5 分钟）

### 0.1 配置与启动

保持 H2（首版只支持 H2），`application.conf`：

```hocon
history {
  enabled = true          # 全局开启，但会话仍需手动开启
  retention-days = 30
  record-outgoing = true  # 验收出站必须为 true
}
```

启动后在日志里确认两行：

```
聊天记录服务已启动：保留 30 天（墓碑 90 天）、总量上限 2000000、队列 10000
已开启采集的会话数：N
```

> `已开启采集的会话数：0` 会额外打一条 WARN——这是正常的，下一步就去开启。

### 0.2 开启被测群的采集

在控制台（服务器 stdin 或 Web 控制台命令框）执行：

```
/history status      # 群内执行：除全局摘要外还带当前群的「采集/覆盖/缺口」
/history enable      # 在当前会话开启（若当前会话不是目标群，用 /history enable all）
/history status      # 应变成「采集：开启」，覆盖：FULL
```

### 0.3 装一个临时查询插件（验收完删掉）

框架只提供 API，不给现成的“翻历史”命令，所以需要一个几行的临时插件把记录打出来：

```kotlin
class HdumpPlugin : XkBotPlugin() {

    private val selfId = 1661492751L      // ← 换成机器人 QQ 号
    private val groupId = 970509047L      // ← 换成被测群号

    override suspend fun onEnable(context: PluginContext) {
        val scope = ConversationKey("onebot11", selfId, ConversationType.GROUP, groupId.toString())

        commands("hdump") {
            description("打印本群最近 30 条聊天历史（验收用）")
            executes { src ->
                val page = context.history.query(
                    HistoryQuery(scope = scope, order = HistoryOrder.DESC, limit = 30),
                )
                val stats = context.history.statistics(HistoryQuery(scope = scope))
                src.reply(
                    "coverage=${page.coverage.kind} gaps=${page.coverage.gapCount} " +
                        "collecting=${context.history.status(scope).collecting} total=${stats.count}",
                )
                if (page.items.isEmpty()) src.reply("（没有记录）")
                page.items.forEach {
                    src.reply("#${it.recordId} ${it.direction} id=${it.messageId} recalled=${it.recalled} 「${it.text}」")
                }
                SINGLE_SUCCESS
            }
        }
    }
}
```

要临时看更多条时把 `limit = 30` 改大（上限 500）再重载插件即可。

输出里每行都带 **方向**、**平台消息 ID**、**是否已撤回**，判定全靠这三项；
表头那行带 `total=`（本会话总条数），**核对有没有丢数据看这个数，不要看 `recordId` 连不连续**——
`recordId` 是全局自增，别的会话的消息会消耗掉中间的号，跳号是正常的。
`limit` 小于 `total` 时只显示最近若干条，多出来的号属于窗口外的旧消息或其他会话。

### 0.4 日志怎么看

- 聊天流水是独立 logger `Chat`，写 `logs/chat.log`：
  - 入站：`[OneBot][Group:914085636] 昵称(10086): 内容`
  - 出站：`[OneBot][Group:914085636] Bot: 内容`
- 历史模块日志在 `top.zoyn.xkbot`：
  - `出站消息未确认，不写入历史：status=FAILED|UNKNOWN ...`（0.5 新增，出站验收靠它取证）
  - `历史批次写入失败`、`历史队列已满`、`历史清理完成` 等

---

## 1. 用例 T1 · 采集与查询（基础链路）

**操作**：在群里发 3 条普通消息（含一条纯文本、一条带 @、一条带图片）。

**预期**
- `chat.log` 出现 3 条 `[OneBot][Group:...] 昵称(qq): ...`；
- `/hdump` 返回 3 条，方向全是 `INBOUND`，`recalled=false`；
- 带图那条的 `text` 里没有正文也没关系（媒体不下载），但记录必须存在；
- `coverage=FULL`（OneBot 普通群消息的覆盖范围就是完整群历史）。

**判定**：3 条都在、方向正确、`coverage=FULL` → 通过。

---

## 2. 用例 T2 · 重复投递去重

**操作**：让协议端把同一条消息推两遍（多数实现不支持手动重放，可跳过此用例——自动化测试已覆盖同键去重）。

**预期**：`/hdump` 里同一 `id=` 只有一条。

**判定**：条数不变 → 通过。跳过不算失败，但请在回执里注明。

---

## 3. 用例 T3 · 撤回只打标记（真实 notice）

**操作**：发一条消息，然后在 QQ 客户端撤回它，等 2 秒后 `/hdump`。

**预期**
- 该条记录仍在，`recalled=true`；
- **正文仍保留**（当前策略：撤回不等于删除，是否展示由消费插件按 `recalled` 决定）；
- **与采集开关解耦**：如果你先 `/history disable` 再撤回一条旧消息，`recalled` 同样应变 true。

**判定**：`recalled=true` 且正文仍在 → 通过。

---

## 4. 用例 T4 · 出站记录（确认成功才入库）

**操作**：让机器人在群里发一条消息（任一命令的回复即可），然后 `/hdump`。

**预期**
- 记录方向为 `OUTBOUND`；
- `id=` 非空（OneBot 返回了 `message_id`）；
- 正文与发出内容一致；
- `chat.log` 有一条 `[OneBot][Group:...] Bot: ...`。

**判定**：方向 `OUTBOUND` + 有 ID → 通过。

> 合并转发（`send_group_forward_msg`）也走上报通道，可顺手发一次看是否落库。

---

## 5. 用例 T5 · 发送失败不伪造记录

**操作**：制造一次明确失败的发送，任选其一：
- 在群里把机器人禁言后让它发言；
- 或对一个机器人不在的群发送；
- 或临时改错 token 让协议端返回业务失败。

**预期**
- 调用方拿到异常（失败提示）；
- 日志出现 `出站消息未确认，不写入历史：status=FAILED ...`；
- `/hdump` 里**没有**这条记录（失败绝不当成功记）；
- 群里也没有这条消息。

**判定**：有 FAILED 日志 + 无对应历史记录 → 通过。

---

## 6. 用例 T6 · 出站与平台回传同键合并

**操作**：机器人发一条消息后 `/hdump`。

**预期（分两种实现，按你的实际情况选一个判）**
- **协议端不上报机器人自己发的消息**（多数 OneBot 实现如此）：只有 1 条 `OUTBOUND` 记录 → 通过；
- **协议端会把自身消息作为群消息回推**：仍应只有 1 条记录且方向为 `OUTBOUND`（靠消息键合并）→ 通过。
- 若出现 2 条（一条 INBOUND + 一条 OUTBOUND），把两条的 `id=` 一并记录，**判为不通过**（说明两边消息 ID 不同，无法合并；这属于已知的“无法合并”情况，需要我看日志确认是协议差异还是 bug）。

---

## 7. 用例 T7 · 断网超时按“未知”处理

**操作**
1. 停掉 OneBot 协议端（或断开机器人与协议端的连接）；
2. 触发一次发送（任一回复类命令）；
3. 等调用方报超时，然后看日志；
4. 恢复协议端，`/hdump`，并去群里确认是否收到消息。

**预期**
- 日志出现 `出站消息未确认，不写入历史：status=UNKNOWN ...`（超时/网络中断 → 未知，不猜成功也不猜失败）；
- `/hdump` 里没有这条记录；
- **没有自动重发**：恢复后群里最多出现一次该消息（或一次都没有），绝不能出现两次。

**判定**：`UNKNOWN` 日志 + 无历史记录 + 无重复发送 → 通过。

---

## 8. 用例 T8 · 重启后仍可查（持久化 + 排空）

**操作**：正常关闭进程（让它走关闭流程），再启动，然后 `/hdump`。

**预期**
- 关闭日志里有历史队列的停止信息，没有“排空超时”；
- 重启后之前所有记录都在（含撤回墓碑）；
- `/history status` 仍显示 `collecting=true`（会话开关持久化了）。

**判定**：数据全在 + 无排空超时 → 通过。

---

## 9. 回执模板（把这些贴回来我就判定）

```
框架版本：
OneBot 实现与版本（NapCat / go-cqqhttp / Lagrange，版本号）：
数据库驱动：h2
history.enabled / record-outgoing：

[启动两行日志]

T1 入站 3 条：/hdump 输出
T2 去重：（做了/跳过）
T3 撤回：/hdump 输出
T4 出站：/hdump 输出 + chat.log 的 Bot 行
T5 失败：报错文本 + 未确认日志行 + /hdump 输出
T6 回传：/hdump 输出（并说明你的协议端是否回推自身消息）
T7 超时：报错文本 + 未确认日志行 + /hdump 输出 + 群里是否收到
T8 重启：关闭日志 + 重启后 /hdump 输出
```

---

## 10. 出问题先看哪

| 现象 | 先查 |
|---|---|
| `/hdump` 全空 | `/history status` 的 `collecting` 是否为 true；启动日志“已开启采集的会话数” |
| 入站有、出站没有 | `record-outgoing` 是否为 true；那条发送是否真的成功（无 `未确认` 日志且对方收到） |
| 出站方向变成 INBOUND | T6 的“无法合并”情况：两边 `id` 不同，贴回两个 ID |
| `recalled` 一直是 false | 协议端是否真的推送 `group_recall` notice（部分实现需在配置里开 notice 上报） |
| `gaps` 增长 | 日志 `历史队列已满` / `历史批次写入失败` |
| 关闭时丢数据 | 日志 `历史队列排空超时：剩余未提交约 N 条` |
| `coverage` 不是 FULL | 只有官方 Bot 才可能不是 FULL；OneBot 出现非 FULL 说明 `platform` 不是 `onebot11` |

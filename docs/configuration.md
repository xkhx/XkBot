# XkBot 配置参考

本文档列出 `application.conf`（HOCON 格式）中 `xkbot` 块下的所有配置字段。

---

## 配置自动补齐（1.3.1+）

升级框架后，新版本新增的配置项会自动追加到你的 `config.conf` **末尾**，无需手工对照模板：

- 只追加缺失的键，**绝不重写文件**：原有内容（注释、`${?ENV}` 占位、缩进）按字节保留；
- 已存在的键一律不动——你改过的值不会被框架改回去；
- 追加是幂等的，重复启动不会重复写；
- 无法解析的占位值（如缺环境变量的 `${?TOKEN}`）会被跳过，不会写成字面量；
- 关闭方式：`-Dxkbot.config.autoAppend=false` 或环境变量 `XKBOT_CONFIG_AUTO_APPEND=false`。

启动日志会提示追加了多少项：

```
已把 4 项新配置追加到 /path/to/config.conf 末尾（不覆盖任何已有内容，可按需修改）
```

追加段长这样：

```hocon
# ============================================================
# 以下 4 项配置由框架自动追加（此前缺失，运行时一直用代码默认值兜底）。
# 本段只追加一次，不会覆盖你已写的任何内容；可按需修改或删除。
# ============================================================
xkbot.history.cursor-ttl-millis = 600000
xkbot.history.max-page-size = 500
xkbot.history.keyword-max-lookback-days = 30
```

同时每次启动仍会刷新 `data/reference.conf`（内置默认配置快照），需要看全貌时
`diff config.conf data/reference.conf` 即可。

---

## 数据库（database）

数据库连接与连接池配置。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `database.driver` | String | `"h2"` | 数据库驱动类型，支持 `h2`、`mysql`、`postgresql` 等 |
| `database.url` | String | `"jdbc:h2:./data/xkbot;MODE=MYSQL;DB_CLOSE_ON_EXIT=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE"` | JDBC 连接 URL |
| `database.user` | String | `""` | 数据库用户名 |
| `database.password` | String | `""` | 数据库密码 |
| `database.pool.max-size` | Int | `10` | 连接池最大连接数 |
| `database.pool.idle-timeout-millis` | Long | `30000` | 空闲连接超时时间（毫秒） |

---

## 聊天记录（history）

框架侧聊天历史采集与查询，插件通过 `PluginContext.history` 使用，详见 [聊天历史](chat-history.md)。

**全局开启不等于会采集**：`enabled=true` 只是允许功能运行，每个会话仍需 `/history enable` 才会入库。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `history.enabled` | Boolean | `true` | 全局开关；关闭时不采集、查询抛 `HistoryException.Disabled` |
| `history.retention-days` | Int | `30` | 正文保留天数（1..3650） |
| `history.tombstone-retention-days` | Int | `90` | 撤回墓碑保留天数，不能小于 `retention-days` |
| `history.max-rows-total` | Long | `2000000` | 总行数兜底，超限从最旧分批淘汰；`0` 表示不限制 |
| `history.record-outgoing` | Boolean | `true` | 是否记录通过框架**确认成功**发出的消息 |
| `history.queue-capacity` | Int | `10000` | 写入队列容量（100..1000000） |
| `history.batch-size` | Int | `200` | 单批写入条数，不能大于 `queue-capacity` |
| `history.flush-interval-millis` | Long | `250` | 批次最长等待（1..60000） |
| `history.enqueue-timeout-millis` | Long | `200` | 队列满时的有界等待 |
| `history.snapshot-timeout-millis` | Long | `5000` | 查询快照的提交屏障超时（100..60000） |
| `history.shutdown-timeout-millis` | Long | `10000` | 关闭时排空队列的超时（100..120000） |
| `history.max-page-size` | Int | `500` | 单页上限（1..500） |
| `history.cursor-ttl-millis` | Long | `600000` | 分页游标有效期 |
| `history.keyword-max-lookback-days` | Int | `30` | 关键词检索允许的最大回溯天数；超过即拒绝（关键词查询必须带 `fromInclusive`） |

> 首版只验证 H2。`database.driver` 不是 `h2` 时历史模块会在启动时报错（明确提示"仅支持 H2"），
> 需要时请用 `history.enabled=false` 关闭；不存在静默降级。

---

## 权限（permission）

权限系统配置。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `permission.provider` | String | `"noop"` | 权限提供者，可选 `noop`（无权限检查）或 `luckperms` |
| `permission.insufficient-message` | String | `"权限不足。"` | 权限不足时返回给用户的提示消息 |
| `permission.luckperms.storage-method` | String | `"h2"` | LuckPerms 内部存储方式，支持 `h2`、`mysql` 等 |
| `permission.luckperms.auto-download-deps` | Boolean | `true` | 是否自动下载 LuckPerms 依赖库 |

---

## 命令（command）

命令解析相关配置。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `command.prefixes` | List\<String\> | `["/", "#"]` | 命令前缀列表，消息以这些前缀开头时被识别为命令 |

---

## 序列化（serialization）

内部序列化格式配置。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `serialization.binary` | String | `"json"` | 二进制序列化格式，当前支持 `json` |

---

## 协议（protocol）

协议适配器配置，目前支持 OneBot 协议。

### OneBot 正向 WebSocket（protocol.onebot.forward-ws）

XkBot 作为客户端主动连接 OneBot 实现端。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `protocol.onebot.forward-ws.enabled` | Boolean | `false` | 是否启用正向 WebSocket 连接 |
| `protocol.onebot.forward-ws.url` | String | `"ws://127.0.0.1:6700"` | OneBot 实现端的 WebSocket 地址 |
| `protocol.onebot.forward-ws.access-token` | String | `""` | 鉴权 Token，支持环境变量引用如 `${?ONEBOT_TOKEN}` |
| `protocol.onebot.forward-ws.bot-id` | Long | `0` | 关联的 Bot ID（QQ 号）；`0` 表示从协议层握手自动获取 |

### OneBot 反向 WebSocket（protocol.onebot.reverse-ws）

XkBot 作为服务端，等待 OneBot 实现端连接。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `protocol.onebot.reverse-ws.enabled` | Boolean | `false` | 是否启用反向 WebSocket 服务 |
| `protocol.onebot.reverse-ws.host` | String | `"0.0.0.0"` | 监听地址 |
| `protocol.onebot.reverse-ws.port` | Int | `8080` | 监听端口 |
| `protocol.onebot.reverse-ws.path` | String | `"/onebot"` | WebSocket 路径 |
| `protocol.onebot.reverse-ws.access-token` | String | `""` | 鉴权 Token |

---

## Web 控制台（web-console）

浏览器管理界面配置。详细说明见 [web-console.md](web-console.md)。

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `web-console.enabled` | Boolean | `false` | 是否启用 Web 控制台 |
| `web-console.host` | String | `"127.0.0.1"` | 监听地址 |
| `web-console.port` | Int | `8090` | 监听端口 |
| `web-console.admin-token` | String | `"change-me"` | 仅首次启动（账号表为空）时使用：保持 `change-me` 或留空时，启动日志打印安装码，在 `/setup` 页自行设置管理员；设为其他值则自动创建 `admin` 账号，密码为该值 |
| `web-console.allow-remote` | Boolean | `false` | 是否允许远程直连；`false` 时若 host 设为 `0.0.0.0` 强制改回 `127.0.0.1` |
| `web-console.entry-code` | String | `""` | 入口安全码，4–64 位字母、数字、`_`、`-`。非空时浏览器必须先访问 `/<安全码>` 解锁，未解锁的请求一律 404（含接口）；脚本用 `Authorization: Bearer` 调用不受影响。见 [web-console.md](web-console.md#入口安全码) |
| `web-console.enable-log-stream` | Boolean | `true` | 是否启用 WebSocket 实时日志推送 |
| `web-console.public-url` | String | `""` | 控制台对外地址（如 `"https://bot.example.com"`），用于 Origin 校验；留空则要求 Origin 与 Host 一致 |
| `web-console.plugin-isolation` | String | `"shadow"` | 插件自定义页面隔离方式：`shadow` 或 `iframe` |
| `web-console.proxy.trusted-proxies` | List\<String\> | `[]` | 可信反向代理的 IP 或 CIDR；只有对端在列表内时才读取真实 IP 头与 `X-Forwarded-Proto` |
| `web-console.proxy.client-ip-header` | String | `"X-Real-IP"` | 承载真实客户端 IP 的请求头 |
| `web-console.ip-allow-list` | List\<String\> | `[]` | IP 白名单，已不再推荐，保持为空即不生效 |

> 公网访问推荐 HTTPS 反向代理 + CDN，不再推荐 IP 白名单。配置示例和白名单的兼容语义见 [web-console.md](web-console.md)。

---

## 冷却（cooldowns）

命名冷却规则覆盖配置。用于在配置文件中覆盖代码里通过 `CooldownRuleSpec` 声明的冷却参数。

配置为一个 Map 结构，键为规则名称（对应 `CooldownRuleSpec.name`），值为覆盖项对象。字段缺省、空串、`0`、`null` 均视为「不覆盖」，仅显式给出的字段会替换代码中声明的值。

### 覆盖项字段

| 字段 | 类型 | 默认值 | 说明 |
|------|------|--------|------|
| `window` | String | `""` | 时间窗口，支持 `"3s"` / `"500ms"` / `"1h 30m"` 等短格式，也支持 ISO-8601；空串表示不覆盖 |
| `capacity` | Int | `0` | 窗口内允许的操作次数；`0` 或负数表示不覆盖 |
| `persistent` | Boolean? | `null` | 是否持久化到 KV 存储；`null` 表示不覆盖 |
| `strategy` | String | `""` | 冷却策略，可选 `fixed_window` / `token_bucket` / `sliding_window`（大小写不敏感）；空串表示不覆盖 |

---

## 完整示例配置

```hocon
xkbot {
  database {
    driver = "h2"
    url = "jdbc:h2:./data/xkbot;MODE=MYSQL;DB_CLOSE_ON_EXIT=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE"
    user = ""
    password = ""
    pool {
      max-size = 10
      idle-timeout-millis = 30000
    }
  }

  permission {
    provider = "luckperms"
    insufficient-message = "权限不足。"
    luckperms {
      storage-method = "h2"
      auto-download-deps = true
    }
  }

  command {
    prefixes = ["/", "#"]
  }

  serialization {
    binary = "json"
  }

  history {
    enabled = true                     # 全局开启；会话仍需 /history enable
    retention-days = 30
    tombstone-retention-days = 90
    max-rows-total = 2000000
    record-outgoing = true
    queue-capacity = 10000
    batch-size = 200
    flush-interval-millis = 250
    enqueue-timeout-millis = 200
    snapshot-timeout-millis = 5000
    shutdown-timeout-millis = 10000
    max-page-size = 500
    cursor-ttl-millis = 600000
    keyword-max-lookback-days = 30     # 关键词检索的最大回溯窗口，超了直接拒绝
  }

  protocol {
    onebot {
      forward-ws {
        enabled = false
        url = "ws://127.0.0.1:6700"
        access-token = ${?ONEBOT_TOKEN}
        bot-id = 0
      }
      reverse-ws {
        enabled = false
        host = "0.0.0.0"
        port = 8080
        path = "/onebot"
        access-token = ""
      }
    }
  }

  web-console {
    enabled = false
    host = "127.0.0.1"
    port = 8090
    admin-token = "change-me"
    allow-remote = false
    entry-code = ""
    enable-log-stream = true
    public-url = ""
    plugin-isolation = "shadow"
    proxy {
      trusted-proxies = []
      client-ip-header = "X-Real-IP"
    }
    # IP 白名单：已不再推荐，保持为空即不生效
    ip-allow-list = []
  }

  cooldowns {
    # 示例：覆盖名为 "admin-ops" 的冷却规则
    # "admin-ops" {
    #   window    = "5s"
    #   capacity  = 1
    #   persistent = true
    #   strategy  = "fixed_window"
    # }
  }
}
```

---

## 补充说明

- 配置文件使用 [HOCON](https://github.com/lightbend/config/blob/main/HOCON.md) 格式，支持环境变量替换（`${?ENV_VAR}`）、注释、include 等特性。
- 所有字段均有默认值，仅需配置与默认值不同的项。
- `access-token` 等敏感字段建议通过环境变量注入，避免明文写入配置文件。

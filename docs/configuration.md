# XkBot 配置参考

本文档列出 `application.conf`（HOCON 格式）中 `xkbot` 块下的所有配置字段。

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
| `web-console.admin-token` | String | `"change-me"` | 访问令牌（生产务必修改）|
| `web-console.allow-remote` | Boolean | `false` | 是否允许远程访问；`false` 时若 host 设为 `0.0.0.0` 强制改回 `127.0.0.1` |
| `web-console.enable-log-stream` | Boolean | `true` | 是否启用 WebSocket 实时日志推送 |
| `web-console.ip-allow-list` | List\<String\> | `[]` | IP 白名单（静态），精确 IP 或 CIDR 网段（IPv4/IPv6）；留空 = 不限制（放行所有）。也可用 `/web allow` 命令动态追加，详见 [web-console.md](web-console.md) |

> **白名单语义**：静态（config）与动态（命令）规则合并，全空时放行所有；一旦非空即生效，名单外来源直接 403。loopback（`127.0.0.1` / `::1`）永久放行，避免把自己锁在外面。config 里的静态规则不可通过命令删除，需改配置文件并重启。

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
    enable-log-stream = true
    # IP 白名单（静态）：精确 IP 或 CIDR 网段，留空 = 不限制。
    # 也可在控制台 / 授权私聊用 /web allow <ip> 动态追加（持久化，重启不丢）。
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

# XkBot 存储系统

XkBot 提供统一的存储服务（`StorageService`），支持简单 KV 存储和基于 Exposed ORM 的关系型数据库操作，默认使用 HikariCP + H2 文件数据库。

## StorageService 接口

```kotlin
public interface StorageService {
    fun dataSource(): DataSource              // 框架默认数据源
    fun pluginDataSource(pluginId: String): DataSource  // 插件独立数据源（按 schema 隔离）
    fun database(): Database                  // Exposed Database 实例
    fun kv(): KeyValueStore                   // 简单 KV 存储
}
```

插件通过 `context.storage` 访问存储服务。

## KeyValueStore 用法

`KeyValueStore` 提供基于 `ByteArray` 的简单键值存储，底层默认为 H2 单表实现。

### 接口定义

```kotlin
public interface KeyValueStore {
    suspend fun get(key: String): ByteArray?
    suspend fun put(key: String, value: ByteArray)
    suspend fun remove(key: String): Boolean
    suspend fun list(prefix: String): List<String>
}
```

### 使用示例

```kotlin
class MyPlugin : XkBotPlugin() {
    private val kvKeyCount = "myplugin:count"

    override suspend fun onEnable() {
        commands("count") {
            executes { src ->
                val count = readCount()
                src.reply("当前计数: $count")
                SINGLE_SUCCESS
            }
        }
    }

    private suspend fun readCount(): Long {
        val bytes = context.storage.kv().get(kvKeyCount) ?: return 0L
        return String(bytes).toLongOrNull() ?: 0L
    }

    private suspend fun incrementCount() {
        val current = readCount()
        context.storage.kv().put(kvKeyCount, (current + 1).toString().toByteArray())
    }
}
```

### 最佳实践

- Key 建议使用 `pluginId:功能:标识` 格式，避免跨插件冲突
- Value 为 `ByteArray`，存储字符串时使用 `toByteArray()` / `String(bytes)` 转换
- 适合存储简单配置、计数器、状态标记等轻量数据
- 复杂结构化数据建议使用 Exposed ORM

## Exposed ORM 用法

框架集成 Exposed ORM，插件可通过 `context.storage.database()` 获取 `Database` 实例进行关系型数据库操作。

### 定义表结构

```kotlin
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.core.Table

object UserScores : Table("user_scores") {
    val userId = long("user_id")
    val score = integer("score").default(0)
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(userId)
}
```

### 执行数据库操作

```kotlin
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class ScorePlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        // 创建表（如果不存在）
        transaction(context.storage.database()) {
            SchemaUtils.create(UserScores)
        }

        commands("score") {
            literal("add") {
                argument("points", IntegerArgumentType.integer(1)) {
                    executes { ctx ->
                        val points = IntegerArgumentType.getInteger(ctx, "points")
                        val userId = ctx.source.senderId

                        transaction(context.storage.database()) {
                            val exists = UserScores.selectAll()
                                .where { UserScores.userId eq userId }
                                .count() > 0

                            if (exists) {
                                UserScores.update({ UserScores.userId eq userId }) {
                                    it[score] = score + points
                                    it[updatedAt] = System.currentTimeMillis()
                                }
                            } else {
                                UserScores.insert {
                                    it[UserScores.userId] = userId
                                    it[score] = points
                                    it[updatedAt] = System.currentTimeMillis()
                                }
                            }
                        }

                        ctx.source.reply("积分 +$points")
                        SINGLE_SUCCESS
                    }
                }
            }
        }
    }
}
```

## Flyway 迁移规范

插件可通过实现 `MigrationSource` 接口声明自己的 Flyway 数据库迁移脚本目录。

### 接口定义

```kotlin
public interface MigrationSource {
    fun classpathLocation(): String
}
```

### 使用方式

1. 在插件中实现 `MigrationSource`：

```kotlin
class MyPluginMigration : MigrationSource {
    override fun classpathLocation(): String = "db/migration/myplugin"
}
```

2. 在资源目录下创建迁移脚本：

```
src/main/resources/db/migration/myplugin/
├── V1__create_user_scores.sql
├── V2__add_index.sql
└── V3__add_column_level.sql
```

3. 迁移脚本命名规范：
   - 格式：`V{版本号}__{描述}.sql`
   - 版本号递增，不可跳跃
   - 描述使用下划线分隔的英文单词
   - 每个脚本应当是幂等安全的

### 迁移脚本示例

```sql
-- V1__create_user_scores.sql
CREATE TABLE IF NOT EXISTS user_scores (
    user_id BIGINT PRIMARY KEY,
    score INT NOT NULL DEFAULT 0,
    updated_at BIGINT NOT NULL
);

-- V2__add_index.sql
CREATE INDEX IF NOT EXISTS idx_user_scores_score ON user_scores(score DESC);
```

## 插件 Schema 隔离

框架通过 `pluginDataSource(pluginId)` 为每个插件提供独立的数据源。首版实现中，所有插件共享同一物理数据库，但通过 schema 进行逻辑隔离。

### 隔离机制

- 每个插件调用 `pluginDataSource(pluginId)` 获取的数据源会自动设置对应的 schema
- 插件之间的表名不会冲突，即使使用相同的表名
- 框架默认数据源（`dataSource()`）使用公共 schema

### 使用示例

```kotlin
class IsolatedPlugin : XkBotPlugin() {
    override suspend fun onEnable() {
        // 获取本插件专属的数据源（schema 已隔离）
        val ds = context.storage.pluginDataSource(description.id)

        // 使用插件专属数据源创建 Exposed Database
        val db = Database.connect(ds)

        transaction(db) {
            SchemaUtils.create(MyTable)
            // 此处的 MyTable 在本插件的 schema 下，不会与其他插件冲突
        }
    }
}
```

### 建议

| 场景 | 推荐方案 |
|------|----------|
| 简单键值数据（计数、标记、缓存） | `kv()` |
| 结构化数据、需要查询 | Exposed ORM + `database()` |
| 需要严格隔离、避免表名冲突 | `pluginDataSource(pluginId)` |
| 需要版本化 schema 演进 | Flyway 迁移 |

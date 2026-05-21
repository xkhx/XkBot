package top.zoyn.xkbot.storage

import java.io.PrintWriter
import java.sql.Connection
import java.util.logging.Logger
import javax.sql.DataSource

/**
 * 把每次借出的 [Connection] 切到指定 schema 的 thin wrapper。
 *
 * 行为: 
 * - `getConnection()` 拿 underlying connection 后立即 `setSchema(schemaName)`；
 * - 返回的 [Connection] 是包装版，归还（`close()`）前重置 `setSchema(resetSchema)`，
 *   防止连接池借给下一位使用方时 schema 状态泄漏。
 *
 * 仅适用于支持 JDBC `Connection.setSchema` 的 driver: H2 / PostgreSQL 验证可用；
 * 其它 driver 不要走这条路径。
 */
internal class SchemaScopedDataSource(
    private val delegate: DataSource,
    private val schemaName: String,
    private val resetSchema: String = "PUBLIC",
) : DataSource {

    override fun getConnection(): Connection = wrap(delegate.connection)

    override fun getConnection(username: String?, password: String?): Connection =
        wrap(delegate.getConnection(username, password))

    override fun getLogWriter(): PrintWriter? = delegate.logWriter
    override fun setLogWriter(out: PrintWriter?) {
        delegate.logWriter = out
    }

    override fun setLoginTimeout(seconds: Int) {
        delegate.loginTimeout = seconds
    }

    override fun getLoginTimeout(): Int = delegate.loginTimeout

    override fun getParentLogger(): Logger = delegate.parentLogger

    override fun <T : Any?> unwrap(iface: Class<T>?): T = delegate.unwrap(iface)
    override fun isWrapperFor(iface: Class<*>?): Boolean = delegate.isWrapperFor(iface)

    private fun wrap(raw: Connection): Connection {
        raw.schema = schemaName
        return SchemaResetingConnection(raw, resetSchema)
    }
}

/**
 * 在 [Connection.close] 之前把 schema 还原到 [resetSchema]。
 * 其它 [Connection] 方法全部委托给 [delegate]。
 */
private class SchemaResetingConnection(
    private val delegate: Connection,
    private val resetSchema: String,
) : Connection by delegate {

    override fun close() {
        try {
            // 归还前 reset，避免连接池借出污染
            if (!delegate.isClosed) {
                runCatching { delegate.schema = resetSchema }
            }
        } finally {
            delegate.close()
        }
    }
}

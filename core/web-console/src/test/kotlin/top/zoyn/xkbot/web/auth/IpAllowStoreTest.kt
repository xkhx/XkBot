package top.zoyn.xkbot.web.auth

import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import javax.sql.DataSource

class IpAllowStoreTest {

    private fun newDs(): DataSource {
        val name = "ipallow-${UUID.randomUUID()}"
        val ds = JdbcDataSource()
        ds.setUrl("jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1")
        ds.user = "sa"
        return ds
    }

    @Test
    fun `静态动态都空时放行所有`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        assertTrue(store.allowAll)
        assertTrue(store.isAllowed("1.2.3.4"))
        assertTrue(store.isAllowed("8.8.8.8"))
    }

    @Test
    fun `静态规则生效 名单外被拒`() {
        val store = IpAllowStore(newDs(), staticRules = listOf("203.0.113.5"))
        assertFalse(store.allowAll)
        assertTrue(store.isAllowed("203.0.113.5"))
        assertFalse(store.isAllowed("8.8.8.8"))
    }

    @Test
    fun `动态添加后立即生效`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        assertEquals(IpAllowStore.AddResult.OK, store.add("198.51.100.7", "console"))
        assertFalse(store.allowAll, "加了一条后白名单应生效")
        assertTrue(store.isAllowed("198.51.100.7"))
        assertFalse(store.isAllowed("8.8.8.8"))
    }

    @Test
    fun `loopback 在白名单生效时永久放行`() {
        val store = IpAllowStore(newDs(), staticRules = listOf("203.0.113.5"))
        assertTrue(store.isAllowed("127.0.0.1"))
        assertTrue(store.isAllowed("::1"))
        // 带方括号 / 端口剥离前应已被调用方处理；这里测纯 IP
        assertTrue(store.isAllowed("127.0.0.5"))
    }

    @Test
    fun `非法规则返回 INVALID 不入库`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        assertEquals(IpAllowStore.AddResult.INVALID, store.add("not-an-ip", null))
        assertEquals(IpAllowStore.AddResult.INVALID, store.add("999.999.999.999", null))
        assertTrue(store.allowAll, "非法规则不应入库")
    }

    @Test
    fun `重复添加返回 ALREADY_EXISTS`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        assertEquals(IpAllowStore.AddResult.OK, store.add("203.0.113.5", null))
        assertEquals(IpAllowStore.AddResult.ALREADY_EXISTS, store.add("203.0.113.5", null))
    }

    @Test
    fun `CIDR 网段匹配`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        store.add("10.0.0.0/8", null)
        assertTrue(store.isAllowed("10.1.2.3"))
        assertFalse(store.isAllowed("11.0.0.1"))
    }

    @Test
    fun `移除动态规则后失效 空了恢复放行所有`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        store.add("203.0.113.5", null)
        assertFalse(store.isAllowed("8.8.8.8"))
        assertTrue(store.remove("203.0.113.5"))
        assertTrue(store.allowAll, "唯一动态规则被删后恢复放行所有")
        assertTrue(store.isAllowed("8.8.8.8"))
    }

    @Test
    fun `移除不存在的规则返回 false`() {
        val store = IpAllowStore(newDs(), staticRules = emptyList())
        assertFalse(store.remove("203.0.113.5"))
    }

    @Test
    fun `静态规则不能被命令移除`() {
        val store = IpAllowStore(newDs(), staticRules = listOf("203.0.113.5"))
        // remove 只删动态表，静态规则删不掉
        assertFalse(store.remove("203.0.113.5"))
        assertTrue(store.isAllowed("203.0.113.5"), "静态规则仍生效")
    }

    @Test
    fun `动态规则持久化 重建 store 后仍在`() {
        val ds = newDs()
        val store1 = IpAllowStore(ds, staticRules = emptyList())
        store1.add("198.51.100.7", "console")
        // 同一 DataSource 重新构造（模拟重启）
        val store2 = IpAllowStore(ds, staticRules = emptyList())
        assertFalse(store2.allowAll, "持久化的动态规则重启后应仍生效")
        assertTrue(store2.isAllowed("198.51.100.7"))
    }

    @Test
    fun `list 区分静态与动态`() {
        val store = IpAllowStore(newDs(), staticRules = listOf("203.0.113.5"))
        store.add("198.51.100.7", "console")
        val listing = store.list()
        assertEquals(listOf("203.0.113.5"), listing.staticRules)
        assertEquals(listOf("198.51.100.7"), listing.dynamicRules)
    }
}

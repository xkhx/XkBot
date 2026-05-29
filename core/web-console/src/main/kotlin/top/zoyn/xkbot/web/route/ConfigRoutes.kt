package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.ConfigService

/**
 * 注册 `GET /api/config`：返回主配置只读视图，敏感字段已在 service 层脱敏。
 *
 * **权限**：配置含数据库 / token 等敏感信息（即便脱敏也暴露结构与首尾字符），
 * 限制为 **admin** 才能读取。
 *
 * 不提供 PUT / POST：本阶段只做查看，写入路径需要考虑热重载、HOCON 反向序列化与
 * 敏感字段回填策略，留待后续阶段。
 */
public fun Route.configRoutes(auth: TokenAuth, configService: ConfigService) {
    get("/api/config") {
        if (!auth.verifyAdmin(call)) return@get
        call.respond(configService.snapshot())
    }
}

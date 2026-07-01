package top.zoyn.xkbot.config

import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigSource
import top.zoyn.xkbot.api.config.ConfigStore
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.Paths
import kotlin.reflect.KClass

/**
 * 基于 HOCON 文件的插件配置读写仓库。
 *
 * 所有 [file] 都会被限制在 [dataDirectory] 下，避免插件误写 / 越权写入其它目录。
 */
public class HoconConfigStore(
    private val dataDirectory: Path,
    private val configLoader: ConfigLoader,
    private val configSerializer: ConfigSerializer,
) : ConfigStore {

    override fun <T : Any> load(klass: KClass<T>, file: String): T {
        val target = resolveConfigFile(file)
        return configLoader.load(klass, ConfigSource.File(target))
    }

    override fun save(file: String, value: Any) {
        val target = resolveConfigFile(file)
        val text = configSerializer.render(value)
        writeAtomically(target, text)
    }

    override fun <T : Any> update(klass: KClass<T>, file: String, transform: (T) -> T): T {
        val current = load(klass, file)
        val updated = transform(current)
        save(file, updated)
        return updated
    }

    private fun resolveConfigFile(file: String): Path {
        require(file.isNotBlank()) { "配置文件名不能为空" }
        require(!Paths.get(file).isAbsolute) { "配置文件不能是绝对路径: $file" }
        require(file.split('/', '\\').none { it == ".." }) { "配置文件不能包含 '..': $file" }

        val root = dataDirectory.toAbsolutePath().normalize()
        val target = root.resolve(file).toAbsolutePath().normalize()
        require(target.startsWith(root)) { "配置文件必须位于插件数据目录内: $file" }
        return target
    }

    private fun writeAtomically(path: Path, text: String) {
        val parent = path.parent
        if (parent != null) Files.createDirectories(parent)

        val tmp = path.resolveSibling("${path.fileName}.tmp")
        Files.writeString(tmp, text)
        try {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

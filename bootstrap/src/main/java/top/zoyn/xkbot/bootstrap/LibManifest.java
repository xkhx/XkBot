package top.zoyn.xkbot.bootstrap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@code libs.json} 数据模型。
 *
 * <p>结构对应 {@code PLAN.md} 第 5.2 节。</p>
 */
public final class LibManifest {

    private final int schemaVersion;
    private final String frameworkVersion;
    private final int javaTarget;
    private final List<String> repositories;
    private final List<Dependency> dependencies;
    private final String mainModule;
    private final String mainClass;

    private LibManifest(
        final int schemaVersion,
        final String frameworkVersion,
        final int javaTarget,
        final List<String> repositories,
        final List<Dependency> dependencies,
        final String mainModule,
        final String mainClass
    ) {
        this.schemaVersion = schemaVersion;
        this.frameworkVersion = frameworkVersion;
        this.javaTarget = javaTarget;
        this.repositories = Collections.unmodifiableList(repositories);
        this.dependencies = Collections.unmodifiableList(dependencies);
        this.mainModule = mainModule;
        this.mainClass = mainClass;
    }

    public static LibManifest fromJson(final String json) {
        final Object root = MiniJson.parse(Objects.requireNonNull(json, "json"));
        if (!(root instanceof Map)) {
            throw new IllegalArgumentException("libs.json 顶层必须是对象");
        }
        @SuppressWarnings("unchecked")
        final Map<String, Object> map = (Map<String, Object>) root;

        final int schemaVersion = asInt(map.get("schemaVersion"), 1);
        final String frameworkVersion = asString(map.get("frameworkVersion"), "0.0.0");
        final int javaTarget = asInt(map.get("javaTarget"), 21);

        final List<String> repositories = new ArrayList<>();
        final Object reposRaw = map.get("repositories");
        if (reposRaw instanceof List) {
            for (final Object o : (List<?>) reposRaw) {
                repositories.add(asString(o, ""));
            }
        }

        final List<Dependency> dependencies = new ArrayList<>();
        final Object depsRaw = map.get("dependencies");
        if (depsRaw instanceof List) {
            for (final Object o : (List<?>) depsRaw) {
                if (o instanceof Map) {
                    @SuppressWarnings("unchecked")
                    final Map<String, Object> depMap = (Map<String, Object>) o;
                    dependencies.add(Dependency.fromMap(depMap));
                }
            }
        }

        final String mainModule = asString(map.get("mainModule"), "");
        final String mainClass = asString(map.get("mainClass"), "");
        if (mainClass.isEmpty()) {
            throw new IllegalArgumentException("libs.json 缺少 mainClass");
        }
        return new LibManifest(
            schemaVersion,
            frameworkVersion,
            javaTarget,
            repositories,
            dependencies,
            mainModule,
            mainClass
        );
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public String frameworkVersion() {
        return frameworkVersion;
    }

    public int javaTarget() {
        return javaTarget;
    }

    public List<String> repositories() {
        return repositories;
    }

    public List<Dependency> dependencies() {
        return dependencies;
    }

    public String mainModule() {
        return mainModule;
    }

    public String mainClass() {
        return mainClass;
    }

    /** 单个依赖描述。 */
    public static final class Dependency {
        private final String coords;
        private final String sha256;
        private final boolean optional;
        private final String enabledWhen;

        private Dependency(
            final String coords,
            final String sha256,
            final boolean optional,
            final String enabledWhen
        ) {
            this.coords = coords;
            this.sha256 = sha256;
            this.optional = optional;
            this.enabledWhen = enabledWhen;
        }

        static Dependency fromMap(final Map<String, Object> map) {
            final String coords = asString(map.get("coords"), "");
            if (coords.isEmpty()) {
                throw new IllegalArgumentException("依赖缺少 coords");
            }
            final String[] parts = coords.split(":");
            if (parts.length != 3) {
                throw new IllegalArgumentException("非法 maven 坐标: " + coords + "（期望 group:artifact:version）");
            }
            return new Dependency(
                coords,
                asString(map.get("sha256"), ""),
                Boolean.TRUE.equals(map.get("optional")),
                asString(map.get("enabledWhen"), "")
            );
        }

        public String coords() {
            return coords;
        }

        public String sha256() {
            return sha256;
        }

        public boolean optional() {
            return optional;
        }

        public String enabledWhen() {
            return enabledWhen;
        }

        public String group() {
            return coords.split(":")[0];
        }

        public String artifact() {
            return coords.split(":")[1];
        }

        public String version() {
            return coords.split(":")[2];
        }

        public String relativePath() {
            return group().replace('.', '/') + "/" + artifact() + "/" + version() + "/" + artifact() + "-" + version() + ".jar";
        }

        public String simpleFileName() {
            return artifact() + "-" + version() + ".jar";
        }
    }

    private static String asString(final Object value, final String fallback) {
        return value instanceof String ? (String) value : fallback;
    }

    private static int asInt(final Object value, final int fallback) {
        if (value instanceof Long) return ((Long) value).intValue();
        if (value instanceof Number) return ((Number) value).intValue();
        return fallback;
    }
}

package issuno.core

/** Reads and writes `.issuno/config.yml` (SPEC 4.17). Unknown keys are tolerated and kept by `init` only. */
object ConfigFormat {
    private val prefixRe = Regex("^[a-z][a-z0-9]{0,9}$")
    private val statusRe = Regex("^[a-z][a-z0-9_-]{0,31}$")

    fun validPrefix(p: String): Boolean = prefixRe.matches(p)

    fun parse(text: String): Config {
        val m = YamlReader.parseMap(text).entries
        val version = m["schema_version"]?.scalarText?.toIntOrNull()
            ?: invalid("CONFIG_INVALID", "config.yml: schema_version must be an integer")
        val project = (m["project"] as? YMap)?.entries.orEmpty()
        val prefix = project["prefix"]?.scalarText ?: "is"
        if (!validPrefix(prefix)) invalid("CONFIG_INVALID", "config.yml: project.prefix '$prefix' must match ${prefixRe.pattern}")
        val idMode = when (val s = m["id_mode"]?.scalarText ?: "hash") {
            "hash" -> IdMode.HASH
            "counter" -> IdMode.COUNTER
            else -> invalid("CONFIG_INVALID", "config.yml: id_mode '$s' is not one of hash, counter")
        }
        val zeroPad = when (val z = m["zero_padded_ids"]?.scalarText) {
            null, "false", "off" -> 0
            "true", "on" -> 3
            else -> z.toIntOrNull()?.takeIf { it in 0..12 }
                ?: invalid("CONFIG_INVALID", "config.yml: zero_padded_ids must be a boolean or a width 0-12")
        }
        val statuses = (m["statuses"] as? YList)?.items?.map { e ->
            val em = (e as? YMap)?.entries ?: invalid("CONFIG_INVALID", "config.yml: each status needs {name, category}")
            val name = em["name"]?.scalarText ?: invalid("CONFIG_INVALID", "config.yml: status without a name")
            if (!statusRe.matches(name)) invalid("CONFIG_INVALID", "config.yml: status name '$name' must match ${statusRe.pattern}")
            val catText = em["category"]?.scalarText ?: invalid("CONFIG_INVALID", "config.yml: status '$name' has no category")
            val cat = Category.parse(catText)
                ?: invalid("CONFIG_INVALID", "config.yml: status '$name' has unknown category '$catText'", "use one of ${Category.entries.joinToString { it.wire }}")
            StatusDef(name, cat)
        } ?: Config.DEFAULT_STATUSES
        if (statuses.map { it.name }.toSet().size != statuses.size) invalid("CONFIG_INVALID", "config.yml: duplicate status names")
        for (c in listOf(Category.BACKLOG, Category.DONE)) {
            if (statuses.none { it.category == c }) invalid("CONFIG_INVALID", "config.yml: at least one status needs category ${c.wire}")
        }
        val defaultStatus = m["default_status"]?.scalarText ?: statuses.first { it.category == Category.BACKLOG }.name
        if (statuses.none { it.name == defaultStatus }) invalid("CONFIG_INVALID", "config.yml: default_status '$defaultStatus' is not a configured status")
        return Config(
            schemaVersion = version,
            projectName = project["name"]?.scalarText ?: "",
            prefix = prefix,
            idMode = idMode,
            zeroPad = zeroPad,
            defaultStatus = defaultStatus,
            statuses = statuses,
            mcp = parseMcp(m["mcp"]),
        )
    }

    private fun parseMcp(v: YValue?): McpConfig {
        if (v == null || v == YNull) return McpConfig()
        val m = (v as? YMap)?.entries ?: invalid("CONFIG_INVALID", "config.yml: mcp must be a map")
        val tier = m["tier"]?.scalarText
        if (tier != null && tier !in McpConfig.TIERS) {
            invalid("CONFIG_INVALID", "config.yml: mcp.tier '$tier' is not one of ${McpConfig.TIERS.joinToString()}")
        }
        val readOnly = when (val r = m["read_only"]?.scalarText) {
            null, "false", "off" -> false
            "true", "on" -> true
            else -> invalid("CONFIG_INVALID", "config.yml: mcp.read_only '$r' must be a boolean")
        }
        fun names(key: String): List<String>? = m[key]?.let { list ->
            if (list == YNull) return@let null
            (list as? YList)?.items?.map { it.scalarText ?: invalid("CONFIG_INVALID", "config.yml: mcp.$key must list tool names") }
                ?: invalid("CONFIG_INVALID", "config.yml: mcp.$key must be a list of tool names")
        }
        return McpConfig(tier, readOnly, names("allow"), names("deny").orEmpty())
    }

    fun write(c: Config): String {
        val m = LinkedHashMap<String, YValue>()
        m["schema_version"] = YScalar(c.schemaVersion.toString(), str = false)
        m["project"] = YMap(linkedMapOf("name" to yStr(c.projectName), "prefix" to yStr(c.prefix)))
        m["id_mode"] = yStr(c.idMode.wire)
        if (c.zeroPad > 0) m["zero_padded_ids"] = YScalar(c.zeroPad.toString(), str = false)
        m["default_status"] = yStr(c.defaultStatus)
        m["statuses"] = YList(c.statuses.map { YMap(linkedMapOf("name" to yStr(it.name), "category" to yStr(it.category.wire))) })
        return "# Issuno project configuration (SPEC 4.17). Personal overrides go in config.local.yml.\n" +
            YamlWriter.write(YMap(m))
    }
}

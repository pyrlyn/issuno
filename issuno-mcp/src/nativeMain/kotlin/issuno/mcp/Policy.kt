package issuno.mcp

import issuno.core.Exit
import issuno.core.IssunoException
import issuno.core.McpConfig

/**
 * MCP permissions (SPEC 4.16): read-only mode and allow/deny lists. Tiers decide which tools are listed
 * at start; these rules decide which may run. Command-line flags and the `mcp.*` keys of the project the
 * server started in apply to every call; the `mcp.*` keys of the project a call targets apply on top, so
 * the stricter setting always wins.
 */
class McpPolicy(val tier: Tier, private val base: McpConfig) {

    /** Why [tool] may not run with [args] in a project configured with [project], or null if it may. */
    fun denial(tool: ToolDef, args: Args?, project: McpConfig? = null): IssunoException? {
        project?.let { unknownNames(it) }?.let { return it }
        for (cfg in listOfNotNull(base, project)) {
            if (tool.name in cfg.deny) return denied("TOOL_DENIED", "tool ${tool.name} is on the mcp.deny list", "remove it from mcp.deny in .issuno/config.yml")
            cfg.allow?.let { if (tool.name !in it) return denied("TOOL_DENIED", "tool ${tool.name} is not on the mcp.allow list", "add it to mcp.allow in .issuno/config.yml") }
            val writes = if (args == null) !tool.readOnly && tool.mutates(EMPTY) else tool.mutates(args)
            if (cfg.readOnly && writes) return denied("READ_ONLY", "tool ${tool.name} would change data, and the MCP server is read-only", "restart without --read-only or set mcp.read_only: false")
        }
        return null
    }

    /** Listed at start: inside the tier and allowed in principle (a tool that can run read-only stays). */
    fun listed(tool: ToolDef): Boolean = tool.tier <= tier && denial(tool, null) == null

    companion object {
        private val EMPTY = Args(kotlinx.serialization.json.JsonObject(emptyMap()), "")

        fun denied(code: String, message: String, hint: String? = null) = IssunoException(Exit.DENIED, code, message, hint)

        /** A misspelled name would silently deny nothing, so it makes the config invalid (exit 3). */
        private fun unknownNames(config: McpConfig): IssunoException? {
            for ((key, names) in listOf("allow" to config.allow.orEmpty(), "deny" to config.deny)) {
                val unknown = names.filter { it !in IssunoTools.byName }
                if (unknown.isEmpty()) continue
                return IssunoException(
                    Exit.INVALID, "CONFIG_INVALID", "config.yml: mcp.$key: ${unknown.joinToString()} is not a tool that can be allowed or denied",
                    "accepted: ${IssunoTools.byName.keys.joinToString()}",
                )
            }
            return null
        }

        /** Flags win over the start project's config; the built-in default tier is standard (4.17). */
        fun of(flagTier: String?, flagReadOnly: Boolean, config: McpConfig?): McpPolicy {
            val cfg = config ?: McpConfig()
            unknownNames(cfg)?.let { throw it }
            val tier = Tier.parse(flagTier ?: cfg.tier ?: "standard")
                ?: throw IssunoException(Exit.USAGE, "ARGUMENT_INVALID", "tier '$flagTier' is not one of ${Tier.entries.joinToString { it.wire }}")
            return McpPolicy(tier, cfg.copy(readOnly = cfg.readOnly || flagReadOnly))
        }
    }
}

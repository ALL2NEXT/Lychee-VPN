package io.github.all2next.vpn.modules.subscription.importer

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.protocol.*
import java.security.MessageDigest

internal data class ImportReport(val nodes: List<Node>, val issues: List<ConfigIssue>)

internal object SubscriptionConverter {
    fun inputs(content: LocalSubscriptionContent, report: (ConfigIssue) -> Unit = {}): List<ProtocolInput> =
        content.fragments.flatMapIndexed { index, fragment ->
            fun issue(code: String, field: String) = report(ConfigIssue(code, field, "import", index + 1))
            val structured = try {
                JsonSubscriptionParser.inputs(fragment) { issue("UNSUPPORTED_EXTENSION", it) }
                    ?: ClashYamlParser.inputs(fragment) { issue("UNSUPPORTED_EXTENSION", it) }
            } catch (_: Exception) {
                issue("IMPORT_ERROR", "document")
                emptyList()
            }
            if (structured != null && structured.isEmpty()) issue("IMPORT_ERROR", "outbound")
            structured ?: SubscriptionTextNormalizer.uris(fragment).mapNotNull {
                uri(it) ?: run { issue("INVALID_URI", "uri"); null }
            }
        }

    fun uri(link: String): ProtocolInput? = runCatching {
        ProtocolInput.uri(link.trim().replace("\\://", "://").replace("\\@", "@"))
    }.getOrNull()

    fun node(input: ProtocolInput): Node? = runCatching { buildNode(input) }.getOrNull()

    private fun buildNode(input: ProtocolInput): Node {
        val spec = input.normalize()
        val endpoint = spec.endpoint
        require(endpoint.host.isNotBlank() && endpoint.port in 1..65535)
        val link = StructuredInput.export(input)
        val id = MessageDigest.getInstance("MD5").digest(link.toByteArray()).joinToString("") { "%02x".format(it) }
        return Node(id, input.name?.trim()?.takeIf(String::isNotEmpty) ?: endpoint.host, spec.type,
            endpoint.host, endpoint.port, link, nodeSpecJson = NodeSpecCodec.encode(spec))
    }

    fun read(content: LocalSubscriptionContent, deduplicate: Boolean = true): ImportReport {
        val issues = mutableListOf<ConfigIssue>()
        val nodes = inputs(content, issues::add).mapIndexedNotNull { index, input ->
            try {
                val node = buildNode(input)
                val spec = node.spec
                NodeValidator.errors(spec).forEach {
                    issues += ConfigIssue("INVALID_PARAMETER", it, "validation", index + 1, spec.type.protocol)
                }
                if (spec.source.unknown.isNotEmpty()) {
                    issues += ConfigIssue("UNKNOWN_FIELDS", "source", "import", index + 1, spec.type.protocol)
                }
                node
            } catch (error: Exception) {
                val message = error.message.orEmpty()
                val code = message.substringBefore(':').takeIf { it in setOf("INVALID_DURATION",
                    "UNSUPPORTED_PROTOCOL", "UNSUPPORTED_TRANSPORT", "UNSUPPORTED_SECURITY", "UNSUPPORTED_EXTENSION",
                    "INVALID_PARAMETER") }
                val field = if (code != null) message.substringAfter(": ", "protocol") else "node"
                issues += ConfigIssue(code ?: "INVALID_PARAMETER", field, "import", index + 1)
                null
            }
        }
        return ImportReport(if (deduplicate) nodes.distinctBy(Node::id) else nodes, issues)
    }

    fun nodes(content: LocalSubscriptionContent) = read(content).nodes
}

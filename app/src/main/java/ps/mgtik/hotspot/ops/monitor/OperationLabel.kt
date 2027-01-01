package ps.mgtik.hotspot.ops.monitor

enum class OperationVerb { READ, ADD, UPDATE, REMOVE, COMMAND }

/** يفصل `api:add /ip/hotspot/user` إلى فعل ومسار لعرضه بلغة المستخدم؛ null لما ليس طلب راوتر. */
object OperationLabel {
    fun parse(operation: String): Pair<OperationVerb, String>? {
        if (!operation.startsWith(RouterCallMapper.OP_PREFIX)) return null
        val body = operation.removePrefix(RouterCallMapper.OP_PREFIX)
        val method = body.substringBefore(' ')
        val path = body.substringAfter(' ', "")
        if (path.isEmpty()) return null
        val verb = when {
            method == "print" || method == "printPage" || method == "raw" -> OperationVerb.READ
            method == "add" -> OperationVerb.ADD
            method == "set" || method == "setSingle" -> OperationVerb.UPDATE
            method == "remove" -> OperationVerb.REMOVE
            method == "command" -> OperationVerb.COMMAND
            method.startsWith("action:") -> return OperationVerb.COMMAND to "$path ${method.removePrefix("action:")}"
            else -> return null
        }
        return verb to path
    }
}

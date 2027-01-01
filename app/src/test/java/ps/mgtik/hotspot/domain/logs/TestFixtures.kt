package ps.mgtik.hotspot.domain.logs

internal fun act(id: String, name: String, target: String, vararg p: Pair<String, String>, default: Boolean = false) =
    LoggingAction(id, name, target, mapOf(*p), default)

internal fun rule(id: String, topics: String, action: String, prefix: String = "", disabled: Boolean = false) =
    LoggingRule(id, LoggingTopics.tokens(topics), action, prefix, disabled, builtIn = false)

internal fun caps(config: LoggingConfig, observed: Set<String> = emptySet()) =
    LoggingCapabilities(LoggingCapabilities.observedFrom(config, observed), config.actions, null, null)

internal fun ev(id: String, epoch: Long?, source: EventSource = EventSource.SYSTEM, kind: String? = null, level: EventLevel = EventLevel.INFO,
                topics: String = "system,info", msg: String = "m", user: String? = null, ip: String? = null, seq: Int = 0) =
    LogEvent(id, source, epoch, "", LoggingTopics.tokens(topics), level, msg, user, ip, null, null, kind, null, seq)

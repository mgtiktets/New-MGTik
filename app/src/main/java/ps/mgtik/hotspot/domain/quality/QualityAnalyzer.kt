package ps.mgtik.hotspot.domain.quality

/** حدود أولية قابلة للضبط: زمن 150ms، تذبذب 30ms، فقد 3%، معالج 80%. تحتاج 3 عينات على الأقل. */
object QualityAnalyzer {
    data class Point(val latency: Double?, val jitter: Double?, val loss: Int?, val cpu: Int?)
    data class Finding(val key: String, val title: String, val confidence: String, val evidence: String, val advice: String)

    fun analyze(points: List<Point>): List<Finding>? {
        val last = points.takeLast(3)
        if (last.size < 3) return null
        fun avg(values: List<Double>) = if (values.isEmpty()) 0.0 else values.average()
        val latency = avg(last.mapNotNull { it.latency })
        val jitter = avg(last.mapNotNull { it.jitter })
        val loss = avg(last.mapNotNull { it.loss?.toDouble() })
        val cpu = avg(last.mapNotNull { it.cpu?.toDouble() })
        val evidence = "متوسط 3 عينات: زمن ${latency.toInt()}ms، تذبذب ${jitter.toInt()}ms، فقد ${loss.toInt()}%، معالج ${cpu.toInt()}%"
        val out = mutableListOf<Finding>()
        val slow = latency > 150 || jitter > 30
        if (cpu > 80 && (slow || loss > 3)) out += Finding("cpu", "ضغط على الراوتر", "مرجح", evidence,
            "راجع استهلاك المعالج وعدد الطوابير وقواعد Mangle")
        else if (slow && loss > 3) out += Finding("line", "تراجع في جودة الخط", "محتمل", evidence,
            "افحص واجهة WAN وقارن استهلاكها بسعة الخط")
        if (last.all { it.latency == null }) out += Finding("down", "لا ردود من هدف الفحص", "مؤكد من القياس", evidence,
            "تحقق من WAN، وجرّب هدفاً آخر قبل الحكم بانقطاع الإنترنت")
        return out
    }
}

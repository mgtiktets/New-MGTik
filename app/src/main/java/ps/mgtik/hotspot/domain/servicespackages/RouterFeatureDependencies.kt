package ps.mgtik.hotspot.domain.servicespackages

/** الربط الموحد بين ميزات RouterOS والحزم ومراكز التطبيق التي تعتمد عليها. */
object RouterFeatureDependencies {
    enum class Feature(val packageName: String, val title: String, val centers: List<String>) {
        USER_MANAGER("user-manager", "User Manager", listOf("مركز User Manager", "مركز البرودباند")),
        BROADBAND_PPP("ppp", "PPP / Broadband", listOf("مركز البرودباند", "مركز خدمات الشبكة")),
        HOTSPOT("hotspot", "Hotspot", listOf("مركز خدمات الشبكة", "مركز الهوتسبوت"))
    }

    enum class State { READY, DISABLED, PENDING_REBOOT, AVAILABLE_NOT_INSTALLED, MISSING, VERSION_MISMATCH, VERSION_UNKNOWN, UNKNOWN }

    enum class ChangeAction { ENABLE, DISABLE, UNINSTALL, UNSCHEDULE }

    data class FeatureImpact(
        val feature: Feature,
        val readiness: Readiness,
        /** الحالة المباشرة بعد الأمر: قد تبقى بانتظار إعادة تشغيل RouterOS. */
        val projectedState: State,
        /** الجاهزية المتوقعة بعد إعادة التشغيل وتطبيق تغيير الحزمة. */
        val postRebootState: State
    )

    data class ChangeAssessment(
        val packageName: String,
        val action: ChangeAction,
        val impacts: List<FeatureImpact>
    ) {
        val destructive: Boolean get() = action == ChangeAction.DISABLE || action == ChangeAction.UNINSTALL
        val affectedCenters: List<String> get() = impacts.flatMap { it.feature.centers }.distinct()
        val currentlyReady: List<FeatureImpact> get() = impacts.filter { it.readiness.state == State.READY }
        val uncertain: List<FeatureImpact> get() = impacts.filter {
            it.readiness.state == State.UNKNOWN || it.readiness.state == State.VERSION_UNKNOWN
        }
    }

    data class Readiness(
        val feature: Feature,
        val state: State,
        val packageVersion: String? = null,
        val detail: String
    ) {
        val ready: Boolean get() = state == State.READY
    }

    /** null تعني أن قراءة /system/package لم تنجح؛ لا نستنتج أن الحزمة مفقودة. */
    fun evaluate(feature: Feature, packages: List<RouterPackage>?, systemVersion: String? = null): Readiness {
        if (packages == null) return Readiness(feature, State.UNKNOWN, detail = "تعذرت قراءة قائمة الحزم")
        val pkg = packages.firstOrNull { it.name.equals(feature.packageName, ignoreCase = true) }
            ?: return Readiness(feature, State.MISSING, detail = "الحزمة ${feature.packageName} غير موجودة في قائمة الراوتر")
        val installedVersion = RosVersion.parse(pkg.version)
        val routerVersion = RosVersion.parse(systemVersion)
        val state = when {
            pkg.scheduled != null -> State.PENDING_REBOOT
            pkg.availableOnly -> State.AVAILABLE_NOT_INSTALLED
            pkg.disabled -> State.DISABLED
            systemVersion.isNullOrBlank() || installedVersion == null || routerVersion == null -> State.VERSION_UNKNOWN
            installedVersion != null && routerVersion != null && installedVersion != routerVersion -> State.VERSION_MISMATCH
            else -> State.READY
        }
        val detail = when (state) {
            State.READY -> "الحزمة مثبتة ومفعّلة"
            State.DISABLED -> "الحزمة مثبتة لكنها معطّلة"
            State.PENDING_REBOOT -> "تغيير الحزمة ينتظر إعادة تشغيل الراوتر"
            State.AVAILABLE_NOT_INSTALLED -> "الحزمة متاحة للتنزيل لكنها غير مثبتة"
            State.MISSING -> "الحزمة غير موجودة"
            State.VERSION_MISMATCH -> "إصدار الحزمة ${pkg.version} لا يطابق إصدار RouterOS ${systemVersion}"
            State.VERSION_UNKNOWN -> "تعذر التحقق من توافق إصدار الحزمة مع RouterOS"
            State.UNKNOWN -> "حالة الحزمة غير معروفة"
        }
        return Readiness(feature, state, pkg.version, detail)
    }

    fun evaluateAll(packages: List<RouterPackage>?, systemVersion: String? = null): List<Readiness> =
        Feature.entries.map { evaluate(it, packages, systemVersion) }

    /** يحسب الجاهزية الحالية والمتوقعة بعد تنفيذ الإجراء، دون تعديل قائمة الحزم الأصلية. */
    fun assessChange(
        packageName: String,
        action: ChangeAction,
        packages: List<RouterPackage>?,
        systemVersion: String?
    ): ChangeAssessment {
        val impacts = Feature.entries
            .filter { it.packageName.equals(packageName, ignoreCase = true) }
            .map { feature ->
                val readiness = evaluate(feature, packages, systemVersion)
                val projectedPackages = when (action) {
                    ChangeAction.ENABLE -> packages?.map {
                        if (it.name.equals(packageName, ignoreCase = true)) it.copy(disabled = false, scheduled = null) else it
                    }
                    ChangeAction.DISABLE -> packages?.map {
                        if (it.name.equals(packageName, ignoreCase = true)) it.copy(disabled = true, scheduled = null) else it
                    }
                    ChangeAction.UNINSTALL -> packages?.filterNot { it.name.equals(packageName, ignoreCase = true) }
                    ChangeAction.UNSCHEDULE -> packages?.map {
                        if (it.name.equals(packageName, ignoreCase = true)) it.copy(scheduled = null) else it
                    }
                }
                val afterReboot = evaluate(feature, projectedPackages, systemVersion).state
                val immediate = when (action) {
                    ChangeAction.ENABLE, ChangeAction.DISABLE, ChangeAction.UNINSTALL ->
                        if (packages == null) State.UNKNOWN else State.PENDING_REBOOT
                    ChangeAction.UNSCHEDULE -> afterReboot
                }
                FeatureImpact(feature, readiness, immediate, afterReboot)
            }
        return ChangeAssessment(packageName, action, impacts)
    }

    /** المراكز التابعة لحزمة بعينها؛ تُستخدم لبناء روابط الاعتماد في الواجهات. */
    fun consumers(packageName: String): List<String> =
        Feature.entries.filter { it.packageName.equals(packageName, ignoreCase = true) }
            .flatMap { it.centers }.distinct()
}

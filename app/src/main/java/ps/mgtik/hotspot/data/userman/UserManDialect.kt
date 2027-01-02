package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.domain.model.LogServerFilter
import ps.mgtik.hotspot.domain.model.UmLogRaw
import ps.mgtik.hotspot.domain.model.UserManConfig

/**
 * UserManDialect - كل ما يختلف بين User Manager v6 (/tool/user-manager) وv7 (/user-manager).
 * باقي التطبيق لا يعرف أي جيل يعمل تحته. أسماء الحقول مبنية على توثيق RouterOS ولم تُجرَّب على جهاز حقيقي بعد
 * (انظر USERMAN_MIGRATION في التقرير): كل لهجة معزولة في ملف واحد لتعديلها بسهولة بعد أول اختبار فعلي.
 */
interface UserManDialect {
    val generation: UmGeneration

    /** مسارات المستخدم والجلسات والسجل لهذه اللهجة (للتدقيق فقط): [user, session, log]. */
    fun auditPaths(): List<String>

    /**
     * الوسوم التي تغيّرها كتابة على [path] (للإبطال الدقيق)؛ null = مسار غير معروف فيُبطَل كل شيء.
     * مجموعة فارغة = كتابة لا تقرأ منها أي قراءة مشتركة.
     */
    fun writeTags(path: String): Set<ReadTag>? = null

    suspend fun listPackages(api: RouterApi): List<UmPackage>

    /**
     * ينشئ أو يحدّث Limitation + Profile + Profile-Limitation للباقة (idempotent) وفق [UmPackageSpec]: المكوّن المرجعي لا يُكتب عليه،
     * والحقول خارج [UmPackageSpec.writes] لا تُلمس. فشل خطوة بعد نجاح سابقتها يتراجع عمّا أنشأته أو غيّرته هذه العملية وحدها
     * (لا يُحذف مكوّن موجود مسبقاً)، وأخطاء التراجع تُسجَّل في [log] ولا تحجب الخطأ الأصلي المُعاد رميه.
     */
    suspend fun upsertPackage(api: RouterApi, spec: UmPackageSpec, log: UmOpLog = UmOpLog())

    /** قراءة بعد الكتابة: هل ما على الراوتر الآن يطابق [spec]؟ (المرجع التشغيلي الوحيد لنجاح التنفيذ). */
    suspend fun verifyPackage(api: RouterApi, spec: UmPackageSpec): UmVerification

    /**
     * يكتب حقل price على Profile قائم فقط (لا ينشئ Profile ولا Limitation ولا رابطاً) ثم يعيد قراءته.
     * null = الباقة غير موجودة على الراوتر (لا شيء كُتب).
     */
    suspend fun setProfilePrice(api: RouterApi, name: String, priceMinor: Long): UmProfile?

    /** يحذف Profile الباقة وروابطه، ويحذف Limitation المشتق mgtik-<name> فقط إن لم يربطه Profile آخر. لا يحذف أي Limitation مشترك/خارجي. */
    suspend fun deletePackage(api: RouterApi, name: String): Boolean

    // ───────────── Profiles وLimitations كمكونات مستقلة ─────────────

    suspend fun listProfiles(api: RouterApi): List<UmProfile>
    suspend fun listLimitations(api: RouterApi): List<UmLimitation>

    /** Profiles وLimitations والمستخدمون المرتبطون بكل Profile بقراءة واحدة متسقة (لحساب العلاقات والأثر). */
    suspend fun readGraph(api: RouterApi): UmGraph

    /** ينشئ Limitation جديداً؛ يرفض (RouterCommandRejected) إن كان الاسم موجوداً: لا استبدال صامت لمكوّن قائم. */
    suspend fun createLimitation(api: RouterApi, spec: UmLimitationSpec)

    /** يعدّل Limitation موجوداً (الحقول null لا تُلمس). false = غير موجود. */
    suspend fun updateLimitation(api: RouterApi, spec: UmLimitationSpec): Boolean

    /** يعيد تسمية Limitation مع الإبقاء على روابطه بـ Profiles. false = غير موجود. يرفض اسماً مأخوذاً. */
    suspend fun renameLimitation(api: RouterApi, oldName: String, newName: String): Boolean

    /** يحذف Limitation غير المرتبط فقط؛ يرفض الحذف ما دام أي Profile يشير إليه. لا يفصل الروابط ضمنياً. */
    suspend fun removeLimitation(api: RouterApi, name: String): Boolean

    suspend fun createProfile(api: RouterApi, spec: UmProfileSpec)
    suspend fun updateProfile(api: RouterApi, spec: UmProfileSpec): Boolean

    /** يعيد تسمية Profile مع روابطه ومستخدميه ([syncNameForUsers] يغيّر name-for-users أيضاً). يرفض اسماً مأخوذاً. */
    suspend fun renameProfile(api: RouterApi, oldName: String, newName: String, syncNameForUsers: Boolean = false): Boolean

    /** يحذف Profile وروابطه بـ Limitations فقط (الـ Limitations نفسها تبقى). الفحص الوقائي مسؤولية المستدعي. */
    suspend fun removeProfile(api: RouterApi, name: String): Boolean

    /** يضبط روابط Profile بـ Limitations على [names] بالضبط (تُضاف الناقصة وتُفصل الزائدة دون حذف أي Limitation). */
    suspend fun setProfileLimitations(api: RouterApi, profile: String, names: List<String>): UmLinkChange

    suspend fun linkLimitation(api: RouterApi, profile: String, limitation: String): Boolean
    suspend fun unlinkLimitation(api: RouterApi, profile: String, limitation: String): Boolean

    /** يعيد مكوّناً إلى لقطة محفوظة (كل القيم صراحةً؛ الروابط لـ Profile تُعاد لما كانت وما فُقد منها يُذكر في الناتج). */
    suspend fun restoreSnapshot(api: RouterApi, snapshot: UmSnapshot): List<String>

    /** يعيد تسمية الباقة وLimitation المشتقة منها دون المساس بالمستخدمين المسندين لها. false = الباقة القديمة غير موجودة. */
    suspend fun renamePackage(api: RouterApi, oldName: String, newName: String): Boolean

    suspend fun listUsers(api: RouterApi): List<UmUser>

    /** (الاسم، التعليق) فقط للمستخدمين: مسار خفيف لا يقرأ الباقات. للوسوم والتوليد والحذف بالتعليق. */
    suspend fun listUserNames(api: RouterApi): List<Pair<String, String>> = listUsers(api).map { it.name to it.comment.orEmpty() }

    /** «مستخدم ← باقته الحالية» لمن لهم باقة. v7: قراءة واحدة لـ user-profile. */
    suspend fun userPackages(api: RouterApi): Map<String, String> =
        listUsers(api).mapNotNull { u -> u.packageName?.takeIf(String::isNotBlank)?.let { u.name to it } }.toMap()

    /** أسماء المستخدمين المسنَدة لهذه الباقة حالياً على الراوتر (حارس الحذف: لا تُحذف باقة عليها مستخدمون). */
    suspend fun usersOnPackage(api: RouterApi, packageName: String): List<String> =
        userPackages(api).filter { it.value.equals(packageName, ignoreCase = true) }.keys.toList()

    suspend fun findUser(api: RouterApi, name: String): UmUser?

    /**
     * عدّادات استهلاك مستخدم واحد من صفه في User Manager بطلب واحد مرشَّح بالاسم وبحقول محددة فقط (`.proplist`)، لا مسح لجلساته.
     * null = اللهجة لا تدعمها أو المستخدم غير موجود (يعود المستدعي لمسح الجلسات).
     */
    suspend fun userRowStats(api: RouterApi, name: String): UmUserRowStats? = null

    /** ينشئ مستخدماً ويُسند له الباقة (إن وُجدت). يرمي [RouterCommandRejected] عند رفض الراوتر. */
    suspend fun createUser(api: RouterApi, name: String, password: String, comment: String, packageName: String?, disabled: Boolean)

    suspend fun setDisabled(api: RouterApi, name: String, disabled: Boolean)

    /** تعديل الحقول الإدارية للحساب دون تغيير اشتراكه أو إسناد بروفايل جديد. null = الحقل لا يتغير. */
    suspend fun updateUserDetails(api: RouterApi, name: String, password: String?, comment: String?): Boolean =
        throw UnsupportedOperationException("User Manager user details update is not supported by this dialect")

    suspend fun deleteUser(api: RouterApi, name: String): Boolean

    /** مجموع جلسات المستخدم (الوقت والرفع والتنزيل). UserMan لا يحمل العدّادات في صف المستخدم نفسه. */
    suspend fun usage(api: RouterApi, name: String): UmUsage

    /**
     * الجلسات الحيّة الآن من User Manager (مصدر الجلسات والاستهلاك): active صحيح وحالة محاسبة لا تدل على النهاية.
     * سجلات الجلسات التاريخية لا تدخل هنا. مدة كل جلسة = ساعة الراوتر − وقت البداية إن أمكن، وإلا uptime المبلَّغ.
     */
    suspend fun liveSessions(api: RouterApi): List<UmSession>

    /**
     * الجلسات الحيّة لمستخدم **واحد** فقط، مرشَّحة على الراوتر نفسه (لا تُنزَّل جلسات الآخرين). الافتراضي يرشّح محلياً
     * من القراءة الكاملة (للهجات/اختبارات لا تملك مساراً مرشَّحاً)؛ [BaseDialect] يستبدله بقراءة مرشَّحة بالمستخدم.
     */
    suspend fun liveSessionsOf(api: RouterApi, username: String): List<UmSession> =
        liveSessions(api).filter { it.username.equals(username, ignoreCase = true) }

    /**
     * كل إسنادات البروفايل لمستخدم واحد بحالاتها (قراءة فقط). الافتراضي فارغ: اللهجة لا تعرض إلا الباقة الجارية (v6: actual-profile)،
     * فيكتفي المستدعي بها.
     */
    suspend fun profileAssignments(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.model.UserProfileAssignment> = emptyList()

    /** حالات كل تعيينات مستخدم واحد لإعادة التحقق قبل الحذف؛ null = تعذّرت القراءة (لا يُحذف). */
    suspend fun assignmentStates(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.umengine.ProfileState>? = null

    /** كل صفوف إسنادات البروفايل لكل المستخدمين في قراءة واحدة (لفلاتر القائمة)؛ null = اللهجة لا مصدر موثوقاً لها. قراءة فقط. */
    suspend fun allAssignmentRows(api: RouterApi): ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk? = null

    suspend fun allAssignmentRows(api: RouterApi, usernames: List<String>): ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk? =
        allAssignmentRows(api)

    suspend fun readInventory(api: RouterApi): UmUserInventory {
        val users = listUsers(api)
        return UmUserInventory(users, allAssignmentRows(api, users.map { it.name }))
    }

    /** Default compatibility path. RouterOS v6/v7 override this with a no-per-user-read batch implementation. */
    suspend fun createUsersBulk(
        api: RouterApi, requests: List<UmUserCreateRequest>, existing: UmUserInventory
    ): Map<String, String> {
        requests.forEach { request ->
            createUser(api, request.name, request.password, request.comment, request.profileName, request.disabled)
        }
        return emptyMap()
    }

    /** حذف الحساب وروابط بروفايلاته ضمن الجلسة نفسها. */
    suspend fun deleteUsersBulk(
        api: RouterApi, users: List<UmUser>,
        assignments: ps.mgtik.hotspot.domain.umengine.UmAssignmentBulk?
    ): Set<String> {
        val deleted = linkedSetOf<String>()
        for (account in users) if (deleteUser(api, account.name)) deleted += account.name.lowercase()
        return deleted
    }


    /** الباقة الجارية لمستخدم واحد بطلب مرشَّح بالاسم، بدل قراءة جدول كل المستخدمين ([userPackages]). null = لا باقة جارية/غير موجود. */
    suspend fun userPackageOf(api: RouterApi, username: String): String? =
        findUser(api, username)?.packageName?.takeIf { it.isNotBlank() }

    /**
     * قراءة دفعية (قراءة فقط) لكل ما يلزم لتصنيف حالات المستخدمين: المستخدمون والباقات وسجل الجلسات والفترات الجارية وساعة الراوتر.
     * عدد الطلبات ثابت مهما بلغ عدد المستخدمين.
     */
    suspend fun usageOverview(api: RouterApi): UmUsageOverview

    /** الجزء الخفيف من [usageOverview] (بلا جدول الجلسات): يُقرأ ويُخزَّن ويُبطَل مستقلاً عن الجلسات. */
    suspend fun usersOverview(api: RouterApi): UmUsersOverview

    /** الجزء الثقيل: سجل الجلسات بالحقول التي يستعملها التصنيف فقط (بلا عناوين ولا NAS ولا سبب الإنهاء). */
    suspend fun sessionsOverview(api: RouterApi): List<UmSession>

    // ───── وحدة User Manager Cleanup (تُنفَّذ في BaseDialect؛ الافتراضي = غير مدعوم فلا تتأثر لهجة لا تعرفها) ─────

    /** كل صفوف الجلسات (بـ .id) مع ساعة الراوتر، لوحدة التنظيف. */
    suspend fun readSessionsForCleanup(api: RouterApi): UmSessionsRead = throw UnsupportedOperationException("session cleanup")

    /** حالة الجلسات بأقل خصائص (.id, user, active, status) للتحقق قبل الحذف وبعده. */
    suspend fun readSessionStates(api: RouterApi): List<UmSession> = throw UnsupportedOperationException("session cleanup")

    /** حذف صف جلسة واحد بمعرّفه. true = قبِل الراوتر الأمر؛ النجاح لا يُعلن إلا بعد [readSessionStates]. */
    suspend fun removeSession(api: RouterApi, id: String): Boolean = throw UnsupportedOperationException("session cleanup")

    /** صفوف UM Log الخام كما يوفرها الراوتر (قراءة فقط): v6 قائمة log الخاصة بـ User Manager، v7 سجل النظام بموضوع user-manager. */
    suspend fun readLog(api: RouterApi): UmLogRaw

    /** جلسات مستخدم واحد التاريخية من User Manager (قراءة فقط) لتحليل نشاطه؛ السجل الخام يُقرأ مرة واحدة مشتركة عبر [readLog]. */
    suspend fun userSessions(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.model.UserSessionRaw>

    /**
     * سجل جلسات مستخدم من User Manager نفسه (المنتهية والجارية)، الأحدث أولاً، بلا تكرار وبحدّ [limit].
     * هذا هو المصدر التاريخي الحقيقي (بداية/نهاية/سبب إنهاء/NAS)؛ لا يُستنتج من رصد الجلسات الحية.
     * الحقول غير المدعومة على الراوتر تبقى فارغة ولا تُخمَّن.
     */
    suspend fun sessionHistory(api: RouterApi, username: String, limit: Int = 200): List<UmSession>

    /** ساعة الراوتر الآن (ثوانٍ على محوره) لتحويل أوقات السجل إلى لحظات حقيقية؛ null = غير مقروءة. */
    suspend fun readRouterClock(api: RouterApi): Long? = null

    /**
     * فحص قدرات الاستعلام على جلسات مستخدم واحد (قراءة فقط، من شاشة التشخيص فقط): الجلسات بترتيب الراوتر، عدّادات الصف،
     * واستعلاما مقارنة زمنية (بنص الراوتر وبصيغة التطبيق) يقابلهما حساب التطبيق نفسه. لا يُستعمل في مسار العرض.
     */
    suspend fun probeSessions(api: RouterApi, username: String): UmSessionProbeRaw = throw UnsupportedOperationException("session probe")

    /**
     * جلسات مستخدم واحد التي بدأت **بعد** [sinceRouterSeconds] (محور ساعة الراوتر)، مرشَّحة على الراوتر بمقارنة حقل البدء [startKey]،
     * الأحدث أولاً بلا تكرار. لا تُستدعى إلا إن أثبت [UmProbeJudge.timeFilter] صحة الاستعلام على هذا الراوتر ([UmCapabilities.timeFilterTrusted]).
     */
    suspend fun sessionsSince(api: RouterApi, username: String, startKey: String, sinceRouterSeconds: Long): List<UmSession> =
        throw UnsupportedOperationException("session window")

    /** إسناد باقة جديدة (تجديد): فترة جديدة بعدّادات جديدة، لا تصفير للعدّادات القديمة. */
    /**
     * إسناد باقة (فترة) للمستخدم. idempotent: إعادة المحاولة بعد نجاح ضاع إقراره لا تُنشئ تفعيلاً ثانياً.
     * [renew] = تجديد صريح (فترة جديدة حتى لو كانت الباقة نفسها)؛ وإلا يُتخطى الإسناد إن كانت باقته الحالية هي نفسها.
     */
    suspend fun activatePackage(api: RouterApi, userName: String, packageName: String, renew: Boolean = false)

    /**
     * استهلاك الفترة الحالية فقط (الجلسات التي بدأت منذ بدء تفعيل الباقة الجاري): هو ما تُقارَن به حدود الباقة لأن الحدود في User Manager
     * تُفرض لكل فترة. [usage] يبقى الإجمالي التاريخي لكل الجلسات. حين لا يُعرف بدء الفترة (v6، أو راوتر لا يعرض الحقل) يساوي [usage].
     */
    suspend fun periodUsage(api: RouterApi, name: String): UmUsage = usage(api, name)

    /**
     * (استهلاك الفترة الحالية، الإجمالي). [rows] = جلسات المستخدم المقروءة أصلاً (القراءة المشتركة، مرتّبة بلا تكرار): تُحسب منها بلا طلب جديد للراوتر؛
     * null = تُقرأ هنا (التحقق بعد الكتابة).
     */
    suspend fun periodAndTotalUsage(api: RouterApi, name: String, rows: List<UmSession>? = null): Pair<UmUsage, UmUsage> = periodUsage(api, name) to usage(api, name)

    /**
     * بحث السجل: يدفع إلى الراوتر مرشحات المساواة (المستخدم، نوع السجل) متى ثبت اسم الحقل، ويُبلغ بما طُبّق فعلاً في
     * [UmLogRaw.appliedOnRouter]؛ ما لم يُطبَّق يُطبَّق محلياً. الافتراضي: قراءة كاملة بلا مرشحات.
     */
    suspend fun searchLog(api: RouterApi, username: String?, rawType: String?): UmLogRaw = readLog(api)

    /** سجل User Manager لمستخدم واحد. الافتراضي: السجل كاملاً (يُرشَّح على الجهاز)؛ لهجة تستطيع الترشيح على الراوتر تعيد صفوف المستخدم فقط. */
    suspend fun readUserLog(api: RouterApi, username: String): UmLogRaw = readLog(api)

    /** نهاية الفترة الجارية للمستخدم مع ساعة الراوتر؛ null حين لا يعرضها الراوتر (v6) أو لا فترة جارية. */
    suspend fun currentPeriodEnd(api: RouterApi, name: String): UmPeriodEnd? = null

    // ───────────── الحالة والتهيئة والصيانة (شاشة إعداد User Manager وقسم التشخيص والصيانة) ─────────────

    /** لقطة حالة كاملة بالقراءة فقط: الحزمة والتفعيل وسجل الراوتر (NAS) وRADIUS وuse-radius وأعداد المستخدمين والباقات. */
    suspend fun inspect(api: RouterApi, cfg: UserManConfig, routerOsVersion: String): UmStatus

    /** يحفظ نسخة من قاعدة بيانات User Manager على الراوتر نفسه باسم [name] (ملف .umb). */
    suspend fun backupDatabase(api: RouterApi, name: String)

    /** تحسين قاعدة البيانات (v7 فقط). false = غير مدعوم في هذا الجيل. */
    suspend fun optimizeDatabase(api: RouterApi): Boolean

    /** save على الراوتر باسم [name] (ملف name.umb). [overwrite]=false في كل نسخ احتياطي (v6 بلا معامل overwrite: الفحص المسبق مسؤولية المستدعي). */
    suspend fun saveDatabase(api: RouterApi, name: String, overwrite: Boolean)

    /** load: يستبدل القاعدة الحالية بمحتوى name.umb الموجود على الراوتر. */
    suspend fun loadDatabase(api: RouterApi, name: String)

    /** حجم القاعدة والمساحة الحرة ومسارها وعدد المستخدمين (القيم غير المتاحة في الجيل = null). */
    suspend fun databaseInfo(api: RouterApi): ps.mgtik.hotspot.domain.dbbackup.UmDbInfo

    /** Limitations أنشأها التطبيق (بادئة mgtik-) ولا باقة لها (بقايا حذف/إعادة تسمية ناقصة). */
    suspend fun orphanLimitations(api: RouterApi): List<String>

    /** يحذف بقايا Limitations المشتقة غير المرتبطة فقط؛ يتخطى أي عنصر ما زال مرتبطاً بـ Profile. يعيد عدد ما حُذف فعلاً. */
    suspend fun removeLimitations(api: RouterApi, names: Collection<String>): Int
}

/** مساعدات مشتركة بين اللهجتين. */
private const val USER_ACTIVITY_SESSION_LIMIT = 1000

internal abstract class BaseDialect : UserManDialect {


    protected fun JsonObject.isTrue(key: String): Boolean {
        val v = string(key)
        return v.equals("true", ignoreCase = true) || v.equals("yes", ignoreCase = true)
    }

    protected suspend fun RouterApi.idOf(path: String, key: String, value: String): String? =
        print(path, query = mapOf(key to value), props = listOf(".id", key)).firstOrNull()?.string(".id")

    protected fun requireId(id: String?, what: String): String = id ?: throw RouterCommandRejected("no such $what")

    /** يجمع جلسات المستخدم من [sessionPath] (حقول uptime وupload وdownload). */
    protected suspend fun sumSessions(api: RouterApi, sessionPath: String, name: String, sinceSeconds: Long? = null): UmUsage =
        sumRows(userSessionRows(api, sessionPath, name), sinceSeconds)

    /** جلسات المستخدم بلا تكرار (الصف نفسه بمعرّف محاسبة واحد، كي لا يُحتسب استهلاكها مرتين). الحقول المطلوبة فقط: نقل أقل بكثير لمن له جلسات كثيرة. */
    protected suspend fun userSessionRows(api: RouterApi, sessionPath: String, name: String): List<UmSession> =
        UmSessionHistory.dedupe(api.print(sessionPath, query = mapOf("user" to name), props = sessionProps).map(::parseSession))

    protected fun sumRows(all: List<UmSession>, sinceSeconds: Long?): UmUsage {
        // جلسة بلا وقت بدء مفهوم تُحتسب (تحفّظاً): لا نُسقط استهلاكاً لا نستطيع تأريخه
        val rows = all.filter { s ->
            sinceSeconds == null || (UmUnits.parseRouterDateTime(s.startedRaw)?.let { it >= sinceSeconds } ?: true)
        }
        return UmUsage(
            uptimeSeconds = rows.sumOf { it.uptimeSeconds ?: 0L },
            uploadBytes = rows.sumOf { it.uploadBytes },
            downloadBytes = rows.sumOf { it.downloadBytes },
            periodKnown = sinceSeconds != null
        )
    }

    /** اسم Limitation المشتق من اسم الباقة. */
    protected fun limitationName(pkg: String) = "$LIMITATION_PREFIX$pkg"

    /** خصائص Limitation من مواصفة مستقلة: null لا يُرسل (الراوتر يحتفظ بقيمته)، وفي الوقت والنقل 0 = إزالة صريحة. */
    protected fun limitationAttrs(spec: UmLimitationSpec): Map<String, Any?> = buildMap {
        spec.rxKbps?.let { put("rate-limit-rx", UmUnits.formatRate(it)) }
        spec.txKbps?.let { put("rate-limit-tx", UmUnits.formatRate(it)) }
        spec.uptimeSeconds?.let { put("uptime-limit", if (it > 0) "${it}s" else "0s") }
        spec.transferBytes?.let { put("transfer-limit", if (it > 0) it.toString() else "0") }
        spec.downloadBytes?.let { put("download-limit", if (it > 0) it.toString() else "0") }
        spec.uploadBytes?.let { put("upload-limit", if (it > 0) it.toString() else "0") }
        spec.burstRx?.let { putBurst("rx", it) }
        spec.burstTx?.let { putBurst("tx", it) }
        spec.priority?.let { put("rate-limit-priority", it.toString()) }
        // التصفير الدوري غير موجود في v6: لا يُرسل أبداً هناك (التعطيل الصريح عديم الأثر، والتفعيل مرفوض في requireValid)
        if (supportsResetInterval) {
            spec.resetInterval?.let { put("reset-counters-interval", it.wire) }
            spec.resetStartTime?.let { put("reset-counters-start-time", it) }
        }
    }

    /** هل يملك هذا الجيل reset-counters-interval على Limitation؟ v7 نعم. v6 لا (لا خاصية مدمجة؛ المعروف جدولة سكربت خارجي). */
    protected open val supportsResetInterval: Boolean get() = true

    /** اسم خاصية Burst threshold تحدده اللهجة؛ v6 يختار التهجئة التاريخية المثبتة على الراوتر. */
    protected open val burstThresholdPrefix: String get() = "rate-limit-burst-threshold"

    private fun MutableMap<String, Any?>.putBurst(dir: String, b: UmBurstDir) {
        put("rate-limit-burst-$dir", UmUnits.formatRate(b.rateKbps))
        put("$burstThresholdPrefix-$dir", UmUnits.formatRate(b.thresholdKbps))
        put("rate-limit-burst-time-$dir", UmUnits.formatSeconds(b.timeSeconds))
    }

    /** يرفض قبل أي كتابة: إعدادات Burst/حدود غير صالحة أو متعارضة بعد دمجها مع الحالة الحالية على الراوتر. */
    protected fun requireValid(existing: UmLimitation?, spec: UmLimitationSpec) {
        val unsupported = buildList {
            if (!supportsResetInterval && ((spec.resetInterval ?: UmResetInterval.DISABLED) != UmResetInterval.DISABLED || spec.resetStartTime != null)) {
                add(UmLimitIssue(UmLimitRules.UNSUPPORTED, "reset-counters-interval"))
            }
        }
        val issues = unsupported + UmLimitRules.validate(existing, spec)
        if (issues.isNotEmpty()) throw RouterApiException(ApiError(ERR_LIMIT_INVALID, issues.joinToString(",") { "${it.code}:${it.field}" }))
    }

    /** خصائص Profile من مواصفة مستقلة: الصلاحية لا تُرسل 0s إلا بقرار صريح (validityUnlimited)، وعدد الأجهزة قد يكون unlimited. */
    protected fun profileAttrs(spec: UmProfileSpec): Map<String, Any?> = buildMap {
        spec.nameForUsers?.let { put("name-for-users", it) }
        when {
            spec.validityUnlimited -> put("validity", "0s")
            (spec.validitySeconds ?: 0L) > 0L -> put("validity", "${spec.validitySeconds}s")
        }
        when {
            spec.sharedUnlimited -> put("override-shared-users", "unlimited")
            spec.sharedUsers != null -> put("override-shared-users", spec.sharedUsers.coerceAtLeast(1).toString())
        }
        spec.startMode?.let { put(startAttr, startValue(it)) }
        spec.priceMinor?.let { put("price", UmUnits.formatPrice(it)) }
    }

    /** مواصفة Limitation الأساسي من مواصفة الباقة: فقط ما سيُكتب فعلاً ([UmPackageSpec.willWrite]). */
    private fun UmPackageSpec.toLimitationSpec(primary: String) = UmLimitationSpec(
        name = primary,
        rxKbps = rxKbps.takeIf { willWrite(UmWrite.SPEED) },
        txKbps = txKbps.takeIf { willWrite(UmWrite.SPEED) },
        uptimeSeconds = uptimeSeconds?.takeIf { willWrite(UmWrite.UPTIME_LIMIT) },
        transferBytes = transferBytes?.takeIf { willWrite(UmWrite.TRANSFER_LIMIT) },
        downloadBytes = downloadBytes?.takeIf { willWrite(UmWrite.DOWNLOAD_LIMIT) },
        uploadBytes = uploadBytes?.takeIf { willWrite(UmWrite.UPLOAD_LIMIT) },
        burstRx = burstRx?.takeIf { willWrite(UmWrite.BURST) },
        burstTx = burstTx?.takeIf { willWrite(UmWrite.BURST) },
        priority = priority?.takeIf { willWrite(UmWrite.PRIORITY) },
        resetInterval = resetInterval?.takeIf { willWrite(UmWrite.RESET_INTERVAL) },
        resetStartTime = resetStartTime?.takeIf { willWrite(UmWrite.RESET_INTERVAL) }
    )

    private fun UmPackageSpec.toProfileSpec() = UmProfileSpec(
        name = name,
        nameForUsers = name,
        validitySeconds = validitySeconds?.takeIf { willWrite(UmWrite.VALIDITY) && !validityUnlimited },
        validityUnlimited = validityUnlimited && willWrite(UmWrite.VALIDITY),
        sharedUsers = if (willWrite(UmWrite.SHARED_USERS) && !sharedUnlimited) sharedUsers else null,
        sharedUnlimited = sharedUnlimited && willWrite(UmWrite.SHARED_USERS),
        startMode = startMode.takeIf { willWrite(UmWrite.START_MODE) },
        priceMinor = priceMinor?.takeIf { willWrite(UmWrite.PRICE) }
    )

    // ───────────── قراءة المكونات ─────────────

    protected fun JsonObject.toLimitation(): UmLimitation? {
        val name = string("name")?.takeIf { it.isNotBlank() } ?: return null
        return UmLimitation(
            name = name,
            rxKbps = UmUnits.parseRateKbps(string("rate-limit-rx")),
            txKbps = UmUnits.parseRateKbps(string("rate-limit-tx")),
            uptimeSeconds = UmUnits.parseDurationSeconds(string("uptime-limit"))?.takeIf { it > 0 },
            transferBytes = UmUnits.parseBytes(string("transfer-limit"))?.takeIf { it > 0 },
            downloadBytes = UmUnits.parseBytes(string("download-limit"))?.takeIf { it > 0 },
            uploadBytes = UmUnits.parseBytes(string("upload-limit"))?.takeIf { it > 0 },
            burstRx = burstOf("rx"), burstTx = burstOf("tx"),
            priority = string("rate-limit-priority")?.trim()?.toIntOrNull()?.takeIf { it in UmLimitRules.PRIORITY_HIGHEST..UmLimitRules.PRIORITY_DEFAULT },
            resetInterval = UmResetInterval.fromWire(string("reset-counters-interval"))
        )
    }

    private fun JsonObject.burstOf(dir: String) = UmBurstDir(
        rateKbps = UmUnits.parseRateKbps(string("rate-limit-burst-$dir")),
        // نقرأ الاسم المفضّل للهجة أولاً، ثم التهجئة التاريخية كبديل للتوافق مع صادرات الإصدارات الأخرى.
        thresholdKbps = UmUnits.parseRateKbps(
            string("$burstThresholdPrefix-$dir")
                ?: string("rate-limit-burst-treshold-$dir")
        ),
        timeSeconds = UmUnits.parseDurationSeconds(string("rate-limit-burst-time-$dir"))?.takeIf { it > 0 } ?: 0L
    )

    protected fun JsonObject.toProfile(links: List<String>, schedules: Map<String, UmSchedule> = emptyMap()): UmProfile? {
        val name = string("name")?.takeIf { it.isNotBlank() } ?: return null
        val validityRaw = string("validity")?.trim().orEmpty()
        val validity = UmUnits.parseDurationSeconds(validityRaw)
        val sharedRaw = string("override-shared-users")?.trim().orEmpty()
        return UmProfile(
            name = name,
            nameForUsers = string("name-for-users").orEmpty(),
            validitySeconds = validity?.takeIf { it > 0 },
            validityUnlimited = validity == 0L || validityRaw.equals("unlimited", ignoreCase = true),
            sharedUsers = sharedRaw.toIntOrNull() ?: 1,
            sharedUnlimited = sharedRaw.equals("unlimited", ignoreCase = true),
            startMode = startModeOf(this),
            limitations = links,
            schedules = schedules,
            priceMinor = UmUnits.parsePriceMinor(string("price"))
        )
    }

    /** خصائص رابط Profile↔Limitation المقروءة: المعرّف والطرفان ونافذة التشغيل (from-time/till-time/weekdays). */
    private val linkProps = listOf(".id", "profile", "limitation", "from-time", "till-time", "weekdays")

    private class LinkRow(val id: String, val profile: String, val limitation: String, val schedule: UmSchedule)

    private fun JsonObject.toLinkRow(): LinkRow? {
        val lim = string("limitation")?.takeIf { it.isNotBlank() } ?: return null
        return LinkRow(string(".id").orEmpty(), string("profile").orEmpty(), lim, UmSchedule.parse(string("from-time"), string("till-time"), string("weekdays")))
    }

    private suspend fun linkRows(api: RouterApi, profile: String): List<LinkRow> =
        api.print(umProfileLimitationPath, query = mapOf("profile" to profile), props = linkProps).mapNotNull { it.toLinkRow() }

    private suspend fun allLinkRows(api: RouterApi): Map<String, List<LinkRow>> =
        api.print(umProfileLimitationPath, props = linkProps).mapNotNull { it.toLinkRow() }.groupBy { it.profile }

    /** يطبّق نافذة التشغيل على رابط قائم (قراءة المعرّف أولاً). false = لا رابط. */
    private suspend fun setLinkSchedule(api: RouterApi, profile: String, limitation: String, schedule: UmSchedule): Boolean {
        val rows = linkRows(api, profile).filter { it.limitation == limitation }
        rows.forEach { api.set(umProfileLimitationPath, it.id, UmScheduleRules.attrs(schedule)) }
        return rows.isNotEmpty()
    }

    private suspend fun linksOf(api: RouterApi, profile: String): List<String> =
        linkRows(api, profile).map { it.limitation }.distinct()

    private suspend fun readLimitation(api: RouterApi, name: String): UmLimitation? =
        api.print(umLimitationPath, query = mapOf("name" to name)).firstOrNull { it.string("name") == name }?.toLimitation()

    private suspend fun readProfile(api: RouterApi, name: String): UmProfile? =
        api.print(umProfilePath, query = mapOf("name" to name)).firstOrNull { it.string("name") == name }?.let { row ->
            val rows = linkRows(api, name)
            row.toProfile(rows.map { it.limitation }.distinct(), rows.associate { it.limitation to it.schedule })
        }

    override suspend fun listLimitations(api: RouterApi): List<UmLimitation> = api.print(umLimitationPath).mapNotNull { it.toLimitation() }

    override suspend fun listProfiles(api: RouterApi): List<UmProfile> {
        val links = allLinkRows(api)
        return api.print(umProfilePath).mapNotNull { row ->
            val rows = links[row.string("name").orEmpty()].orEmpty()
            row.toProfile(rows.map { it.limitation }.distinct(), rows.associate { it.limitation to it.schedule })
        }
    }

    override suspend fun readGraph(api: RouterApi): UmGraph {
        val limitations = listLimitations(api)
        val profiles = listProfiles(api)
        val users = userPackages(api).entries.groupBy({ it.value }, { it.key })
        return UmGraph(profiles, limitations, users)
    }

    // ───────────── الإنشاء والتعديل المستقل ─────────────

    override suspend fun createLimitation(api: RouterApi, spec: UmLimitationSpec) {
        if (readLimitation(api, spec.name) != null) throw RouterCommandRejected("failure: already have such entry (limitation ${spec.name})")
        requireValid(null, spec)
        api.add(umLimitationPath, limitationAttrs(spec) + createExtras + ("name" to spec.name))
    }

    override suspend fun updateLimitation(api: RouterApi, spec: UmLimitationSpec): Boolean {
        val id = api.idOf(umLimitationPath, "name", spec.name) ?: return false
        val owners = api.print(umProfileLimitationPath, props = linkProps)
            .mapNotNull { it.toLinkRow() }.filter { it.limitation == spec.name }
            .map { it.profile }.distinct()
        if (owners.size > 1) {
            throw RouterCommandRejected("cannot modify shared limitation '${spec.name}': linked to ${owners.size} profiles; detach or separate it first")
        }
        requireValid(readLimitation(api, spec.name), spec)
        val attrs = limitationAttrs(spec)
        if (attrs.isNotEmpty()) api.set(umLimitationPath, id, attrs)
        return true
    }

    override suspend fun createProfile(api: RouterApi, spec: UmProfileSpec) {
        if (readProfile(api, spec.name) != null) throw RouterCommandRejected("failure: already have such entry (profile ${spec.name})")
        api.add(umProfilePath, profileAttrs(spec.copy(nameForUsers = spec.nameForUsers ?: spec.name)) + createExtras + ("name" to spec.name))
    }

    override suspend fun updateProfile(api: RouterApi, spec: UmProfileSpec): Boolean {
        val id = api.idOf(umProfilePath, "name", spec.name) ?: return false
        val attrs = profileAttrs(spec)
        if (attrs.isNotEmpty()) api.set(umProfilePath, id, attrs)
        return true
    }

    // ───────────── الروابط ─────────────

    override suspend fun linkLimitation(api: RouterApi, profile: String, limitation: String): Boolean {
        if (api.idOf(umProfilePath, "name", profile) == null) throw RouterCommandRejected("no such profile: $profile")
        if (api.idOf(umLimitationPath, "name", limitation) == null) throw RouterCommandRejected("no such limitation: $limitation")
        if (limitation in linksOf(api, profile)) return false
        api.add(umProfileLimitationPath, mapOf("profile" to profile, "limitation" to limitation))
        return true
    }

    override suspend fun unlinkLimitation(api: RouterApi, profile: String, limitation: String): Boolean {
        val ids = api.print(umProfileLimitationPath, query = mapOf("profile" to profile, "limitation" to limitation), props = listOf(".id"))
            .mapNotNull { it.string(".id") }
        ids.forEach { api.remove(umProfileLimitationPath, it) }
        return ids.isNotEmpty()
    }

    override suspend fun setProfileLimitations(api: RouterApi, profile: String, names: List<String>): UmLinkChange {
        if (api.idOf(umProfilePath, "name", profile) == null) throw RouterCommandRejected("no such profile: $profile")
        val wanted = names.filter { it.isNotBlank() }.distinct()
        wanted.forEach { if (api.idOf(umLimitationPath, "name", it) == null) throw RouterCommandRejected("no such limitation: $it") }

        // Snapshot the complete link rows, not just limitation names: schedules are part of the link state.
        val before = linkRows(api, profile)
        val current = before.map { it.limitation }.distinct()
        val added = wanted.filter { it !in current }
        val removed = current.filter { it !in wanted }
        try {
            added.forEach { linkLimitation(api, profile, it) }
            removed.forEach { unlinkLimitation(api, profile, it) }
            val after = linkRows(api, profile)
            val actual = after.map { it.limitation }.distinct().toSet()
            if (actual != wanted.toSet()) {
                throw RouterCommandRejected("cannot verify profile-limitation links after update")
            }
            return UmLinkChange(added, removed)
        } catch (failure: Throwable) {
            // Best-effort transactional restoration: retain the original failure and restore both links and schedules.
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    val now = linkRows(api, profile)
                    // Remove only newly introduced limitation links; never clear unrelated/current rows.
                    now.filter { it.limitation in added && before.none { old -> old.limitation == it.limitation } }
                        .forEach { api.remove(umProfileLimitationPath, it.id) }
                    val remaining = linkRows(api, profile)
                    val expected = before.groupingBy { it.limitation to it.schedule }.eachCount()
                    val present = remaining.groupingBy { it.limitation to it.schedule }.eachCount().toMutableMap()
                    before.forEach { row ->
                        val key = row.limitation to row.schedule
                        val count = present[key] ?: 0
                        if (count < (expected[key] ?: 0)) {
                            val attrs = mapOf("profile" to profile, "limitation" to row.limitation) +
                                (if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule))
                            api.add(umProfileLimitationPath, attrs)
                            present[key] = count + 1
                        }
                    }
                    val restored = linkRows(api, profile)
                    val actualRestored = restored.groupingBy { it.limitation to it.schedule }.eachCount()
                    if (expected.any { (key, count) -> (actualRestored[key] ?: 0) < count }) {
                        throw RouterCommandRejected("profile-limitation rollback could not be verified")
                    }
                }
            } catch (rollbackFailure: Throwable) {
                if (rollbackFailure !== failure) failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    // ───────────── إعادة التسمية والحذف ─────────────

    override suspend fun renameLimitation(api: RouterApi, oldName: String, newName: String): Boolean {
        val id = api.idOf(umLimitationPath, "name", oldName) ?: return false
        if (oldName.equals(newName, ignoreCase = true)) return true
        if (api.idOf(umLimitationPath, "name", newName) != null) {
            throw RouterCommandRejected("failure: already have such entry (limitation $newName)")
        }
        // اقرأ الروابط والجدولة كاملة قبل تغيير الاسم؛ لا نفقد نوافذ التشغيل عند إعادة إنشائها.
        val before = api.print(umProfileLimitationPath, props = linkProps)
            .mapNotNull { it.toLinkRow() }.filter { it.limitation == oldName }
        api.set(umLimitationPath, id, mapOf("name" to newName))
        try {
            val current = api.print(umProfileLimitationPath, props = linkProps).mapNotNull { it.toLinkRow() }
            before.forEach { row ->
                val exists = current.any { it.profile == row.profile && it.limitation == newName && it.schedule == row.schedule }
                if (!exists) {
                    val attrs = mapOf("profile" to row.profile, "limitation" to newName) +
                        if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule)
                    api.add(umProfileLimitationPath, attrs)
                }
            }
            val verified = api.print(umProfileLimitationPath, props = linkProps).mapNotNull { it.toLinkRow() }
            val missing = before.filter { row ->
                verified.none { it.profile == row.profile && it.limitation == newName && it.schedule == row.schedule }
            }
            if (missing.isNotEmpty()) throw RouterCommandRejected("limitation rename links could not be verified")
            // لا نزيل الروابط القديمة إلا بعد التحقق من كل مرجع وجدول جديد.
            verified.filter { it.limitation == oldName }.forEach { api.remove(umProfileLimitationPath, it.id) }
            return true
        } catch (error: Exception) {
            // تراجع أفضل جهد: أعد الاسم الأصلي، واستعد كل رابط/جدول، ثم أزل أي رابط جزئي بالاسم الجديد.
            runCatching {
                val newId = api.idOf(umLimitationPath, "name", newName)
                if (newId != null) api.set(umLimitationPath, newId, mapOf("name" to oldName))
                val current = api.print(umProfileLimitationPath, props = linkProps).mapNotNull { it.toLinkRow() }
                before.forEach { row ->
                    if (current.none { it.profile == row.profile && it.limitation == oldName && it.schedule == row.schedule }) {
                        val attrs = mapOf("profile" to row.profile, "limitation" to oldName) +
                            if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule)
                        api.add(umProfileLimitationPath, attrs)
                    }
                }
                api.print(umProfileLimitationPath, props = linkProps).mapNotNull { it.toLinkRow() }
                    .filter { it.limitation == newName }.forEach { api.remove(umProfileLimitationPath, it.id) }
            }
            throw error
        }
    }

    override suspend fun removeLimitation(api: RouterApi, name: String): Boolean {
        val id = api.idOf(umLimitationPath, "name", name) ?: return false
        val references = api.print(umProfileLimitationPath, props = linkProps)
            .mapNotNull { it.toLinkRow() }.filter { it.limitation == name }
        if (references.isNotEmpty()) {
            throw RouterCommandRejected("cannot delete limitation '$name': referenced by ${references.map { it.profile }.distinct().size} profile(s)")
        }
        return api.remove(umLimitationPath, id)
    }

    override suspend fun renameProfile(api: RouterApi, oldName: String, newName: String, syncNameForUsers: Boolean): Boolean {
        val id = api.idOf(umProfilePath, "name", oldName) ?: return false
        if (oldName.equals(newName, ignoreCase = true)) {
            if (syncNameForUsers) api.set(umProfilePath, id, mapOf("name-for-users" to newName))
            return true
        }
        if (api.idOf(umProfilePath, "name", newName) != null) {
            throw RouterCommandRejected("failure: already have such entry (profile $newName)")
        }
        val before = linkRows(api, oldName)
        api.set(umProfilePath, id, buildMap { put("name", newName); if (syncNameForUsers) put("name-for-users", newName) })
        try {
            val current = linkRows(api, newName)
            before.forEach { row ->
                if (current.none { it.limitation == row.limitation && it.schedule == row.schedule }) {
                    val attrs = mapOf("profile" to newName, "limitation" to row.limitation) +
                        (if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule))
                    api.add(umProfileLimitationPath, attrs)
                }
            }
            val verified = linkRows(api, newName)
            if (before.any { row -> verified.none { it.limitation == row.limitation && it.schedule == row.schedule } }) {
                throw RouterCommandRejected("cannot verify profile links after rename")
            }
            // Remove stale old-name links only after the replacement set is verified.
            linkRows(api, oldName).forEach { api.remove(umProfileLimitationPath, it.id) }
            if (linkRows(api, oldName).isNotEmpty()) throw RouterCommandRejected("old profile links remain after rename")
            return true
        } catch (failure: Throwable) {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    val currentNew = linkRows(api, newName)
                    currentNew.forEach { api.remove(umProfileLimitationPath, it.id) }
                    val currentOld = linkRows(api, oldName)
                    before.forEach { row ->
                        if (currentOld.none { it.limitation == row.limitation && it.schedule == row.schedule }) {
                            val attrs = mapOf("profile" to oldName, "limitation" to row.limitation) +
                                (if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule))
                            api.add(umProfileLimitationPath, attrs)
                        }
                    }
                    val renamedId = api.idOf(umProfilePath, "name", newName)
                    if (renamedId != null) {
                        val attrs = buildMap { put("name", oldName); if (syncNameForUsers) put("name-for-users", oldName) }
                        api.set(umProfilePath, renamedId, attrs)
                    }
                    val restored = linkRows(api, oldName)
                    if (before.any { row -> restored.none { it.limitation == row.limitation && it.schedule == row.schedule } }) {
                        throw RouterCommandRejected("profile rename rollback could not be verified")
                    }
                }
            } catch (rollbackFailure: Throwable) {
                if (rollbackFailure !== failure) failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    override suspend fun removeProfile(api: RouterApi, name: String): Boolean {
        val id = api.idOf(umProfilePath, "name", name) ?: return false
        val assignedUsers = usersOnPackage(api, name)
        if (assignedUsers.isNotEmpty()) {
            throw RouterCommandRejected("cannot delete profile '$name': assigned to ${assignedUsers.size} user(s)")
        }
        val before = linkRows(api, name)
        try {
            before.forEach { row ->
                if (!api.remove(umProfileLimitationPath, row.id)) {
                    throw RouterCommandRejected("cannot remove profile-limitation link '${row.limitation}' from '$name'")
                }
            }
            if (linkRows(api, name).isNotEmpty()) {
                throw RouterCommandRejected("profile-limitation links remain for '$name'")
            }
            val removed = api.remove(umProfilePath, id)
            if (!removed && api.idOf(umProfilePath, "name", name) != null) {
                throw RouterCommandRejected("cannot remove profile '$name'")
            }
            return removed
        } catch (failure: Throwable) {
            // If the Profile still exists, restore its exact link/schedule snapshot before returning the failure.
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (api.idOf(umProfilePath, "name", name) != null) {
                        val current = linkRows(api, name)
                        before.forEach { row ->
                            if (current.none { it.limitation == row.limitation && it.schedule == row.schedule }) {
                                val attrs = mapOf("profile" to name, "limitation" to row.limitation) +
                                    (if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule))
                                api.add(umProfileLimitationPath, attrs)
                            }
                        }
                        val restored = linkRows(api, name)
                        if (before.any { row -> restored.none { it.limitation == row.limitation && it.schedule == row.schedule } }) {
                            throw RouterCommandRejected("profile link rollback could not be verified")
                        }
                    }
                }
            } catch (rollbackFailure: Throwable) {
                if (rollbackFailure !== failure) failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    // ───────────── الباقة (Profile + Limitations) مع التراجع عند الفشل الجزئي ─────────────

    override suspend fun deletePackage(api: RouterApi, name: String): Boolean {
        // الحارس داخل طبقة التنفيذ نفسها: لا نحذف Profile ما زال مستخدمون مسندين إليه،
        // حتى لو استُدعيت العملية من مسار آخر غير شاشة إدارة الباقات.
        val assignedUsers = usersOnPackage(api, name)
        if (assignedUsers.isNotEmpty()) {
            throw RouterCommandRejected("cannot delete package '${name}': assigned to " + assignedUsers.size + " user(s)")
        }
        val removedProfile = removeProfile(api, name)
        // Limitation المشتق فقط، وفقط إن لم يعد مربوطاً بأي Profile آخر؛ المشترك والخارجي لا يُحذفان أبداً
        val derived = limitationName(name)
        if (api.print(umProfileLimitationPath, query = mapOf("limitation" to derived), props = listOf(".id")).isEmpty()) removeLimitation(api, derived)
        return removedProfile
    }

    protected open suspend fun migratePackageAssignments(api: RouterApi, oldName: String, newName: String) = Unit

    override suspend fun renamePackage(api: RouterApi, oldName: String, newName: String): Boolean {
        val profId = api.idOf(umProfilePath, "name", oldName) ?: return false
        if (oldName.equals(newName, ignoreCase = true)) return true
        if (api.idOf(umProfilePath, "name", newName) != null) {
            throw RouterCommandRejected("failure: already have such entry (profile $newName)")
        }

        val oldDerived = limitationName(oldName)
        val newDerived = limitationName(newName)
        val beforeLinks = linkRows(api, oldName)
        val derivedId = api.idOf(umLimitationPath, "name", oldDerived)
        val derivedOwners = if (derivedId == null) emptyList() else api.print(
            umProfileLimitationPath,
            query = mapOf("limitation" to oldDerived),
            props = listOf("profile")
        ).mapNotNull { it.string("profile") }.distinct()
        val derivedIsPrivate = derivedId != null && derivedOwners.all { it == oldName || it == newName }
        val renameDerived = derivedIsPrivate && api.idOf(umLimitationPath, "name", newDerived) == null

        api.set(umProfilePath, profId, mapOf("name" to newName, "name-for-users" to newName))
        try {
            migratePackageAssignments(api, oldName, newName)
            if (renameDerived) api.set(umLimitationPath, derivedId!!, mapOf("name" to newDerived))

            // قد لا يحدّث RouterOS طرفي الرابط تلقائياً عند إعادة تسمية Profile أو Limitation؛
            // نبني الروابط المطلوبة بالاسمين الجديدين ونحافظ على نافذة كل رابط.
            val expected = beforeLinks.map { row ->
                (if (renameDerived && row.limitation == oldDerived) newDerived else row.limitation) to row.schedule
            }
            val currentNew = linkRows(api, newName)
            expected.forEach { (limitation, schedule) ->
                val matching = currentNew.firstOrNull { it.limitation == limitation && it.schedule == schedule }
                if (matching == null) {
                    val attrs = mapOf("profile" to newName, "limitation" to limitation) +
                        (if (schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(schedule))
                    api.add(umProfileLimitationPath, attrs)
                }
            }

            val verified = linkRows(api, newName)
            val missing = expected.filter { (limitation, schedule) ->
                verified.none { it.limitation == limitation && it.schedule == schedule }
            }
            if (missing.isNotEmpty()) {
                throw RouterCommandRejected("cannot verify all profile-limitation links after package rename")
            }

            // لا نحذف روابط الاسم القديم إلا بعد ثبوت اكتمال الروابط الجديدة.
            val stale = api.print(umProfileLimitationPath, query = mapOf("profile" to oldName), props = listOf(".id"))
                .mapNotNull { it.string(".id") }
            stale.forEach { api.remove(umProfileLimitationPath, it) }
            val remainingOld = api.print(umProfileLimitationPath, query = mapOf("profile" to oldName), props = listOf(".id"))
            if (remainingOld.isNotEmpty()) {
                throw RouterCommandRejected("old profile-limitation links remain after package rename")
            }
        } catch (e: Throwable) {
            // استعادة أفضل جهد: نعكس إسنادات المستخدمين أولاً ثم نعيد الروابط والأسماء.
            try { migratePackageAssignments(api, newName, oldName) } catch (_: Exception) { }
            try {
                api.print(umProfileLimitationPath, query = mapOf("profile" to newName), props = listOf(".id"))
                    .mapNotNull { it.string(".id") }.forEach { api.remove(umProfileLimitationPath, it) }
                beforeLinks.forEach { row ->
                    val attrs = mapOf("profile" to oldName, "limitation" to row.limitation) +
                        (if (row.schedule.isAlwaysOn) emptyMap() else UmScheduleRules.attrs(row.schedule))
                    api.add(umProfileLimitationPath, attrs)
                }
                if (renameDerived) api.set(umLimitationPath, requireId(api.idOf(umLimitationPath, "name", newDerived), "renamed limitation"), mapOf("name" to oldDerived))
                api.set(umProfilePath, profId, mapOf("name" to oldName, "name-for-users" to oldName))
            } catch (_: Exception) { }
            throw e
        }
        return true
    }

    /** خطوة تراجع: وصف يُسجَّل + تنفيذ. تُنفَّذ بترتيب عكسي. */
    private class Undo(val type: UmComponentType?, val target: String, val run: suspend () -> Unit)

    override suspend fun upsertPackage(api: RouterApi, spec: UmPackageSpec, log: UmOpLog) {
        if (spec.profileMode == UmComponentMode.REFERENCE) {
            if (api.idOf(umProfilePath, "name", spec.name) == null) {
                log.add(UmStepAction.FAILED, UmComponentType.PROFILE, spec.name, "missing")
                throw RouterCommandRejected("no such profile: ${spec.name}")
            }
            log.add(UmStepAction.REUSED, UmComponentType.PROFILE, spec.name, "reference, nothing written")
            return
        }
        spec.schedule?.takeIf { spec.willWrite(UmWrite.SCHEDULE) }?.let { sch ->
            val bad = UmScheduleRules.validate(sch)
            if (bad.isNotEmpty()) {
                log.add(UmStepAction.FAILED, null, spec.name, "schedule invalid")
                throw RouterApiException(ApiError(ERR_LIMIT_INVALID, bad.joinToString(",") { "${it.code}:${it.field}" }))
            }
        }
        val undo = ArrayDeque<Undo>()
        try {
            val wanted = resolveWanted(api, spec)
            val primary = wanted.first()
            if (spec.limitationMode == UmComponentMode.MANAGE) {
                writeLimitation(api, spec.toLimitationSpec(primary), spec.name, log, undo)
                wanted.drop(1).forEach { requireLimitation(api, it, log) }
            } else {
                wanted.forEach { requireLimitation(api, it, log) }
            }
            writeProfile(api, spec.toProfileSpec(), log, undo)
            linkAll(api, spec, wanted, log, undo)
        } catch (e: Throwable) {
            log.add(UmStepAction.FAILED, null, spec.name, e.message.orEmpty().take(120))
            withContext(NonCancellable) { rollback(undo, log) }
            throw e
        }
    }

    /**
     * Limitations المطلوبة للباقة. حين لا يحدد المستدعي أسماء صريحة (تعديل من التطبيق) والباقة مربوطة فعلاً بـ Limitation
     * باسم آخر غير المشتق mgtik-<name>، يُعدَّل الـ Limitation الأساسي القائم نفسه (نفس اختيار [listPackages])
     * بدل إنشاء mgtik-<name> جديد وربطه بجانب القديم.
     */
    private suspend fun resolveWanted(api: RouterApi, spec: UmPackageSpec): List<String> {
        val explicit = spec.limitationNames.isNotEmpty() || !spec.limitationName.isNullOrBlank()
        if (explicit || spec.limitationMode != UmComponentMode.MANAGE) return spec.effectiveLimitations()
        val linked = linksOf(api, spec.name)
        return if (linked.isEmpty() || limitationName(spec.name) in linked) spec.effectiveLimitations() else listOf(linked.first())
    }

    private suspend fun requireLimitation(api: RouterApi, name: String, log: UmOpLog) {
        if (api.idOf(umLimitationPath, "name", name) == null) {
            log.add(UmStepAction.FAILED, UmComponentType.LIMITATION, name, "missing")
            throw RouterCommandRejected("no such limitation: $name")
        }
        log.add(UmStepAction.REUSED, UmComponentType.LIMITATION, name, "reference, nothing written")
    }

    private suspend fun writeLimitation(api: RouterApi, spec: UmLimitationSpec, ownerProfile: String, log: UmOpLog, undo: ArrayDeque<Undo>) {
        val before = readLimitation(api, spec.name)
        if (before != null) {
            val otherOwners = api.print(umProfileLimitationPath, props = linkProps)
                .mapNotNull { it.toLinkRow() }
                .filter { it.limitation == spec.name && it.profile != ownerProfile }
                .map { it.profile }.distinct()
            if (otherOwners.isNotEmpty()) {
                throw RouterCommandRejected("cannot modify shared limitation '${spec.name}': also linked to ${otherOwners.size} other profile(s)")
            }
        }
        requireValid(before, spec)
        if (before == null) {
            api.add(umLimitationPath, limitationAttrs(spec) + createExtras + ("name" to spec.name))
            log.add(UmStepAction.CREATED, UmComponentType.LIMITATION, spec.name)
            // يُحذف عند التراجع فقط إن لم يربطه Profile آخر في الأثناء (لا يُحذف مشترك)
            undo.addFirst(Undo(UmComponentType.LIMITATION, spec.name) {
                if (api.print(umProfileLimitationPath, query = mapOf("limitation" to spec.name), props = listOf("profile"))
                        .all { it.string("profile").isNullOrBlank() || it.string("profile") == ownerProfile }
                ) removeLimitation(api, spec.name)
            })
            return
        }
        val attrs = limitationAttrs(spec)
        if (attrs.isEmpty()) { log.add(UmStepAction.REUSED, UmComponentType.LIMITATION, spec.name, "no field to write"); return }
        api.set(umLimitationPath, api.idOf(umLimitationPath, "name", spec.name)!!, attrs)
        log.add(UmStepAction.UPDATED, UmComponentType.LIMITATION, spec.name, attrs.keys.joinToString(","))
        undo.addFirst(Undo(UmComponentType.LIMITATION, spec.name) { restoreLimitationValues(api, before, attrs.keys) })
    }

    /**
     * [touched] = مفاتيح الخصائص التي غيّرتها العملية: ما لم يكن له قيمة سابقة مقروءة يُعاد لافتراض RouterOS
     * (priority=8، reset=disabled) كي يتراجع التعديل فعلاً بدل ترك القيمة الجديدة.
     */
    private suspend fun restoreLimitationValues(api: RouterApi, l: UmLimitation, touched: Set<String> = emptySet()) {
        val id = api.idOf(umLimitationPath, "name", l.name) ?: return
        api.set(umLimitationPath, id, mapOf(
            "rate-limit-rx" to UmUnits.formatRate(l.rxKbps), "rate-limit-tx" to UmUnits.formatRate(l.txKbps),
            "uptime-limit" to "${l.uptimeSeconds ?: 0L}s", "transfer-limit" to (l.transferBytes ?: 0L).toString(),
            "download-limit" to (l.downloadBytes ?: 0L).toString(), "upload-limit" to (l.uploadBytes ?: 0L).toString()
        ) + buildMap<String, Any?> {
            putBurst("rx", l.burstRx); putBurst("tx", l.burstTx)
            (l.priority ?: UmLimitRules.PRIORITY_DEFAULT.takeIf { "rate-limit-priority" in touched })?.let { put("rate-limit-priority", it.toString()) }
            if (supportsResetInterval) {
                (l.resetInterval ?: UmResetInterval.DISABLED.takeIf { "reset-counters-interval" in touched })?.let { put("reset-counters-interval", it.wire) }
            }
        })
    }

    private suspend fun restoreProfileValues(api: RouterApi, p: UmProfile) {
        val id = api.idOf(umProfilePath, "name", p.name) ?: return
        api.set(umProfilePath, id, buildMap {
            if (p.nameForUsers.isNotBlank()) put("name-for-users", p.nameForUsers)
            when {
                p.validityUnlimited -> put("validity", "0s")
                p.validitySeconds != null -> put("validity", "${p.validitySeconds}s")
            }
            put("override-shared-users", if (p.sharedUnlimited) "unlimited" else p.sharedUsers.toString())
            p.startMode?.let { put(startAttr, startValue(it)) }
            p.priceMinor?.let { put("price", UmUnits.formatPrice(it)) }
        })
    }

    private suspend fun writeProfile(api: RouterApi, spec: UmProfileSpec, log: UmOpLog, undo: ArrayDeque<Undo>) {
        val before = readProfile(api, spec.name)
        if (before == null) {
            api.add(umProfilePath, profileAttrs(spec) + createExtras + ("name" to spec.name))
            log.add(UmStepAction.CREATED, UmComponentType.PROFILE, spec.name)
            undo.addFirst(Undo(UmComponentType.PROFILE, spec.name) { removeProfile(api, spec.name) })
            return
        }
        val attrs = profileAttrs(spec)
        if (attrs.isEmpty()) { log.add(UmStepAction.REUSED, UmComponentType.PROFILE, spec.name, "no field to write"); return }
        api.set(umProfilePath, api.idOf(umProfilePath, "name", spec.name)!!, attrs)
        log.add(UmStepAction.UPDATED, UmComponentType.PROFILE, spec.name, attrs.keys.joinToString(","))
        undo.addFirst(Undo(UmComponentType.PROFILE, spec.name) { restoreProfileValues(api, before) })
    }

    private suspend fun linkAll(api: RouterApi, spec: UmPackageSpec, wanted: List<String>, log: UmOpLog, undo: ArrayDeque<Undo>) {
        // Keep full rows: a link's schedule is independent state and must survive rollback.
        val rows = linkRows(api, spec.name)
        val current = rows.map { it.limitation }.distinct()
        val schedule = spec.schedule?.takeIf { spec.willWrite(UmWrite.SCHEDULE) }

        wanted.filter { it !in current }.forEach { lim ->
            val extra = schedule?.takeIf { !it.isAlwaysOn }?.let { UmScheduleRules.attrs(it) }.orEmpty()
            api.add(umProfileLimitationPath, mapOf("profile" to spec.name, "limitation" to lim) + extra)
            log.add(UmStepAction.LINKED, UmComponentType.LIMITATION, lim, "-> ${spec.name}")
            undo.addFirst(Undo(UmComponentType.LIMITATION, lim) { unlinkLimitation(api, spec.name, lim) })
        }

        if (schedule != null) {
            rows.filter { it.limitation in wanted && it.schedule != schedule }.forEach { row ->
                api.set(umProfileLimitationPath, row.id, UmScheduleRules.attrs(schedule))
                log.add(UmStepAction.UPDATED, UmComponentType.LIMITATION, row.limitation, "schedule")
                undo.addFirst(Undo(UmComponentType.LIMITATION, row.limitation) {
                    setLinkSchedule(api, spec.name, row.limitation, row.schedule)
                })
            }
        }

        // An explicit limitation list is authoritative; preserve each removed link's exact schedule for rollback.
        if (spec.limitationNames.isNotEmpty()) {
            rows.filter { it.limitation !in wanted }.forEach { row ->
                unlinkLimitation(api, spec.name, row.limitation)
                log.add(UmStepAction.UNLINKED, UmComponentType.LIMITATION, row.limitation, "<- ${spec.name}")
                undo.addFirst(Undo(UmComponentType.LIMITATION, row.limitation) {
                    linkLimitation(api, spec.name, row.limitation)
                    setLinkSchedule(api, spec.name, row.limitation, row.schedule)
                })
            }
        }

        val after = linkRows(api, spec.name)
        val actual = after.map { it.limitation }.toSet()
        val expected = if (spec.limitationNames.isNotEmpty()) wanted.toSet() else (current + wanted).toSet()
        if (actual != expected) throw RouterCommandRejected("cannot verify package limitation links for '${spec.name}'")
        if (schedule != null && after.any { it.limitation in wanted && it.schedule != schedule }) {
            throw RouterCommandRejected("cannot verify package limitation schedules for '${spec.name}'")
        }
    }

    private suspend fun rollback(undo: ArrayDeque<Undo>, log: UmOpLog) {
        for (u in undo) {
            try {
                u.run()
                log.add(UmStepAction.ROLLED_BACK, u.type, u.target)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.add(UmStepAction.ROLLBACK_FAILED, u.type, u.target, e.message.orEmpty().take(120))
            }
        }
    }

    override suspend fun setProfilePrice(api: RouterApi, name: String, priceMinor: Long): UmProfile? {
        val id = api.idOf(umProfilePath, "name", name) ?: return null
        api.set(umProfilePath, id, mapOf("price" to UmUnits.formatPrice(priceMinor)))
        return readProfile(api, name)
    }

    override suspend fun verifyPackage(api: RouterApi, spec: UmPackageSpec): UmVerification {
        val profile = readProfile(api, spec.name)
        // نفس الـ Limitation الذي كتبه upsertPackage (القائم المربوط لا المشتق): يُثبَّت اسمه كي يقارن المدقّق به
        val primary = resolveWanted(api, spec).first()
        val resolved = if (spec.limitationNames.isEmpty() && spec.limitationName.isNullOrBlank() && primary != spec.effectiveLimitations().first())
            spec.copy(limitationName = primary) else spec
        val limits = resolved.effectiveLimitations().mapNotNull { n -> readLimitation(api, n)?.let { n to it } }.toMap()
        return UmVerifier.verify(resolved, profile, limits)
    }

    // ───────────── الاستعادة من لقطة ─────────────

    override suspend fun restoreSnapshot(api: RouterApi, snapshot: UmSnapshot): List<String> {
        val problems = mutableListOf<String>()
        snapshot.limitation?.let { l ->
            if (api.idOf(umLimitationPath, "name", l.name) == null) {
                api.add(umLimitationPath, mapOf("name" to l.name) + createExtras)
            }
            restoreLimitationValues(api, l)
        }
        snapshot.profile?.let { p ->
            if (api.idOf(umProfilePath, "name", p.name) == null) api.add(umProfilePath, mapOf("name" to p.name) + createExtras)
            restoreProfileValues(api, p)
            val existing = p.limitations.filter { api.idOf(umLimitationPath, "name", it) != null }
            (p.limitations - existing.toSet()).forEach { problems += "limitation missing: $it" }
            setProfileLimitations(api, p.name, existing)
            // نافذة كل رابط كما كانت (الرابط الجديد يُنشأ بالافتراضي؛ يُكتب الجدول صراحةً فقط إن كان مقيِّداً)
            existing.forEach { lim -> p.schedules[lim]?.let { setLinkSchedule(api, p.name, lim, it) } }
        }
        return problems
    }

    // خصائص تختلف بين الجيلين
    /** اسم خاصية بداية الصلاحية: v6 starts-at، v7 starts-when. */
    protected abstract val startAttr: String
    protected abstract fun startValue(mode: UmStartMode): String
    protected abstract fun startModeOf(row: JsonObject): UmStartMode?
    /** خصائص إضافية عند إنشاء Profile/Limitation (v6: owner = العميل). */
    protected open val createExtras: Map<String, Any?> get() = emptyMap()

    // مسارات تختلف بين الجيلين (تعرّفها كل لهجة)
    protected abstract val umUserPath: String
    protected abstract val umProfilePath: String
    protected abstract val umLimitationPath: String
    protected abstract val umProfileLimitationPath: String
    protected abstract val umNasPath: String
    protected abstract val umDatabasePath: String
    protected abstract val umSessionPath: String

    override fun auditPaths(): List<String> = listOf(umUserPath, umSessionPath, logPath)

    /** مطابقة تامة لمسارات اللهجة (لا لاحقة نصية): أي مسار آخر، ومنه `database/load`، يُبطل كل شيء. */
    override fun writeTags(path: String): Set<ReadTag>? = when (path.trim().trimEnd('/')) {
        umUserPath -> setOf(ReadTag.USERS, ReadTag.SESSIONS)
        umSessionPath -> setOf(ReadTag.SESSIONS, ReadTag.USERS)
        umProfilePath, umLimitationPath, umProfileLimitationPath -> setOf(ReadTag.PROFILES)
        umNasPath -> emptySet()
        else -> null
    }

    /** أسماء حقول الجلسة حسب الجيل (مسمّاة هنا في مكان واحد؛ v6 غير مثبَّتة على راوتر حقيقي بعد). */
    protected abstract val sessionAddressKeys: List<String>
    protected abstract val sessionStartKeys: List<String>
    protected abstract val sessionEndKeys: List<String>
    /** حقول وقت آخر تحديث للجلسة حين لا يوجد last-accounting-packet (v6: till-time). */
    protected open val sessionLastUpdateKeys: List<String> = emptyList()

    protected fun JsonObject.firstOf(keys: List<String>): String? =
        keys.firstNotNullOfOrNull { k -> string(k)?.takeIf { it.isNotBlank() } }

    /** صف جلسة خام ← [UmSession] (دون حساب المدة من الساعة). نقي ويُختبر مباشرة. */
    internal fun parseSession(row: JsonObject): UmSession = UmSession(
        id = row.string(".id").orEmpty(),
        username = row.string("user").orEmpty(),
        active = row.isTrue("active"),
        status = row.string("status").orEmpty(),
        address = row.firstOf(sessionAddressKeys).orEmpty(),
        macAddress = row.string("calling-station-id").orEmpty(),
        startedRaw = row.firstOf(sessionStartKeys),
        uptimeSeconds = UmUnits.parseDurationSeconds(row.string("uptime")),
        uploadBytes = UmUnits.parseBytes(row.string("upload")) ?: 0L,
        downloadBytes = UmUnits.parseBytes(row.string("download")) ?: 0L,
        acctSessionId = row.string("acct-session-id").orEmpty(),
        nasAddress = row.string("nas-ip-address").orEmpty(),
        terminateCause = row.string("terminate-cause").orEmpty(),
        // جلسة حيّة لا نهاية لها: في v6 يحمل till-time وقت آخر تحديث Interim (يساوي last-seen) وليس نهاية الجلسة
        endedRaw = if (row.isTrue("active") && !UmSessionStatus.endsSession(row.string("status").orEmpty())) null else row.firstOf(sessionEndKeys),
        lastAccountingRaw = row.string("last-accounting-packet")?.takeIf { it.isNotBlank() } ?: row.firstOf(sessionLastUpdateKeys)
    )

    private val sessionProps get() = listOf(".id", "user", "active", "status", "uptime", "upload", "download", "calling-station-id",
        "acct-session-id", "nas-ip-address", "terminate-cause", "last-accounting-packet") +
        sessionAddressKeys + sessionStartKeys + sessionEndKeys

    private val liveGate = LiveFilterGate()

    /**
     * صفوف الجلسات للحيّة فقط بأقل نقل: حقول الحيّة وحدها (الحيّة = active + status)، وبتصفية على الراوتر متى ثبتت سلامتها
     * ([LiveFilterGate]). أي خطأ أو عدم تطابق يرجع للقراءة الكاملة؛ لا تُعاد جلسة ناقصة بصمت.
     */
    private suspend fun readLiveRows(api: RouterApi, username: String? = null): List<UmSession> {
        // [username] = قراءة مرشَّحة بالمستخدم على الراوتر (استعلام `user` المثبَّت أصلاً في سجل الجلسات)؛ null = كل المستخدمين
        val scope: Map<String, String> = username?.takeIf { it.isNotBlank() }?.let { mapOf("user" to it) } ?: emptyMap()
        suspend fun full() = api.print(umSessionPath, query = scope, props = liveSessionProps).map(::parseSession)
        suspend fun filtered() = api.print(umSessionPath, query = scope + ("active" to "true"), props = liveSessionProps).map(::parseSession)
        suspend fun states() = api.print(umSessionPath, query = scope, props = listOf(".id", "user", "active", "status")).map(::parseSession)
        fun liveIds(rows: List<UmSession>) = rows.filter { it.isLive && it.username.isNotBlank() }.mapTo(HashSet()) { it.id }
        return when (liveGate.mode) {
            LiveFilterGate.Mode.OFF -> full()
            LiveFilterGate.Mode.TRUSTED -> try {
                filtered()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                liveGate.failed(); full()
            }
            LiveFilterGate.Mode.VERIFY -> {
                if (scope.isNotEmpty()) {
                    // مستخدم واحد: الحقيقة أولاً بقراءة خفيفة مرشَّحة بالمستخدم (4 حقول). لا جلسة حيّة له = انتهى الأمر بطلب واحد صغير
                    // ولا حاجة لقراءة الحقول الكاملة؛ وإلا تُقرأ المصفّاة وتُحكَّم بها البوابة (تُثبَّت مرة فيعمل الباقي بطلب واحد).
                    val truth = liveIds(states())
                    if (truth.isEmpty()) return emptyList()
                    val rows = try {
                        filtered()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        liveGate.failed(); return full()
                    }
                    if (liveGate.judge(truth, liveIds(rows))) rows else full()
                } else {
                    val rows = try {
                        filtered()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        liveGate.failed(); return full()
                    }
                    // الحقيقة: قراءة خفيفة كاملة (4 حقول، المستعملة أصلاً في فحص الجلسات)؛ التصفية لا تُعتمد قبل مطابقتها
                    val truth = liveIds(readSessionStates(api))
                    if (liveGate.judge(truth, liveIds(rows))) rows else full()
                }
            }
        }
    }

    private val liveSessionProps get() = listOf(".id", "user", "active", "status", "uptime", "upload", "download", "calling-station-id",
        "acct-session-id", "nas-ip-address") + sessionAddressKeys + sessionStartKeys

    override suspend fun sessionHistory(api: RouterApi, username: String, limit: Int): List<UmSession> {
        // الاستعلام بالمستخدم على الراوتر (مطابقة حرفية مع اسم الحساب)، والتصفية/الترتيب/الحد على الجهاز
        val rows = api.print(umSessionPath, query = mapOf("user" to username), props = sessionProps)
            .map(::parseSession).filter { it.username.equals(username, ignoreCase = true) }
        return UmSessionHistory.dedupe(rows).take(limit.coerceAtLeast(1))
    }

    override suspend fun probeSessions(api: RouterApi, username: String): UmSessionProbeRaw {
        val raw = api.print(umSessionPath, query = mapOf("user" to username), props = sessionProps)
        val parsed = raw.map { it to parseSession(it) }.filter { it.second.username.equals(username, ignoreCase = true) }
        val stats = userRowStats(api, username)
        val startKey = sessionStartKeys.firstOrNull { k -> parsed.any { !it.first.string(k).isNullOrBlank() } }
        val dated = if (startKey == null) emptyList() else parsed.mapNotNull { (row, s) ->
            UmUnits.parseRouterDateTime(row.string(startKey))?.let { epoch -> Triple(row.string(startKey).orEmpty(), s, epoch) }
        }
        // المحور = الجلسة الوسطى زمنياً: يترك جلسات قبله وبعده فيكون الفحص مميِّزاً (لا يطابق «الكل» ولا «لا شيء»)
        val pivot = dated.sortedBy { it.third }.let { it.getOrNull(it.size / 2) }
        val expected = if (pivot == null) 0 else dated.count { it.third > pivot.third }
        var rawCount: Int? = null
        var formattedCount: Int? = null
        if (startKey != null && pivot != null) {
            suspend fun count(value: String): Int? = try {
                api.print(umSessionPath, query = mapOf("user" to username, ">$startKey" to value), props = listOf(".id")).size
            } catch (e: RouterCommandRejected) { null }
            rawCount = count(pivot.first)
            formattedCount = count(UmUnits.formatRouterDateTime(pivot.third))
        }
        return UmSessionProbeRaw(parsed.map { it.second }, stats, startKey, pivot?.first, pivot?.third, rawCount, formattedCount, expected)
    }

    override suspend fun sessionsSince(api: RouterApi, username: String, startKey: String, sinceRouterSeconds: Long): List<UmSession> {
        val rows = api.print(
            umSessionPath,
            query = mapOf("user" to username, ">$startKey" to UmUnits.formatRouterDateTime(sinceRouterSeconds)),
            props = sessionProps
        ).map(::parseSession).filter { it.username.equals(username, ignoreCase = true) }
        return UmSessionHistory.dedupe(rows)
    }

    override suspend fun liveSessions(api: RouterApi): List<UmSession> {
        // الفلترة على الجهاز لا في استعلام الراوتر: صيغة استعلام الأعلام لم تُثبَّت على راوتر حقيقي، وخطؤها يُخفي جلسات حية بصمت
        val raw = readLiveRows(api)
        if (raw.none { it.isLive && it.username.isNotBlank() }) return emptyList()
        // UserMan لا يحدّث uptime إلا مع حزم المحاسبة المرحلية؛ الفرق بين وقتين من ساعة الراوتر نفسها أدق ولا يتأثر بالمنطقة الزمنية
        return LiveSessionDerivation.fromRaw(raw, routerClockSeconds(api), System.currentTimeMillis())
    }

    override suspend fun liveSessionsOf(api: RouterApi, username: String): List<UmSession> {
        // تُرشَّح محلياً أيضاً بمطابقة الاسم دون حساسية للأحرف: استعلام الراوتر حرفي، وهذا يحفظ دلالة القراءة الكاملة
        val raw = readLiveRows(api, username).filter { it.username.equals(username, ignoreCase = true) }
        if (raw.none { it.isLive && it.username.isNotBlank() }) return emptyList()
        return LiveSessionDerivation.fromRaw(raw, routerClockSeconds(api), System.currentTimeMillis())
    }

    /** المستخدمون وفتراتهم الجارية. الافتراضي (v6): الباقة الجارية = actual-profile، وغيابها = لا باقة جارية الآن. */
    protected open suspend fun readUsersAndPeriods(api: RouterApi): Pair<List<UmUser>, Map<String, UmPeriodInfo>> {
        val users = listUsers(api)
        return users to users.associate { u ->
            u.name.lowercase() to UmPeriodInfo(if (u.packageName != null) UmPeriod.RUNNING else UmPeriod.NONE, u.packageName)
        }
    }

    override suspend fun readSessionsForCleanup(api: RouterApi): UmSessionsRead =
        UmSessionsRead(api.print(umSessionPath, props = sessionProps).map(::parseSession), routerClockSeconds(api))

    override suspend fun readSessionStates(api: RouterApi): List<UmSession> =
        api.print(umSessionPath, props = listOf(".id", "user", "active", "status")).map(::parseSession)

    override suspend fun removeSession(api: RouterApi, id: String): Boolean = api.remove(umSessionPath, id)

    override suspend fun usageOverview(api: RouterApi): UmUsageOverview = usersOverview(api).withSessions(sessionsOverview(api))

    override suspend fun usersOverview(api: RouterApi): UmUsersOverview {
        val (users, periods) = readUsersAndPeriods(api)
        val packages = listPackages(api).associateBy { it.name }
        return UmUsersOverview(users, packages, periods, routerClockSeconds(api))
    }

    /** حقول التصنيف فقط: الهوية (id/acct-session-id/calling-station-id لإزالة التكرار) والحالة والاستهلاك والأوقات. */
    private val overviewSessionProps get() = listOf(".id", "user", "active", "status", "uptime", "upload", "download",
        "calling-station-id", "acct-session-id", "last-accounting-packet") + sessionStartKeys + sessionEndKeys

    override suspend fun sessionsOverview(api: RouterApi): List<UmSession> =
        api.print(umSessionPath, props = overviewSessionProps).map(::parseSession)

    /** المسار وعوامل التصفية لقراءة السجل (تحدّدها كل لهجة). */
    protected abstract val logPath: String
    protected abstract val logSystemTopics: Boolean

    private fun logRows(raw: List<JsonObject>): List<Map<String, String>> =
        raw.map { row -> row.mapValues { (_, v) -> if (v is kotlinx.serialization.json.JsonNull) "" else (v as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() } }

    /** اسم حقل المستخدم في سجل UM على هذا الراوتر بعد اكتشافه (user/username/user-name). يُحفظ لعمر اللهجة. */
    @Volatile private var userLogKey: String? = null
    /** جرى اكتشاف بالقراءة الكاملة وبقي الحقل مجهولاً: لا تُكرَّر القراءة الكاملة لكل مستخدم. */
    @Volatile private var userLogDiscoveryDone = false

    /**
     * سجل مستخدم واحد، مرشَّح على الراوتر نفسه (كما يفعل بحث User Manager). اسم حقل المستخدم يختلف بين الراوترات،
     * فيُكتشف مرة واحدة: تجربة الأسماء المحتملة بطلبات مرشَّحة صغيرة (الراوتر يعيد صفوف المستخدم فقط)، فإن لم يُعثر على صفوف
     * تُقرأ القراءة الكاملة **مرة واحدة** لاستنتاج الحقل الصحيح من الصفوف نفسها. بعد ذلك: طلب مرشَّح واحد لكل مستخدم، ولا قراءة كاملة أبداً
     * (نتيجة فارغة = لا سجل لهذا المستخدم). v7 (سجل النظام): لا حقل مستخدم في الصف فتبقى القراءة الكاملة.
     */
    override suspend fun readUserLog(api: RouterApi, username: String): UmLogRaw {
        if (logSystemTopics) return readLog(api)
        userLogKey?.let { key ->
            return UmLogRaw(logRows(api.print(logPath, query = mapOf(key to username))), routerClockSeconds(api), logPath, false)
        }
        if (!userLogDiscoveryDone) {
            for (key in LOG_USER_KEYS) {
                val rows = logRows(lenient { api.print(logPath, query = mapOf(key to username)) } ?: continue)
                if (rows.isNotEmpty()) { userLogKey = key; return UmLogRaw(rows, routerClockSeconds(api), logPath, false) }
            }
            val all = readLog(api)
            val found = LOG_USER_KEYS.firstOrNull { k -> all.rows.any { it[k].orEmpty().isNotBlank() } }
            if (found != null) userLogKey = found
            if (all.rows.isNotEmpty()) userLogDiscoveryDone = true
            return all
        }
        return UmLogRaw(emptyList(), routerClockSeconds(api), logPath, false)
    }

    /** أسماء حقول مرشحات السجل المثبتة على هذا الراوتر (تُكتشف مرة واحدة وتُحفظ لعمر اللهجة). */
    private val logKeys = java.util.concurrent.ConcurrentHashMap<LogServerFilter, String>()
    /** مرشحات فُحصت أسماء حقولها على صفوف حقيقية ولم يوجد أي اسم محتمل: لا تُعاد التجربة، وتُطبَّق محلياً. */
    private val logKeyAbsent: MutableSet<LogServerFilter> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun logKeyCandidates(f: LogServerFilter) = if (f == LogServerFilter.USER) LOG_USER_KEYS else LOG_TYPE_KEYS

    /**
     * v6 فقط (v7 سجل النظام: قراءة كاملة وتصفية محلية). لا يوجد offset/limit ولا مقارنة زمنية مثبتة، فالمتاح مرشحات مساواة.
     * اسم الحقل يُكتشف بطلبات مرشَّحة صغيرة؛ لا يُعتمد مفتاح إلا إن عادت صفوف كلها تحمل القيمة المطلوبة (راوتر يتجاهل
     * حقلاً مجهولاً قد يعيد كل الصفوف). تعذّر الاكتشاف بالتجربة ⇒ قراءة واحدة تُستنتج منها الحقول من الصفوف نفسها، ثم طلب مرشَّح دائماً.
     */
    override suspend fun searchLog(api: RouterApi, username: String?, rawType: String?): UmLogRaw {
        val wanted = linkedMapOf<LogServerFilter, String>()
        username?.trim()?.takeIf { it.isNotEmpty() }?.let { wanted[LogServerFilter.USER] = it }
        rawType?.trim()?.takeIf { it.isNotEmpty() }?.let { wanted[LogServerFilter.TYPE] = it }
        if (logSystemTopics || wanted.isEmpty()) return readLog(api)
        userLogKey?.let { logKeys.putIfAbsent(LogServerFilter.USER, it) }

        val query = linkedMapOf<String, String>()
        val applied = linkedSetOf<LogServerFilter>()
        var rows: List<Map<String, String>>? = null
        wanted.forEach { (f, v) -> logKeys[f]?.let { query[it] = v; applied += f } }

        for ((f, v) in wanted) {
            if (f in applied || f in logKeyAbsent) continue
            for (key in logKeyCandidates(f)) {
                val got = lenient { logRows(api.print(logPath, query = query + (key to v))) } ?: continue
                if (got.isNotEmpty() && got.all { it[key].equals(v, ignoreCase = true) }) {
                    logKeys[f] = key; query[key] = v; applied += f; rows = got
                    break
                }
            }
        }
        val data = rows ?: logRows(api.print(logPath, query = query))

        // تحقق: مرشح مُطبَّق لم تحترمه الصفوف العائدة يُسقَط (يُطبَّق محلياً) ويُنسى مفتاحه
        for (f in applied.toList()) {
            val key = logKeys[f] ?: continue
            if (!data.all { it[key].equals(wanted[f], ignoreCase = true) }) { applied -= f; logKeys.remove(f) }
        }
        // تعلّم أسماء الحقول المجهولة من الصفوف نفسها (لتُدفع إلى الراوتر في البحث التالي)
        if (data.isNotEmpty()) for (f in wanted.keys) {
            if (f in applied || logKeys.containsKey(f)) continue
            val found = logKeyCandidates(f).firstOrNull { k -> data.any { it[k].orEmpty().isNotBlank() } }
            if (found != null) logKeys[f] = found else logKeyAbsent += f
        }
        logKeys[LogServerFilter.USER]?.let { userLogKey = it }
        return UmLogRaw(data, routerClockSeconds(api), logPath, false, applied.toSet())
    }

    override suspend fun readLog(api: RouterApi): UmLogRaw {
        val rows = logRows(api.print(logPath))
        // سجل النظام (v7) يضم كل المواضيع: نُبقي ما موضوعه user-manager فقط، والتصفية على الجهاز (لا نعتمد صيغة استعلام لم تُجرَّب)
        val kept = if (logSystemTopics) rows.filter { it["topics"].orEmpty().contains("user-manager", ignoreCase = true) } else rows
        return UmLogRaw(kept, routerClockSeconds(api), logPath, logSystemTopics)
    }

    override suspend fun userSessions(api: RouterApi, username: String): List<ps.mgtik.hotspot.domain.model.UserSessionRaw> =
        sessionHistory(api, username, USER_ACTIVITY_SESSION_LIMIT).map { s ->
            ps.mgtik.hotspot.domain.model.UserSessionRaw(
                acctSessionId = s.acctSessionId,
                startedRaw = s.startedRaw,
                endedRaw = s.endedRaw,
                lastAccountingRaw = s.lastAccountingRaw,
                uptimeSeconds = s.uptimeSeconds,
                uploadBytes = s.uploadBytes,
                downloadBytes = s.downloadBytes,
                live = s.isLive
            )
        }

    override suspend fun readRouterClock(api: RouterApi): Long? = routerClockSeconds(api)

    protected suspend fun routerClockSeconds(api: RouterApi): Long? {
        val row = lenient { api.print("/system/clock", props = listOf("date", "time")).firstOrNull() } ?: return null
        return UmUnits.parseRouterDateTime("${row.string("date").orEmpty()} ${row.string("time").orEmpty()}")
    }

    /** فحوص خاصة بالجيل (الحزمة/التفعيل/العميل/سجل NAS) مع السر المشترك المقروء من سجل NAS. */
    protected class Engine(
        val installed: Boolean,
        val enabled: Boolean?,
        val useProfiles: Boolean?,
        val dbPath: String?,
        val dbSizeBytes: Long?,
        val nasSecret: String?,
        val checks: List<UmCheck>
    )

    protected abstract suspend fun inspectEngine(api: RouterApi, cfg: UserManConfig): Engine

    /** تفعيل User Manager نفسه (v7). null = لا ينطبق على هذا الجيل. */
    protected open suspend fun ensureEnabled(api: RouterApi): Pair<UmAction, String>? = null

    /** يُنشئ/يحدّث سجل NAS للراوتر نفسه بالسر المشترك. */
    protected abstract suspend fun ensureNas(api: RouterApi, cfg: UserManConfig): Pair<UmAction, String>

    /**
     * قراءة متسامحة: رفض الراوتر للأمر ([RouterCommandRejected]: مسار/عنصر غير موجود أو `no such command`) ← null
     * (الحزمة غير مثبتة/المسار غير موجود). أي استثناء آخر (مصادقة، صلاحيات، مهلة، انقطاع، 5xx، إلغاء) يُعاد رميه كما هو
     * ليظهر سببه الفعلي بدل أن يُعرض كذباً «الحزمة غير مثبتة».
     */
    protected suspend fun <T> lenient(block: suspend () -> T): T? =
        try { block() } catch (e: RouterCommandRejected) { null }

    protected fun JsonObject.isHotspotRadius(): Boolean =
        string("service").orEmpty().split(',').any { it.trim().equals("hotspot", ignoreCase = true) }

    /** عنوان NAS قد يكون قائمة/نطاقاً؛ نطابق العنصر حرفياً. */
    protected fun addressMatches(raw: String?, wanted: String): Boolean =
        raw.orEmpty().split(',').any { it.trim() == wanted.trim() }

    override suspend fun inspect(api: RouterApi, cfg: UserManConfig, routerOsVersion: String): UmStatus {
        val e = inspectEngine(api, cfg)
        val checks = e.checks.toMutableList()

        val radiusRows = lenient { api.print("/radius") }
        val radiusEntry = radiusRows.orEmpty().firstOrNull { it.isHotspotRadius() && addressMatches(it.string("address"), cfg.radiusAddress) && !it.isTrue("disabled") }
        checks += UmCheck(UmCheckKeys.RADIUS, radiusEntry != null, "hotspot radius entry for ${cfg.radiusAddress}")

        val radiusSecret = radiusEntry?.string("secret")
        val secretOk = !radiusSecret.isNullOrEmpty() && radiusSecret == e.nasSecret &&
            (cfg.radiusSecret.isBlank() || radiusSecret == cfg.radiusSecret)

        val radiusRuntime = when {
            radiusEntry == null -> UmRadiusRuntimeStats(state = UmRadiusMonitorState.NO_MATCHING_CLIENT)
            radiusEntry.string(".id").isNullOrBlank() -> UmRadiusRuntimeStats(state = UmRadiusMonitorState.NO_DATA)
            else -> try {
                val row = api.raw(
                    "/radius/monitor",
                    attrs = mapOf("numbers" to radiusEntry.string(".id").orEmpty(), "once" to "yes")
                ).firstOrNull()
                if (row == null) UmRadiusRuntimeStats(state = UmRadiusMonitorState.NO_DATA)
                else UmRadiusRuntimeStats.fromRow(row.mapValues { (_, value) -> value.toString().trim('"') })
            } catch (_: UnsupportedOperationException) {
                UmRadiusRuntimeStats(state = UmRadiusMonitorState.UNSUPPORTED)
            } catch (_: RouterCommandRejected) {
                UmRadiusRuntimeStats(state = UmRadiusMonitorState.UNSUPPORTED)
            }
        }
        checks += UmCheck(UmCheckKeys.SECRET_MATCH, secretOk, "radius secret matches user-manager router secret")

        val hp = lenient { api.print("/ip/hotspot/profile") }
        checks += UmCheck(
            UmCheckKeys.USE_RADIUS,
            !hp.isNullOrEmpty() && hp.all { it.isTrue("use-radius") },
            "hotspot server profiles use-radius"
        )

        // قائمة غير مقروءة (لا صف) = لا فحص: لا نُظهر فشلاً لا نستطيع إثباته
        val incoming = lenient { api.print("/radius/incoming").firstOrNull() }
        if (incoming != null) {
            checks += UmCheck(UmCheckKeys.INCOMING, incoming.isTrue("accept"), "radius incoming accept=${incoming.string("accept")}")
        }

        val users = if (e.installed) lenient { api.print(umUserPath, props = listOf(".id")).size } ?: 0 else 0
        val packages = if (e.installed) lenient { api.print(umProfilePath, props = listOf(".id")).size } ?: 0 else 0
        return UmStatus(
            generation = generation, routerOsVersion = routerOsVersion, packageInstalled = e.installed,
            enabled = e.enabled, useProfiles = e.useProfiles, dbPath = e.dbPath, dbSizeBytes = e.dbSizeBytes,
            userCount = users, packageCount = packages, checks = checks,
            radiusDiagnostics = UmRadiusDiagnostics.from(
                radiusTableReadable = radiusRows != null,
                radiusEntryFound = radiusEntry != null,
                nasSecretKnown = e.nasSecret != null,
                radiusSecretMatches = secretOk,
                hotspotProfilesReadable = hp != null,
                hotspotProfileCount = hp?.size ?: 0,
                profilesAllUseRadius = !hp.isNullOrEmpty() && hp.all { it.isTrue("use-radius") },
                runtime = radiusRuntime
            )
        )
    }

    /**
     * [معزول] تهيئة الراوتر (تفعيل/NAS/RADIUS/use-radius): خارج نطاق عمليات CRUD في User Manager، وليست جزءاً من
     * واجهة [UserManDialect] ولا يستدعيها أي مسار في التطبيق (لا UserManSource ولا ViewModel ولا شاشة). تبقى فقط لاختبارات الوحدة القائمة.
     */
    internal suspend fun provision(api: RouterApi, cfg: UserManConfig): List<UmProvisionStep> = buildList {
        ensureEnabled(api)?.let { add(UmProvisionStep(UmStep.ENABLE, it.first, it.second)) }
        add(runStep(UmStep.NAS) { ensureNas(api, cfg) })
        add(runStep(UmStep.RADIUS) { ensureRadius(api, cfg) })
        add(runStep(UmStep.HOTSPOT_PROFILES) { ensureHotspotProfiles(api) })
        // يُضاف فقط إن كانت القائمة مقروءة: فصل الجلسة عند بلوغ الحد يحتاج قبول الراوتر لطلبات Disconnect من User Manager
        if (lenient { api.print("/radius/incoming").firstOrNull() } != null) add(runStep(UmStep.INCOMING) { ensureIncoming(api) })
    }

    private suspend fun ensureIncoming(api: RouterApi): Pair<UmAction, String> {
        val row = api.print("/radius/incoming").firstOrNull() ?: return UmAction.UNCHANGED to ""
        if (row.isTrue("accept")) return UmAction.UNCHANGED to ""
        api.setSingle("/radius/incoming", mapOf("accept" to "yes"))
        return UmAction.UPDATED to "accept"
    }

    /** رفض الراوتر لخطوة يُسجَّل فشلاً لها فقط؛ أخطاء الاتصال/المصادقة تصعد كما هي (المدير المركزي يتولاها). */
    protected suspend fun runStep(step: UmStep, block: suspend () -> Pair<UmAction, String>): UmProvisionStep =
        try {
            block().let { UmProvisionStep(step, it.first, it.second) }
        } catch (e: RouterCommandRejected) {
            UmProvisionStep(step, UmAction.FAILED, e.routerMessage.take(160))
        }

    private suspend fun ensureRadius(api: RouterApi, cfg: UserManConfig): Pair<UmAction, String> {
        val path = "/radius"
        val rows = api.print(path)
        val entry = rows.firstOrNull { it.isHotspotRadius() && addressMatches(it.string("address"), cfg.radiusAddress) }
        if (entry == null) {
            api.add(path, mapOf("service" to "hotspot", "address" to cfg.radiusAddress, "secret" to cfg.radiusSecret))
            return UmAction.CREATED to cfg.radiusAddress
        }
        val id = requireId(entry.string(".id"), "radius entry")
        val attrs = buildMap<String, Any?> {
            if (entry.string("secret") != cfg.radiusSecret) put("secret", cfg.radiusSecret)
            if (entry.isTrue("disabled")) put("disabled", "no")
        }
        if (attrs.isEmpty()) return UmAction.UNCHANGED to cfg.radiusAddress
        api.set(path, id, attrs)
        return UmAction.UPDATED to cfg.radiusAddress
    }

    private suspend fun ensureHotspotProfiles(api: RouterApi): Pair<UmAction, String> {
        val path = "/ip/hotspot/profile"
        val pending = api.print(path, props = listOf(".id", "name", "use-radius")).filter { !it.isTrue("use-radius") }
        pending.forEach { api.set(path, requireId(it.string(".id"), "hotspot profile"), mapOf("use-radius" to "yes")) }
        return if (pending.isEmpty()) UmAction.UNCHANGED to "" else UmAction.UPDATED to pending.size.toString()
    }

    /**
     * قراءة الباقات من الراوتر عبر روابط profile-limitation الحقيقية (لا بالتسمية وحدها):
     * قيم الباقة تؤخذ من limitation التطبيق `mgtik-<name>` إن وُجد، وإلا من أول limitation مربوط (باقة أنشأها المدير يدوياً).
     * ما عدا ذلك يُعرض في [UmPackage.foreignLimitations] كي لا يُخفى قيد يؤثر على المستخدمين.
     */
    override suspend fun listPackages(api: RouterApi): List<UmPackage> {
        val limits = api.print(umLimitationPath).associateBy { it.string("name").orEmpty() }
        val links = api.print(umProfileLimitationPath).groupBy({ it.string("profile").orEmpty() }, { it.string("limitation").orEmpty() })
        return api.print(umProfilePath).mapNotNull { p ->
            val name = p.string("name") ?: return@mapNotNull null
            val own = limitationName(name)
            val linked = links[name].orEmpty().filter { it.isNotBlank() }.distinct()
            // قيد التطبيق غير المربوط لا يُعدّ قيم الباقة: لا يُفرض على الراوتر، وإظهاره كأنه مطبَّق يُخفي إنشاءً ناقصاً (limitationLinked)
            val primary = if (own in linked) own else linked.firstOrNull()
            val l = primary?.let { limits[it] }
            val validityRaw = p.string("validity")?.trim().orEmpty()
            val validity = UmUnits.parseDurationSeconds(validityRaw)
            UmPackage(
                name = name,
                rxKbps = UmUnits.parseRateKbps(l?.string("rate-limit-rx")),
                txKbps = UmUnits.parseRateKbps(l?.string("rate-limit-tx")),
                sharedUsers = p.string("override-shared-users")?.toIntOrNull() ?: 1,
                uptimeSeconds = UmUnits.parseDurationSeconds(l?.string("uptime-limit"))?.takeIf { it > 0 },
                transferBytes = UmUnits.parseBytes(l?.string("transfer-limit"))?.takeIf { it > 0 },
                validitySeconds = validity?.takeIf { it > 0 },
                validityUnlimited = validity == 0L || validityRaw.equals("unlimited", ignoreCase = true),
                startMode = startModeOf(p),
                foreignLimitations = linked.filter { it != primary },
                limitationLinked = own in linked,
                limitationOrphaned = own in limits && own !in linked,
                sharedUnlimited = p.string("override-shared-users").equals("unlimited", ignoreCase = true),
                downloadBytes = UmUnits.parseBytes(l?.string("download-limit"))?.takeIf { it > 0 },
                uploadBytes = UmUnits.parseBytes(l?.string("upload-limit"))?.takeIf { it > 0 },
                limitationNames = listOfNotNull(primary) + linked.filter { it != primary }
            )
        }
    }

    override suspend fun backupDatabase(api: RouterApi, name: String) {
        api.command("$umDatabasePath/save", backupArgs(name))
    }

    protected open fun backupArgs(name: String): Map<String, Any?> = mapOf("name" to name)

    override suspend fun optimizeDatabase(api: RouterApi): Boolean = false

    protected open fun saveArgs(name: String, overwrite: Boolean): Map<String, Any?> = mapOf("name" to name)

    override suspend fun saveDatabase(api: RouterApi, name: String, overwrite: Boolean) {
        api.command("$umDatabasePath/save", saveArgs(name, overwrite))
    }

    override suspend fun loadDatabase(api: RouterApi, name: String) {
        api.command("$umDatabasePath/load", mapOf("name" to name))
    }

    override suspend fun databaseInfo(api: RouterApi): ps.mgtik.hotspot.domain.dbbackup.UmDbInfo {
        // حقول اختيارية: فشل أحدها (مثل قراءة database على v6) يترك قيمته null ولا يُسقط فحص الراوتر كله
        suspend fun <T> optional(block: suspend () -> T): T? =
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        val db = optional { api.print(umDatabasePath).firstOrNull() }
        val res = optional { api.print("/system/resource").firstOrNull() }
        val users = optional { api.print(umUserPath, props = listOf(".id")).size }
        return ps.mgtik.hotspot.domain.dbbackup.UmDbInfo(
            sizeBytes = db?.string("db-size")?.toLongOrNull(),
            freeDiskBytes = db?.string("free-disk-space")?.toLongOrNull() ?: res?.string("free-hdd-space")?.toLongOrNull(),
            path = db?.string("db-path"),
            userCount = users
        )
    }

    override suspend fun orphanLimitations(api: RouterApi): List<String> {
        val profiles = api.print(umProfilePath, props = listOf("name")).mapNotNull { it.string("name") }.toHashSet()
        return api.print(umLimitationPath, props = listOf("name")).mapNotNull { it.string("name") }
            .filter { it.startsWith(LIMITATION_PREFIX) && it.removePrefix(LIMITATION_PREFIX) !in profiles }
    }

    override suspend fun removeLimitations(api: RouterApi, names: Collection<String>): Int {
        var removed = 0
        for (name in names) {
            // حماية: لا نحذف إلا ما يحمل بادئة التطبيق مهما كان المُدخَل
            if (!name.startsWith(LIMITATION_PREFIX)) continue
            val id = api.idOf(umLimitationPath, "name", name) ?: continue
            // التنظيف يزيل البقايا غير المرتبطة فقط؛ لا يفصل روابط Profile تلقائياً.
            val referenced = api.print(umProfileLimitationPath, props = linkProps)
                .mapNotNull { it.toLinkRow() }.any { it.limitation == name }
            if (referenced) continue
            if (api.remove(umLimitationPath, id)) removed++
        }
        return removed
    }

    companion object {
        /** أسماء حقل المستخدم المحتملة في سجل UM (تختلف بين الراوترات/الإصدارات). */
        // user-orig: حقل المستخدم الفعلي في /tool/user-manager/log على v6.49.23 (مثبت من الراوتر؛ قد يحوي MAC لمحاولات فاشلة)
        internal val LOG_USER_KEYS = listOf("user", "username", "user-name", "user-orig")
        internal val LOG_TYPE_KEYS = listOf("type", "log-type")
        /** بادئة Limitations التي ينشئها التطبيق (mgtik-<اسم الباقة>). */
        const val LIMITATION_PREFIX = UM_LIMITATION_PREFIX
        /** إعدادات Limitation غير صالحة/متعارضة (Burst، حدّا التنزيل/الرفع): الرسالة = "code:field,..." ولا يُكتب شيء. */
        const val ERR_LIMIT_INVALID = "ERR_UM_LIMIT_INVALID"
    }
}

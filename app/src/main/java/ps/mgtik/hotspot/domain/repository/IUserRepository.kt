package ps.mgtik.hotspot.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.*

/**
 * IUserRepository - عقد دورة حياة المستخدم الكاملة والمزامنة (§4.12 - §4.14)
 * تم التحديث لدعم skipQueue لمنع حلقات التكرار في العمليات غير المتصلة.
 * skipQueue (معنى ثابت في كل المستودعات): false → تمر العملية عبر الطابور/WorkManager، true → تنفيذ مباشر بلا طابور.
 */
interface IUserRepository {

    // --- عمليات القراءة والسرد (§4.13) ---
    fun listManagedUsers(ownerId: String? = null, status: UserRecordStatus? = null): Flow<List<LocalUserRecord>>
    /**
     * سجل مستخدم **واحد** باسم حسابه على الراوتر (null = غير مُدار)، بقراءة مرشَّحة لا تستمع لسجلات الجميع.
     * الافتراضي يرشّح من [listManagedUsers]؛ التنفيذ الفعلي يقرأ مستنداً واحداً من السحابة ويعود للكاش المحلي دون اتصال.
     */
    suspend fun getManagedUserByUsername(username: String): AppResult<LocalUserRecord?> =
        try {
            AppResult.Success(listManagedUsers().first().firstOrNull { it.routerUsername == username })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Error(ApiError.mapThrowable(e))
        }

    fun listNullUsers(): Flow<List<DiscoveryRecord>>
    /** سجلات MISSING المفتوحة: مستخدمون مُدارون غائبون عن الراوتر (مفتاح السجل = recordUuid). */
    fun listMissingUsers(): Flow<List<DiscoveryRecord>>
    /** صفحة من الأرشيف المحلي (Room، الأحدث أولاً) بمؤشّر؛ تعيد الصفحة التالية بتمرير nextCursor السابق. يعمل دون اتصال. */
    suspend fun getArchivedUsersPage(pageSize: Int, cursor: String? = null): AppResult<ArchivedUsersPage>

    /** عدد المستخدمين المؤرشفين في الأرشيف المحلي. */
    suspend fun countArchivedUsers(): AppResult<Long>

    /** أوامر الأرشفة/التعديل غير المكتملة في الطابور، مفهرسة بمعرّف سجل المستخدم (للعرض كحالة Pending/Failed). */
    fun observePendingOperations(): Flow<Map<String, UserPendingOperation>>

    // --- إنشاء مستخدم فردي من S16 ---
    /**
     * مرجع المالك الافتراضي «admin» كما هو في السحابة (لا يُنشأ مالك): خطأ صريح إن غاب أو التبس أو لم يكن نشطاً.
     * يستعمله مساران: إنشاء المستخدم العادي، وإنشاء المشترك الشهري (عبر نظام الاشتراكات).
     */
    suspend fun resolveAdminOwner(): AppResult<OwnerAccount>

    /**
     * إنشاء مستخدم عادي (NORMAL) واحد بلا دفعة: سجل سحابي بمالك admin ثم إنشاء الحساب على الراوتر والتحقق من النتيجة.
     * idempotencyKey = معرّف السجل: إعادة المحاولة بالمفتاح نفسه لا تُنشئ سجلاً مكرراً ولا حساباً مكرراً.
     * نجاح الحفظ دون اكتمال الراوتر يُرجَع نجاحاً بـ syncStatus=PENDING/FAILED (انظر [CreatedUser]) لا نجاحاً كاملاً.
     */
    suspend fun createNormalUser(draft: NewNormalUser, idempotencyKey: String): AppResult<CreatedUser>

    /**
     * اسم الدخول غير محجوز (أرشيف محلي/مُدار/اشتراك/موجود على الراوتر)؟ نجاح = متاح؛ ERR_USER_CREATE_USERNAME_TAKEN = محجوز.
     * سجل [operationKey] نفسه (إعادة محاولة إنشاء سابق) لا يُعدّ تعارضاً. يستعمله مسار المشترك الشهري من S16
     * لأن محرّك الاشتراكات لا يفحص إلا الاشتراكات الأخرى.
     */
    suspend fun ensureUsernameAvailable(username: String, operationKey: String): AppResult<Unit>

    // --- عمليات المستخدمين المدارين (Managed Users - §4.12) ---
    suspend fun enableUser(recordUuid: String, idempotencyKey: String, skipQueue: Boolean = false): AppResult<Unit>
    suspend fun disableUser(recordUuid: String, idempotencyKey: String, skipQueue: Boolean = false): AppResult<Unit>
    /**
     * حذف حساب المستخدم من الراوتر مع الإبقاء على سجله السحابي، فيصبح «مفقوداً» (سجل اكتشاف MISSING مفتوح).
     * الحذف يُتحقَّق منه بقراءة ثانية. skipQueue=false ⇒ QUEUED (معلّق).
     */
    suspend fun deleteUserFromRouter(recordUuid: String, idempotencyKey: String, skipQueue: Boolean = false): AppResult<UserOperationOutcome>

    /** حذف جماعي محلي مباشر عبر RouterOS؛ لا WorkManager ولا مزامنة سحابية. */
    suspend fun deleteUsersFromRouter(
        recordUuids: List<String>,
        shouldCancel: suspend () -> Boolean = { false },
        onBatch: suspend (done: Int, total: Int) -> Unit = { _, _ -> }
    ): AppResult<LocalUmDeleteResult> =
        AppResult.Error(ApiError("ERR_UM_LOCAL_DELETE_UNSUPPORTED", "Local bulk User Manager deletion is unavailable"))

    /**
     * إعادة إنشاء حساب مستخدم مفقود على الراوتر من بيانات كرته المحفوظة في دفعته (كلمة السر والباقة) وقيود سجله.
     * مستخدم متبنّى (لا كلمة سر محفوظة له) ⇒ خطأ صريح ERR_USER_REEXPORT_SOURCE_MISSING. موجود أصلاً ⇒ نجاح دون إنشاء مكرر.
     */
    suspend fun reExportUserToRouter(recordUuid: String, idempotencyKey: String, skipQueue: Boolean = false): AppResult<UserOperationOutcome>
    /**
     * تجديد مستخدم NORMAL: يُضاف إسناد جديد للباقة فوق الإسنادات السابقة في User Manager (لا حذف ولا مستخدم جديد).
     * [target] = null ⇒ الباقة الحالية؛ وإلا الباقة المختارة (يُعاد التحقق من أنها NORMAL). المشترك الشهري يُرفض هنا: تجديده من S28.
     * skipQueue=false ⇒ QUEUED (لا مكتمل)؛ skipQueue=true ⇒ تنفيذ مباشر نتيجته COMPLETED أو خطأ.
     */
    suspend fun renewUserPackage(recordUuid: String, idempotencyKey: String, skipQueue: Boolean = false, target: RenewTarget? = null): AppResult<UserOperationOutcome>
    /**
     * أرشفة = لقطة محلية (بيانات + إحصائيات استخدام) في Room، وتعطيل على الراوتر والتحقق منه، ثم إزالة السجل النشط من السحابة (انظر UserArchiveFlow). الأرشيف لا يُرفع إلى السحابة. لا تحذف المستخدم من الراوتر.
     * skipQueue=false ⇒ QUEUED (بانتظار التنفيذ، ليست مكتملة)؛ skipQueue=true ⇒ تنفيذ مباشر ونتيجته COMPLETED أو خطأ.
     */
    suspend fun archiveUser(recordUuid: String, reason: String, idempotencyKey: String, skipQueue: Boolean = false): AppResult<UserOperationOutcome>

    /** تعديل الحقول المسموحة في سجل المستخدم (المالك، قيدا الاستخدام) ومزامنة التشغيلي منها مع الراوتر. نفس دلالة skipQueue. */
    suspend fun editUser(request: UserEditRequest, idempotencyKey: String, skipQueue: Boolean = false): AppResult<UserOperationOutcome>

    suspend fun deleteLocalUserRecord(recordUuid: String, idempotencyKey: String): AppResult<Unit>
    /** سجل لم يكتمل إنشاء حسابه على الراوتر: يُعاد إنشاؤه إن غاب عنه، وإلا تُعاد مزامنة حالته. تنفيذ مباشر. */
    suspend fun retryCreationFailedUser(recordUuid: String, idempotencyKey: String): AppResult<Unit>

    /** إعادة فرض حالة السجل (نشط/معطَّل) على حساب الراوتر مع التحقق، ثم تعليم السجل SYNCED. تنفيذ مباشر. */
    suspend fun retryUserSync(recordUuid: String, idempotencyKey: String): AppResult<Unit>

    // --- عمليات المستخدمين Null (§4.12) ---
    /** تعطيل مستخدم راوتر غير معرّف سحابياً مع التحقق (يبقى غير معرّف حتى يُتبنّى). */
    suspend fun disableNullUser(routerUsername: String, idempotencyKey: String): AppResult<Unit>

    /** حذف مستخدم راوتر غير معرّف نهائياً مع التحقق وإغلاق سجل اكتشافه؛ يُرفض إن صار مُداراً. */
    suspend fun deleteNullUser(routerUsername: String, idempotencyKey: String): AppResult<Unit>
    suspend fun adoptNullUser(routerUsername: String, ownerId: String, idempotencyKey: String): AppResult<Unit>

    // --- المزامنة والمطابقة (§4.14) ---
    suspend fun reconcileUserRegistry(): AppResult<Unit>

    // --- تفاصيل المستخدم (قراءة فقط) ---
    /** قراءة حساب المستخدم من الراوتر الآن: Success(null) = غير موجود على الراوتر؛ خطأ = تعذّر الاتصال (لا نخمّن). */
    suspend fun getRouterUserSnapshot(username: String, force: Boolean = false): AppResult<RouterUserSnapshot?>

    /**
     * كلمة مرور الحساب من الراوتر وحدها (طلب مرشَّح واحد لصف المستخدم) للنسخ/المشاركة، دون لقطة الاستهلاك ولا الجلسات.
     * Success(null) = لا كلمة أو الحساب غير موجود. الافتراضي يمرّ على اللقطة (للتطبيقات التي لا تتجاوزه).
     */
    suspend fun getRouterUserPassword(username: String): AppResult<String?> =
        when (val r = getRouterUserSnapshot(username)) {
            is AppResult.Success -> AppResult.Success(r.data?.password?.takeIf { it.isNotBlank() })
            is AppResult.Error -> AppResult.Error(r.error)
            is AppResult.Loading -> AppResult.Loading
        }

    /**
     * آخر لقطة ناجحة محفوظة محلياً (Room) لمستخدم مُدار مع لحظة قراءتها (ms)، دون أي اتصال بالراوتر؛ null = لا لقطة.
     * للعرض الفوري فقط: لا تُعدّ حديثة، ولا تحوي كلمة المرور.
     */
    suspend fun getCachedRouterSnapshot(recordUuid: String): CachedRouterSnapshot?

    /**
     * يحفظ نتيجة قراءة راوتر **ناجحة** محلياً: [snapshot] غير null ⇒ تُستبدل اللقطة؛ null ⇒ ثبت غياب الحساب عن الراوتر فتُحذف.
     * لا تُستدعى بعد قراءة فاشلة (فشل الاتصال لا يعني حذف الحساب).
     */
    suspend fun saveRouterSnapshot(recordUuid: String, snapshot: RouterUserSnapshot?, readAtMs: Long)

    /**
     * حالة استهلاك باقة كل مستخدم على User Manager ونشاط اليوم، بقراءة دفعية واحدة (قراءة فقط). خطأ = تعذّر القراءة (لا أرقام مخمَّنة).
     * «اليوم» بتوقيت التطبيق (ZoneId.systemDefault()).
     */
    suspend fun getUsageSnapshot(force: Boolean = false): AppResult<UserUsageSnapshot>

    /** كلمة المرور المحفوظة سحابياً لحساب مُدار (كرت الدفعة أو مصدر الإنشاء الفردي)؛ Success(null) = لا مصدر محفوظ (مثل المتبنّى). */
    suspend fun getStoredUserPassword(recordUuid: String): AppResult<String?>

    /** رابط الباقة ولقطة السعر من مصدر إنشاء السجل في السحابة؛ Success(null) = لا مصدر (متبنّى). قراءة فقط. */
    suspend fun getUserAdminDetails(recordUuid: String): AppResult<UserAdminDetails?>
}

# مركز Hotspot

> مرجع الوحدة. الكود الفعلي هو المرجع عند التعارض؛ هذا الملف يصف المسارات والسلوك الذي تمت مراجعته، ويُحدّث مع تغيّر التنفيذ.

## حدود المركز والتنقل

- الصفحة الرئيسية: `ui/screens/modules/HotspotHomeScreen.kt`.
- مصدر عناصر الصفحة الرئيسية: `ui/navigation/NavigationCatalog.kt` ضمن `NavigationCatalog.hotspot`.
- مركز الإدارة الأساسي: `ui/screens/S42_HotspotScreen.kt`، ويحتوي تبويبات Users وProfiles وGeneration وArchive.
- الجلسات النشطة تفتح شاشة `Screen.ActiveUsers` مع النطاق `HOTSPOT`؛ ليست قائمة الجلسات داخل S42.
- بطاقات الإعلانات وحظر الأجهزة والتطبيقات المسموحة ومكافحة المشاركة تفتح مراكز مستقلة؛ هي تكاملات مجاورة وليست CRUD داخل مركز Hotspot.
- Hotspot المحلي منفصل عن User Manager. لا تخلط `HotspotSource` مع `UserManSource`.

## مسار البيانات

```text
HotspotHomeScreen / NavigationCatalog
        |
        v
S42_HotspotScreen
  | Users / Profiles / Generation
  v
HotspotViewModel
        |
        v
HotspotSource ----------------------> RouterConnectionManager
  |                                    |
  |                                    v
  |                               RouterApi (REST / Binary)
  |
  +--> HotspotArchiver --> HotspotArchiveDao --> Room
  +--> BatchLogRecorder --> BatchLogDao --> Room
  +--> GenerationFavoritesStore / GenerationRecentsStore

ArchiveTab --> HotspotArchiveViewModel --> ArchiveBrowseDao / HotspotSource
Sessions --> ActiveUsers / LiveSessions integration
Allowed apps --> HotspotAllowedAppsViewModel --> HotspotAllowedAppsRouter
                                      --> RouterConnectionManager
                                      --> domain/hotspot/HotspotAllowedApps
```

## شجرة الملفات الحالية (المسارات الفعلية)

```text
app/src/main/java/ps/mgtik/hotspot/
├── core/network/
│   ├── RouterApi.kt
│   ├── RouterConnectionManager.kt
│   ├── RouterCallObserver.kt
│   ├── RouterPaging.kt
│   ├── RestRouterApi.kt
│   └── BinaryRouterApi.kt
├── data/
│   ├── hotspot/
│   │   ├── HotspotSource.kt
│   │   ├── HotspotArchive.kt
│   │   ├── HotspotAllowedAppsRouter.kt
│   │   ├── HotspotUserStats.kt
│   │   ├── RestoreDraft.kt
│   │   ├── BatchLogRecorder.kt
│   │   ├── GenerationFavoritesStore.kt
│   │   └── GenerationRecentsStore.kt
│   ├── local/dao/
│   │   ├── HotspotArchiveDao.kt
│   │   ├── ArchiveBrowseDao.kt
│   │   ├── BatchLogDao.kt
│   │   └── RouterUserSnapshotDao.kt
│   └── local/entity/
│       ├── HotspotArchiveEntity.kt
│       ├── BatchLogEntities.kt
│       ├── BatchSagaEntity.kt
│       └── RouterUserSnapshotEntity.kt
├── domain/
│   ├── hotspot/HotspotAllowedApps.kt
│   ├── generation/...
│   └── usecase/
│       ├── HotspotEditSpecs.kt
│       ├── HotspotInsights.kt
│       ├── HotspotProfileRules.kt
│       ├── HotspotUserCopyText.kt
│       ├── LiveSessionRules.kt
│       ├── ProfileDetailRules.kt
│       ├── ProfileFieldRules.kt
│       ├── ProfileInputValidator.kt
│       ├── ProfileUseCases.kt
│       ├── RouterProfileImport.kt
│       ├── SessionAccounting.kt
│       ├── SingleUserRules.kt
│       ├── UserAccessRules.kt
│       ├── UserActivityEngine.kt
│       ├── UserAuditFilter.kt
│       ├── UserBulkRules.kt
│       ├── UserDetailRules.kt
│       ├── UserEditRules.kt
│       ├── UserListRules.kt
│       ├── UserManagementUseCases.kt
│       ├── UserOperationsFlow.kt
│       ├── UserPackageCardRules.kt
│       ├── UserRenewRules.kt
│       └── UserStatusSystem.kt
└── ui/
    ├── screens/
    │   ├── modules/HotspotHomeScreen.kt
    │   ├── S42_HotspotScreen.kt
    │   ├── S42_HotspotUi.kt
    │   ├── S42_HotspotOps.kt
    │   ├── S42_HotspotBulk.kt
    │   ├── S42_HotspotGenerationTab.kt
    │   ├── S42_HotspotArchiveTab.kt
    │   ├── S42_HotspotResults.kt
    │   └── S42_HotspotUserCreate.kt
    └── viewmodel/
        ├── HotspotViewModel.kt
        ├── HotspotArchiveViewModel.kt
        ├── HotspotAllowedAppsViewModel.kt
        ├── UserCreateViewModel.kt
        └── LiveSessionsViewModel.kt
```

## الهيكلية المقترحة (لم تُنفّذ عمليات نقل بعد)

```text
ui/
└── hotspot/
    ├── home/HotspotHomeScreen.kt
    ├── screen/HotspotScreen.kt
    ├── users/{UsersTab,UserForm,UserDetails}.kt
    ├── profiles/{ProfilesTab,ProfileForm,ProfileDetails}.kt
    ├── generation/{GenerationTab,GenerationResults}.kt
    ├── archive/ArchiveTab.kt
    ├── components/{HotspotKpi,HotspotList,HotspotBulkSheets}.kt
    └── viewmodel/{HotspotViewModel,HotspotArchiveViewModel}.kt

domain/
└── hotspot/
    ├── model/
    ├── rules/
    ├── usecase/
    └── repository/

data/
└── hotspot/
    ├── router/{HotspotRouterDataSource,HotspotMappers}.kt
    ├── archive/{HotspotArchiver,HotspotArchiveStore}.kt
    ├── generation/{BatchLogRecorder,GenerationPreferences}.kt
    └── allowedapps/HotspotAllowedAppsRouter.kt
```

النقل مؤجل حتى اكتمال جرد المراجع والاعتماديات الدائرية واختبارات الاستيراد. لا يجوز نقل ملفات `domain/usecase` المشتركة أو جلسات ActiveUsers إلى الوحدة لمجرد أن Hotspot يستعملها.

## الوظائف التي ثبت وجود مسارات فعلية لها

- قراءة مستخدمي Hotspot وProfiles والجلسات والخوادم من RouterOS.
- إضافة وتعديل وتفعيل وتعطيل وتصفير عدادات المستخدم.
- حذف المستخدم بعد حفظ نسخة محلية؛ أرشفة معلّقة عند غموض نتيجة الاتصال.
- إنشاء وتعديل وحذف Profiles.
- تغيير Profile وحدود/تعليقات/تمديد مجموعة مستخدمين، وتعطيل/تفعيل مستخدمي Profile.
- فصل جلسة أو مجموعة جلسات نشطة.
- توليد بيانات اعتماد ومعاينتها قبل التنفيذ، تنفيذها تدريجياً، تسجيل عناصر الدفعة وإعادة محاولة غير المكتمل.
- أرشيف محلي، بحث وفلاتر وتحديد متعدد ونسخ واسترجاع وحذف نهائي للأرشيف.
- تكامل مستقل للتطبيقات المسموحة مرتبط بـ Hotspot profiles.

## قيود وملاحظات مثبتة أثناء المراجعة

1. `HotspotSource.listUsers/listProfiles/listSessions` تستعمل `api.print` المباشر مع قوائم `.proplist` محددة لتقليل حجم كل صف. لكن `RouterApi.pagingSupport` هو `NONE` في REST وBinary، والتنفيذ الافتراضي لـ `printPage` يقرأ الجدول كاملاً ثم يقتطع محلياً؛ لذلك لا يوجد حتى الآن ترقيم حقيقي من الراوتر، ولا يصح وصف القوائم بأنها محدودة الذاكرة عند آلاف المستخدمين.
2. أضيف تسجيل تدقيق أعمال من `IAuditRepository` لعمليات المستخدمين وProfiles الفردية (إنشاء/تعديل/حذف/تفعيل/تعطيل/تصفير عدادات/إجراءات الجلسة)، والعمليات الجماعية والتوليد وإعادة المحاولة، واسترجاع الأرشيف وحذفه نهائياً. يسجل المنفذ من جلسة المصادقة ووقت العملية، مع تفاصيل إجمالية لا تتضمن كلمات مرور أو أسماء المستخدمين. فشل كتابة سجل التدقيق لا يغيّر نتيجة أمر الراوتر. كما أن سجل الدفعات يظل السجل التفصيلي لكل عنصر، وتبقى بعض عمليات التكامل المجاورة خارج هذا التسجيل.
3. استرجاع الأرشيف يعيد إنشاء المستخدم ولا يعيد عدادات الاستهلاك، وهذا موضح في `HotspotSource.restoreUsers`؛ لا يمكن ضمان استعادة عدادات bytes/uptime السابقة عبر عملية الإضافة القياسية. بعد نجاح الإضافة، تُنفَّذ كتابة `restored_at` في Room ضمن `NonCancellable` حتى لا يقطع إلغاء واجهة المستخدم تثبيت العلامة؛ وإذا فشل التخزين المحلي تبقى نتيجة الراوتر ناجحة، ويمنع فحص اسم المستخدم إنشاء نسخة ثانية عند إعادة المحاولة.
4. «تعطيل Profile» ليس خاصية RouterOS لهذا المسار؛ التنفيذ يعطل مستخدمي ذلك الـ Profile. الجلسات النشطة لا تنتهي بهذا الإجراء إلا إذا فُصلت صراحة.
5. الجلسة النشطة لا توفر وقت بدء موثوقاً أو Profile ضمن الصف المقروء في `/ip/hotspot/active`؛ لا ينبغي اختلاق هاتين القيمتين.

## سجل التعديلات في هذه المراجعة

- حذف المستخدمين جماعياً: أصبح كل عنصر يُقرأ مجدداً بالاسم والمعرّف مباشرة قبل أرشفته وحذفه بدلاً من استعمال لقطة قديمة مأخوذة قبل الدفعة.
- قراءة Hotspot: تحديد `.proplist` لمستخدمي Hotspot وProfiles والجلسات، وكذلك جداول سياسة التطبيقات المسموحة، لتقليل البيانات المنقولة؛ هذا لا يحل غياب الترقيم من الخادم.
- سياسة التطبيقات المسموحة: إضافة سجل تدقيق للتطبيق والتراجع، وتحرير حالة الانشغال عند الإلغاء، وتضييق خصائص جداول RouterOS المقروءة إلى الحقول اللازمة للتخطيط والتحقق، وإكمال موارد الترجمة العربية والإنجليزية للشاشة ومحرر التطبيقات.
- أرشيف Hotspot: معالجة استثناءات تحميل معلومات الراوتر، وتثبيت علامة الاسترجاع محلياً ضمن `NonCancellable` بعد نجاح إنشاء المستخدم على الراوتر، وضمان تحرير حالة الانشغال عند الإلغاء أو الخطأ، وإظهار العدد الفعلي للصفوف المحذوفة وتسجيل الحذف الجزئي عند الفشل أو الإلغاء.
- سجل التدقيق: إضافة أحداث أعمال للعمليات الفردية والجماعية والتوليد والأرشيف، وإضافة تدقيق تطبيق سياسة التطبيقات المسموحة والتراجع عنها.
- الإلغاء: تحرير مؤشرات الانشغال في إجراءات المستخدم المفردة والجماعية والتوليد وإعادة المحاولة، وكذلك مركز التطبيقات المسموحة، عند إلغاء Coroutine.
- اتساق الحالة بعد الإلغاء: تحرير مؤشرات تحميل Users/Profiles/Sessions/Servers عند إلغاء القراءة، وإعادة قراءة القوائم المتأثرة بعد إلغاء أمر تعديل/حذف/دفعة/توليد حتى لا تبقى الشاشة على لقطة قديمة بعد نتيجة راوتر غير مؤكدة.
- التحقق العددي: منع تجاوز `Long` عند تحويل حدود البيانات من K/M/G، ومدخلات MB والتمديد بالساعات/الأيام، وحساب نسبة الاستهلاك قرب الحد دون ضربات قد تفيض؛ جمع عدادات الرفع والتنزيل أصبح مشبعاً عند الحد الأعلى بدلاً من الالتفاف إلى قيمة سالبة.
- معالجة حدود إضافية: تجميع bytes-in/bytes-out في إحصاءات Hotspot ونسخ بيانات المستخدم أصبح مشبعاً عند `Long.MAX_VALUE`، وتم منع تجاوز حد مدة الاستخدام عند تمديد المستخدمين؛ العناصر التي تتجاوز الحد تُستبعد برسالة مترجمة بدلاً من إرسال قيمة ملتفة إلى الراوتر.
- الأرشيف المحلي: زيادة حد الصفحة محمية من تجاوز `Int.MAX_VALUE`، مع اختبار حدود الدالة المساعدة دون تشغيل الاختبارات.
- اتساق عرض الوقت: إزالة تنسيق الوقت الثابت باللغة الإنجليزية من سجل التوليد والأرشيف، واستعمال تنسيق التاريخ والوقت المحلي للجهاز؛ وإزالة غلاف `navigationBarsPadding` متكرر كان يستدعي نفسه بدلاً من امتداد Compose المستورد.
- النسخ الاحتياطي: استثناء قواعد البيانات التي تحمل أرشيف Hotspot وبيانات الدفعات من نقل الجهاز إلى الجهاز، إضافة إلى استثناءاتها من النسخ السحابي.

## ما بقي مفتوحاً قبل إعلان الإغلاق

- Paging حقيقي من الراوتر: ما زال `pagingSupport = NONE` في REST وBinary؛ `.proplist` يقلل حجم كل سجل فقط ولا يمنع قراءة كامل الجدول. يلزم تصميم متوافق مع RouterOS 6/7 أو واجهة تصفح محلية واضحة لا توهم بوجود paging خادمي.
- مراجعة كل أزرار مركز Hotspot وحالاته المرئية والعربية/الإنجليزية وRTL على مستوى الجهاز لم تُثبت باختبار واجهة؛ شاشة التطبيقات المسموحة أصبحت تستخدم موارد ترجمة منفصلة للعربية والإنجليزية، لكن بقية الشاشات تحتاج تدقيقاً بصرياً.
- ربط إشعارات المراكز الأخرى بنتائج Hotspot ما زال يحتاج مراجعة إضافية.
- لا تزال شجرة الملفات المقترحة توثيقاً فقط؛ لم تُنقل الملفات ولم تُنفّذ مراجعة import graph كاملة تسمح بالنقل الآمن.

## التحقق

لم يتم تشغيل Build أو Tests أو CI أو GitHub Actions. وجود اختبارات مصدرية في `app/src/test/java/ps/mgtik/hotspot/data/hotspot/` لا يعني أنها نُفذت في هذه المراجعة.

# MGTik Design System

المرجع الإلزامي لكل الشاشات: `ui/theme` (الرموز) و`ui/designsystem` (المكونات).

| الحاجة | المكوّن |
|---|---|
| الحالات | `MgtikStatus` + `MgtikStatusBadge` |
| الأزرار | `MgtikButton` |
| الإدخال والبحث | `MgtikTextField`, `MgtikSearchField` |
| البطاقات والتنبيهات | `MgtikCard`, `MgtikBanner`, `MgtikKpiCard`, `MgtikStatTile` |
| التبويبات والقوائم المنبثقة | `MgtikTabs`, `MgtikOverflowMenu` |
| الجداول والرسوم | `MgtikTableRow`, `MgtikBarChart` |
| القوائم والفلاتر | `MgtikListItem`, `MgtikFilterSheet` |
| الحوارات | `MgtikAlertDialog`, `MgtikConfirmSheet` |
| التحميل/الفراغ/الخطأ | `MgtikStateViews`, `MgtikSpinner` |

## تغطية المراكز

كل شاشة مركز أو شاشة فرعية تلتزم بالمكوّنات المشتركة ولا تنشئ نسخة محلية بديلة:
- الحاويات: MgtikCard وMgtikPanel وMgtikIconTile.
- عناوين الأقسام والمؤشرات: MgtikSectionHeader وMgtikMetricCard.
- الحالات والرسائل: MgtikStatusBadge وMgtikBanner وMgtikLoadingState وMgtikEmptyStateWithAction وMgtikErrorState.
- التنقل: MgtikTabs وMgtikOverflowMenu.
- الإدخال والبحث والفلاتر: MgtikTextField وMgtikSearchField وMgtikFilterSheet.
- الإجراءات والحوارات: MgtikButton وMgtikAlertDialog وMgtikConfirmSheet.

تبدأ التغطية بطبقات المراكز المشتركة (CenterHome وSharedCenterComponents) حتى تستفيد منها كل المراكز التي تستخدمها، ثم تُرحّل الشاشات المستقلة مركزاً بعد مركز. لا يُسمح بتغيير منطق البيانات أو أوامر الراوتر أو مسارات التنقل ضمن ترحيل التصميم.

## القواعد

1. لا ألوان `Color(0x...)` خارج `ui/theme`.
2. المسافات والأبعاد من `Dimens`، والخطوط والأشكال من `MaterialTheme`.
3. لا يُنشأ مكوّن مكرر داخل مركز إذا وُجد مكوّن مشترك.
4. أهداف اللمس 48dp على الأقل، ووصف لكل أيقونة تفاعلية.
5. لا تُثبّت الاتجاه؛ RTL/LTR يتبع لغة التطبيق.
6. تُرحّل الشاشات تدريجياً، دون تغيير المنطق أو التنقل أو البيانات.

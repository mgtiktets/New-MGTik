package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.advertising.*

/** تسميات الواجهة لكل enum في وحدة الإعلانات (مكان واحد؛ المفاتيح في strings_ads.xml بالعربية والإنجليزية). */

@StringRes internal fun kindRes(k: AdKind): Int = when (k) {
    AdKind.POPUP -> R.string.ads_kind_POPUP; AdKind.TICKER -> R.string.ads_kind_TICKER
    AdKind.ALERT -> R.string.ads_kind_ALERT; AdKind.STATIC -> R.string.ads_kind_STATIC
}

@StringRes internal fun kindHintRes(k: AdKind): Int = when (k) {
    AdKind.POPUP -> R.string.ads_kindhint_POPUP; AdKind.TICKER -> R.string.ads_kindhint_TICKER
    AdKind.ALERT -> R.string.ads_kindhint_ALERT; AdKind.STATIC -> R.string.ads_kindhint_STATIC
}

@StringRes internal fun placementRes(p: AdPlacement): Int = when (p) {
    AdPlacement.CENTER -> R.string.ads_place_CENTER; AdPlacement.TOP -> R.string.ads_place_TOP; AdPlacement.BOTTOM -> R.string.ads_place_BOTTOM
    AdPlacement.FULLSCREEN -> R.string.ads_place_FULLSCREEN; AdPlacement.TOP_LEFT -> R.string.ads_place_TOP_LEFT
    AdPlacement.TOP_RIGHT -> R.string.ads_place_TOP_RIGHT; AdPlacement.BOTTOM_LEFT -> R.string.ads_place_BOTTOM_LEFT
    AdPlacement.BOTTOM_RIGHT -> R.string.ads_place_BOTTOM_RIGHT; AdPlacement.INLINE -> R.string.ads_place_INLINE
}

@StringRes internal fun statusRes(s: AdInstallStatus): Int = when (s) {
    AdInstallStatus.NOT_INSTALLED -> R.string.ads_status_not_installed
    AdInstallStatus.INSTALLED -> R.string.ads_status_installed
    AdInstallStatus.UPDATED -> R.string.ads_status_updated
    AdInstallStatus.MODIFIED_EXTERNALLY -> R.string.ads_status_modified
    AdInstallStatus.MISSING -> R.string.ads_status_missing
    AdInstallStatus.DISABLED -> R.string.ads_status_disabled
    AdInstallStatus.ERROR -> R.string.ads_status_error
}

@StringRes internal fun freqRes(f: AdFrequency): Int = when (f) {
    AdFrequency.EVERY_VISIT -> R.string.ads_freq_EVERY_VISIT; AdFrequency.PER_SESSION -> R.string.ads_freq_PER_SESSION; AdFrequency.INTERVAL -> R.string.ads_freq_INTERVAL
}

@StringRes internal fun dirRes(v: TickerDirection): Int = when (v) {
    TickerDirection.RIGHT_TO_LEFT -> R.string.ads_dir_rtl; TickerDirection.LEFT_TO_RIGHT -> R.string.ads_dir_ltr
}

@StringRes internal fun speedRes(v: TickerSpeed): Int = when (v) {
    TickerSpeed.SLOW -> R.string.ads_speed_slow; TickerSpeed.NORMAL -> R.string.ads_speed_normal; TickerSpeed.FAST -> R.string.ads_speed_fast
}

@StringRes internal fun animRes(a: AdAnim): Int = when (a) {
    AdAnim.NONE -> R.string.ads_anim_NONE; AdAnim.FADE -> R.string.ads_anim_FADE; AdAnim.SLIDE -> R.string.ads_anim_SLIDE; AdAnim.ZOOM -> R.string.ads_anim_ZOOM
}

@StringRes internal fun iconRes(i: AdIcon): Int = when (i) {
    AdIcon.NONE -> R.string.ads_icon_NONE; AdIcon.INFO -> R.string.ads_icon_INFO; AdIcon.SUCCESS -> R.string.ads_icon_SUCCESS
    AdIcon.WARNING -> R.string.ads_icon_WARNING; AdIcon.DANGER -> R.string.ads_icon_DANGER; AdIcon.MEGAPHONE -> R.string.ads_icon_MEGAPHONE
    AdIcon.GIFT -> R.string.ads_icon_GIFT; AdIcon.WIFI -> R.string.ads_icon_WIFI
}

@StringRes internal fun actionTypeRes(t: AdActionType): Int = when (t) {
    AdActionType.CLOSE -> R.string.ads_act_CLOSE; AdActionType.HIDE -> R.string.ads_act_HIDE; AdActionType.LINK -> R.string.ads_act_LINK
    AdActionType.LEARN_MORE -> R.string.ads_act_LEARN_MORE; AdActionType.CALL -> R.string.ads_act_CALL; AdActionType.WHATSAPP -> R.string.ads_act_WHATSAPP
}

@StringRes internal fun actionDefaultLabelRes(t: AdActionType): Int = when (t) {
    AdActionType.CLOSE -> R.string.ads_actlabel_CLOSE; AdActionType.HIDE -> R.string.ads_actlabel_HIDE; AdActionType.LINK -> R.string.ads_actlabel_LINK
    AdActionType.LEARN_MORE -> R.string.ads_actlabel_LEARN_MORE; AdActionType.CALL -> R.string.ads_actlabel_CALL; AdActionType.WHATSAPP -> R.string.ads_actlabel_WHATSAPP
}

@StringRes internal fun lookRes(l: AdActionLook): Int = when (l) {
    AdActionLook.PRIMARY -> R.string.ads_look_PRIMARY; AdActionLook.SECONDARY -> R.string.ads_look_SECONDARY; AdActionLook.LINK -> R.string.ads_look_LINK
}

@StringRes internal fun closeButtonRes(c: CloseButton): Int = when (c) {
    CloseButton.SHOW -> R.string.ads_cb_SHOW; CloseButton.DELAYED -> R.string.ads_cb_DELAYED; CloseButton.HIDDEN -> R.string.ads_cb_HIDDEN
}

@StringRes internal fun audienceRes(a: AdAudience): Int = when (a) {
    AdAudience.ALL -> R.string.ads_aud_ALL; AdAudience.MOBILE -> R.string.ads_aud_MOBILE; AdAudience.DESKTOP -> R.string.ads_aud_DESKTOP
}

@StringRes internal fun triggerRes(t: ReappearTrigger): Int = when (t) {
    ReappearTrigger.NONE -> R.string.ads_trig_NONE; ReappearTrigger.TIMER -> R.string.ads_trig_TIMER; ReappearTrigger.IDLE -> R.string.ads_trig_IDLE
}

@StringRes internal fun fontRes(f: AdFont): Int = when (f) {
    AdFont.TAHOMA -> R.string.ads_font_TAHOMA; AdFont.ARIAL -> R.string.ads_font_ARIAL; AdFont.SYSTEM -> R.string.ads_font_SYSTEM
    AdFont.SERIF -> R.string.ads_font_SERIF; AdFont.MONO -> R.string.ads_font_MONO
}

@StringRes internal fun alignRes(a: AdAlign): Int = when (a) {
    AdAlign.START -> R.string.ads_align_START; AdAlign.CENTER -> R.string.ads_align_CENTER; AdAlign.END -> R.string.ads_align_END
}

@StringRes internal fun themeRes(t: AdTheme): Int = when (t) {
    AdTheme.CLASSIC -> R.string.ads_theme_CLASSIC; AdTheme.DARK -> R.string.ads_theme_DARK; AdTheme.ALERT -> R.string.ads_theme_ALERT
    AdTheme.OFFER -> R.string.ads_theme_OFFER; AdTheme.GLASS -> R.string.ads_theme_GLASS; AdTheme.NEWS -> R.string.ads_theme_NEWS; AdTheme.DANGER -> R.string.ads_theme_DANGER
}

@StringRes internal fun whereRes(w: AdAdvisor.Where): Int = when (w) {
    AdAdvisor.Where.TITLE -> R.string.ads_where_title; AdAdvisor.Where.TEXT -> R.string.ads_where_text
    AdAdvisor.Where.BUTTON -> R.string.ads_where_button; AdAdvisor.Where.TICKER -> R.string.ads_where_ticker
}

/** اسم قالب مدمج (nameKey ثابت) أو اسم المستخدم. */
internal fun templateNameRes(key: String?): Int? = when (key) {
    "popup_offer" -> R.string.ads_tpl_popup_offer; "popup_notice" -> R.string.ads_tpl_popup_notice; "popup_image" -> R.string.ads_tpl_popup_image
    "popup_fullscreen" -> R.string.ads_tpl_popup_fullscreen; "popup_sheet" -> R.string.ads_tpl_popup_sheet
    "ticker_news" -> R.string.ads_tpl_ticker_news; "ticker_alert" -> R.string.ads_tpl_ticker_alert; "ticker_static" -> R.string.ads_tpl_ticker_static
    "alert_info" -> R.string.ads_tpl_alert_info; "alert_warning" -> R.string.ads_tpl_alert_warning; "alert_promo" -> R.string.ads_tpl_alert_promo
    "static_banner" -> R.string.ads_tpl_static_banner; "static_card" -> R.string.ads_tpl_static_card; "static_corner" -> R.string.ads_tpl_static_corner
    else -> null
}

@StringRes internal fun issueRes(i: AdValidator.Issue): Int = when (i) {
    AdValidator.Issue.PLACEMENT_NOT_ALLOWED -> R.string.ads_issue_PLACEMENT_NOT_ALLOWED
    AdValidator.Issue.CONTENT_EMPTY -> R.string.ads_issue_CONTENT_EMPTY
    AdValidator.Issue.FIELD_TOO_LONG -> R.string.ads_issue_FIELD_TOO_LONG
    AdValidator.Issue.TOO_MANY_MESSAGES -> R.string.ads_issue_TOO_MANY_MESSAGES
    AdValidator.Issue.BAD_IMAGE_URL -> R.string.ads_issue_BAD_IMAGE_URL
    AdValidator.Issue.BAD_COLOR -> R.string.ads_issue_BAD_COLOR
    AdValidator.Issue.STYLE_RANGE -> R.string.ads_issue_STYLE_RANGE
    AdValidator.Issue.TOO_MANY_ACTIONS -> R.string.ads_issue_TOO_MANY_ACTIONS
    AdValidator.Issue.BAD_ACTION_ID -> R.string.ads_issue_BAD_ACTION_ID
    AdValidator.Issue.DUPLICATE_ACTION_ID -> R.string.ads_issue_DUPLICATE_ACTION_ID
    AdValidator.Issue.ACTION_LABEL_EMPTY -> R.string.ads_issue_ACTION_LABEL_EMPTY
    AdValidator.Issue.ACTION_URL_INVALID -> R.string.ads_issue_ACTION_URL_INVALID
    AdValidator.Issue.ACTION_PHONE_INVALID -> R.string.ads_issue_ACTION_PHONE_INVALID
    AdValidator.Issue.LEARN_MORE_EMPTY -> R.string.ads_issue_LEARN_MORE_EMPTY
    AdValidator.Issue.ACTION_RANGE -> R.string.ads_issue_ACTION_RANGE
    AdValidator.Issue.NO_DISMISS_PATH -> R.string.ads_issue_NO_DISMISS_PATH
    AdValidator.Issue.BEHAVIOR_RANGE -> R.string.ads_issue_BEHAVIOR_RANGE
    AdValidator.Issue.CLICKABLE_WITHOUT_LINK -> R.string.ads_issue_CLICKABLE_WITHOUT_LINK
    AdValidator.Issue.RULES_RANGE -> R.string.ads_issue_RULES_RANGE
    AdValidator.Issue.SCHEDULE_INVALID -> R.string.ads_issue_SCHEDULE_INVALID
    AdValidator.Issue.TOO_LARGE -> R.string.ads_issue_TOO_LARGE
}

@StringRes internal fun errorRes(code: String): Int? = when (code) {
    AdErr.BUSY -> R.string.ads_err_busy
    AdErr.NOT_CONNECTED, AdErr.ROUTER -> R.string.ads_err_not_connected
    AdErr.TRANSFER -> R.string.ads_err_transfer
    AdErr.PAGE_NOT_FOUND -> R.string.ads_err_page_not_found
    AdErr.NO_SERVER -> R.string.ads_err_no_server
    AdErr.TOO_LARGE -> R.string.ads_err_too_large
    AdErr.NOT_UTF8 -> R.string.ads_err_not_utf8
    AdErr.INVALID, AdErr.NO_RECORD, AdErr.PATH_MISMATCH, AdErr.NEEDS_CONFIRM -> R.string.ads_err_invalid
    AdErr.NO_ANCHOR -> R.string.ads_err_no_anchor
    AdErr.CORRUPT_BLOCK -> R.string.ads_err_corrupt
    AdErr.BACKUP_FAILED -> R.string.ads_err_backup_failed
    AdErr.NO_BACKUP -> R.string.ads_err_no_backup
    AdErr.ROLLED_BACK -> R.string.ads_err_rolled_back
    AdErr.ROLLBACK_FAILED -> R.string.ads_err_rollback_failed
    AdErr.AMBIGUOUS_PAGE -> R.string.ads_err_ambiguous
    else -> null
}

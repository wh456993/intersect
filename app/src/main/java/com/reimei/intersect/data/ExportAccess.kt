package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import com.reimei.intersect.PREFS_NAME
import com.reimei.intersect.PermTask
import com.reimei.intersect.hasAllFilesAccess
import com.reimei.intersect.launchTaskGuide

/**
 * 导出授权门(**全应用统一一处**,附录 B)。
 *
 * 口径:用默认保存位置(`Download/intersect`,即用户没在「文件默认路径」里设过目录)导出时,
 * 必须已经拿到「所有文件访问权限」——没拿到就先把人送到授权页,不打包、不静默写到别处。
 * 已经自定义过保存位置的用户,权限在他设路径那一步就处理过了,这里不再拦。
 *
 * 为什么集中在这里:备份导出、用量导出、开发者日志导出三条链路都要过同一道门,
 * 文案与跳转也只有一份,免得改了一处漏了另一处(此前只有备份导出拦了)。
 */
object ExportAccess {
  /** 拦下导出时显示的标题。 */
  const val DENY_TITLE = "需要文件访问权限"

  /** 拦下导出时显示的正文(同时也是「为什么没导出」的原因文本)。 */
  const val DENY_BODY =
    "导出会写到 Download/intersect。请先授予「所有文件访问权限」,回来后再导出一次。"

  /** 这一次导出是否要先拿到「所有文件访问权限」。 */
  fun needsGrant(context: Context): Boolean =
    OutputPathSetting.path.isEmpty() && !context.hasAllFilesAccess()

  /**
   * 确认可以导出:通过返回 true;需要授权则打开系统授权页并返回 false。
   *
   * 调用方拿到 false 时应中止本次导出,并显示 [DENY_BODY](或 [DENY_TITLE] + [DENY_BODY])。
   */
  fun requireAllFiles(
    context: Context,
    prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
  ): Boolean {
    if (!needsGrant(context)) return true
    context.launchTaskGuide(prefs, PermTask.AllFiles)
    return false
  }
}

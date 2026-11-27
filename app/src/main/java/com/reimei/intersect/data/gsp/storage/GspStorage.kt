package com.reimei.intersect.data.gsp.storage

import android.content.Context
import java.io.File

/**
 * 真机上的存储装配点。
 *
 * 位置:`<应用私有目录>/files/gsp/maps/` —— 与日志([com.reimei.intersect.data.AppLog])、
 * 备份产物同一棵目录树,随应用卸载一起清掉,不进媒体库、其它应用也读不到。
 *
 * 只有这一处 `android.content.Context` 依赖:模型、序列化、校验、仓储全是纯 JVM 代码,
 * 单测不需要 Robolectric 也不需要真机。
 */
object GspStorage {

  const val DIR = "gsp/maps"

  fun of(context: Context): MapStorage = FileMapStorage(File(context.applicationContext.filesDir, DIR))

  /** 供备份/调试页拿目录用的入口(不创建)。 */
  fun dirOf(context: Context): File = File(context.applicationContext.filesDir, DIR)

  /** 目录里现有的地图文件(备份打包用):只取 `.json`,不会把临时文件一起打进去。 */
  fun filesOf(context: Context): Array<File> =
    dirOf(context).listFiles { file -> file.isFile && file.name.endsWith(FileMapStorage.SUFFIX) }
      ?: emptyArray()
}

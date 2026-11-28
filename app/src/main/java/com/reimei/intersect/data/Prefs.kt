package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences 的唯一取法。
 *
 * 各 `*Store` 原先各自抄了一份 `context.applicationContext.getSharedPreferences(PREFS, MODE_PRIVATE)`,
 * 抄错一处就会读到另一个文件(数据看起来"丢了")。这里只收口**取法**,文件名的取值仍在各自对象里
 * 以 `PREFS` 常量的形式保留 —— 那是对外契约(用户数据按文件名存着),不能跟着搬家。
 */
internal fun Context.appPrefs(name: String): SharedPreferences =
  applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

/**
 * key 的拼法。
 *
 * 只有角色维度的一条规则:`前缀 + 角色 id`。前缀由各 Store 自己给(它属于那份文件的数据契约),
 * 这里只管拼接方式一致 —— 曾经有一处写成 `前缀 + "_" + id`,读旧数据就读不到。
 */
internal object PrefKeys {
  /** 角色维度的 key:`前缀` 直接接 `id`,中间不加分隔符。 */
  fun friendScoped(prefix: String, id: String): String = prefix + id
}

package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * 「文件默认路径」的纯逻辑:把用户给的一串路径收拾成一个**真的能写进去**的目录。
 *
 * 本应用申请了「所有文件访问权限」(见 [com.reimei.intersect.PermTask.AllFiles]),
 * 所以保存位置不必被限制在下载目录里 —— 用户在设置里指哪个文件夹,导出就直接写进去,
 * 不用每次导出都弹一遍系统选择器。
 *
 * 校验刻意做得严一点:路径写错了(拼错、指向一个文件、父目录不可写)必须在**设置的时候**
 * 就报出来,而不是等用户点了导出、打包完几十兆数据才发现写不进去。
 */
object OutputPath {

  /** 共享存储根(用户眼里的「内部存储」):目录浏览不越过它。 */
  fun root(): File {
    @Suppress("DEPRECATION")
    return Environment.getExternalStorageDirectory()
  }

  /**
   * 没设定过时的默认保存位置:共享存储根下的 `Download/intersect`。
   *
   * 为什么不直接用 `Download` 根目录:那是用户自己的下载文件夹,导出物和系统下载混在一起
   * 既难找又容易被误删。单独一个 `intersect` 子目录只装本应用的导出物。
   * 目录不存在时 [current] 会自动建出来 —— 在拿到「所有文件访问权限」之后才建得出来。
   */
  fun defaultDir(): File? = runCatching { defaultIn(root()) }.getOrNull()

  /** 默认目录的相对路径(共享存储根下):`Download/intersect`。 */
  const val DEFAULT_SUBDIR = "Download/intersect"

  /** [defaultDir] 的纯逻辑版本:给一个存储根就给出默认目录(不碰 Environment,便于单测)。 */
  internal fun defaultIn(root: File): File = File(File(root, "Download"), "intersect")

  /**
   * 目录此刻能不能写。
   *
   * 不能只看 [File.canWrite]:Android 11+ 的共享存储走 FUSE,目录的 unix 权限会直接拒掉
   * access(W_OK) —— Download 就是个典型,它归别的 uid 且 mode 是 0770,而「所有文件访问权限」
   * 不在 access() 这一层生效。结果是明明能写,canWrite() 却说不能。
   * 所以 canWrite() 说不能时,再真建一个临时文件试试。
   */
  fun canWrite(dir: File): Boolean {
    if (dir.canWrite()) return true
    if (!dir.isDirectory) return false
    return runCatching {
      File.createTempFile("intersect-write-check", ".tmp", dir).delete()
      true
    }.getOrDefault(false)
  }

  /**
   * 校验并规范化一条路径;成功给出的是目录的绝对路径。
   *
   * 失败时的 message 是直接给用户看的原因,不再二次包装。
   */
  fun resolve(raw: String): Result<File> {
    val text = raw.trim()
    if (text.isEmpty()) return fail("路径不能为空")
    // 含 NUL 的路径在 File 层面就会被系统截断,等于写到别的地方去了
    if (text.indexOf('\u0000') >= 0) return fail("路径里有不合法的字符")
    val file = File(text)
    if (!file.isAbsolute) {
      return fail("要写完整的绝对路径,比如 /storage/emulated/0/Download")
    }
    // canonical 会展开 .. 与符号链接:校验和真正写入必须是同一个目录
    val dir = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
    if (dir.parentFile == null) return fail("不能把整个存储根目录当成保存位置")
    if (dir.exists() && !dir.isDirectory) return fail("这个路径是一个文件,不是文件夹")
    if (!dir.isDirectory && !dir.mkdirs()) {
      return fail("无法创建这个文件夹:${dir.absolutePath}")
    }
    if (!canWrite(dir)) return fail("这个文件夹不可写:${dir.absolutePath}")
    return Result.success(dir)
  }

  /**
   * 在 [dir] 里写出一份文件,返回真正写成功的那个文件。
   *
   * 同名文件已经存在时插序号而不是覆盖:用户设的是固定目录,两次导出撞上同一个文件名
   * (比如同一秒内连点两次)时,旧备份还是留着更安全。
   *
   * @throws IllegalStateException 目录建不出来、写不进去或写完仍是空文件
   */
  fun write(dir: File, name: String, content: String): File {
    if (!dir.isDirectory && !dir.mkdirs()) error("无法创建保存文件夹:${dir.absolutePath}")
    val file = uniqueFile(dir, name)
    file.writeText(content, Charsets.UTF_8)
    // 写盘静默失败(空间满、目录被别的进程删了)时不能算成功,否则用户手上没有文件
    if (file.length() == 0L) error("写入后文件仍是空的")
    return file
  }

  /** 同名时依次试 `名字.json` / `名字-2.json` / `名字-3.json` ... */
  internal fun uniqueFile(dir: File, name: String): File {
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val extension = if (dot > 0) name.substring(dot) else ""
    var candidate = File(dir, name)
    var index = 2
    while (candidate.exists() && index < 1000) {
      candidate = File(dir, "$base-$index$extension")
      index++
    }
    return candidate
  }

  /**
   * 目录浏览里「上一级」能走到哪。
   *
   * 停在共享存储根:再往上就是 `/storage`(里面是网盘、SD 卡挂载点与别的应用目录),
   * 让用户在那里瞎逛既没意义,也容易把保存位置设到一个运行时根本不可写的挂载点。
   * 手动输入过的路径若在共享存储之外(如 SD 卡),照常按它的父目录走,只是不走到 `/`。
   */
  fun parentOf(dir: File): File? {
    val parent = dir.parentFile ?: return null
    // "/" 没有父目录,parentFile 为 null;这里再挡一次"/storage"这类顶层目录
    if (parent.parentFile == null) return null
    val rootPath = root().absolutePath
    val here = dir.absolutePath
    if (here.startsWith(rootPath) && !parent.absolutePath.startsWith(rootPath)) return null
    return parent
  }

  private fun fail(message: String): Result<File> =
    Result.failure(IllegalArgumentException(message))
}

/**
 * 用户设定的文件默认路径。空串表示「没设」—— 那时一律用 [OutputPath.defaultDir](`Download/intersect`)。
 *
 * 老用户已设定过的路径**原样保留**(不迁移、不重置):设定过的目录能写就继续用它,
 * 写不进去了才回落到新的默认目录。
 *
 * 与 [LangSetting] 一个套路:一个 prefs 文件、一个 Compose 状态,改完即落盘。
 * 状态是给界面用的:设置页右侧的当前值、备份页的说明行都读它,改完立刻重组。
 */
object OutputPathSetting {
  private const val PREFS = "output_path"
  private const val KEY_DIR = "dir"

  /** 设定的目录绝对路径;空串 = 未设定(导出照旧直接写进 Download)。 */
  var path by mutableStateOf("")
    private set

  private var prefs: SharedPreferences? = null

  /** 在主界面组合之前调用一次即可,重复调用无副作用。 */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.appPrefs(PREFS)
    prefs = p
    path = p.getString(KEY_DIR, "").orEmpty()
  }

  /**
   * 设定默认目录。返回 null 表示存好了,否则是给用户看的原因(路径不合法 / 不可写)。
   */
  fun set(context: Context, raw: String): String? =
    OutputPath.resolve(raw).fold(
      onSuccess = { dir ->
        path = dir.absolutePath
        prefsOf(context).edit().putString(KEY_DIR, dir.absolutePath).apply()
        null
      },
      onFailure = { it.message ?: "这个路径用不了" }
    )

  /** 清除设定:回到默认的 Download 目录。 */
  fun clear(context: Context) {
    path = ""
    prefsOf(context).edit().remove(KEY_DIR).apply()
  }

  /**
   * 此刻真的能写进去的保存目录。
   *
   * 设定过的目录优先;没设过、或设定过的目录此刻不可写(设定之后被删、权限被撤),
   * 一律回落到默认的 `Download/intersect`。两个都写不进去才返回 null,调用方再退回系统选择器。
   */
  fun current(context: Context): File? {
    init(context)
    val configured = path.takeIf { it.isNotEmpty() }?.let(::File)
    if (configured != null && configured.isDirectory && OutputPath.canWrite(configured)) {
      return configured
    }
    return ensureDefaultDir()
  }

  /**
   * P0 —— 把默认目录 `Download/intersect` 准备出来(不存在就建);建不出来或写不进去返回 null。
   *
   * 「首次优先申请 Download 目录授权」的落点:没授权时这里会返回 null,
   * 界面([com.reimei.intersect.ui.FilePathPage])据此提示去授权,而不是默默失败。
   */
  fun ensureDefaultDir(): File? {
    val fallback = OutputPath.defaultDir() ?: return null
    if (!fallback.isDirectory && !fallback.mkdirs()) return null
    return fallback.takeIf { OutputPath.canWrite(it) }
  }

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}

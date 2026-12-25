package com.changan.carctrl.ui

import com.changan.carctrl.SxLog

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 应用内更新：读取仓库里的 update/update.json → 比对 versionCode → 下载 APK 校验 sha256 → 交系统安装器。
 * 更新清单多源依次尝试（jsDelivr 优先，raw.githubusercontent 兜底），APK 走 GitHub Release 资产地址。
 */
object SxUpdater {
    private const val TAG = "sxupdate"
    private const val OWNER = "Sunchilly"
    private const val REPO = "Suixing-Key"
    private const val PREFS = "sx_update"

    /** 无需登录、可公开读取的清单地址，按顺序尝试（国内网络对境外域名常被重置，故带加速镜像） */
    val MANIFEST_URLS = listOf(
        // github.com 的 blob?raw=true 走网页路由回源，镜像层不做长缓存，发版后立刻可读
        "https://ghproxy.net/https://github.com/$OWNER/$REPO/blob/main/update/update.json?raw=true",
        "https://cdn.jsdelivr.net/gh/$OWNER/$REPO@main/update/update.json",
        "https://ghproxy.net/https://raw.githubusercontent.com/$OWNER/$REPO/main/update/update.json",
        "https://raw.githubusercontent.com/$OWNER/$REPO/main/update/update.json"
    )

    /** 安装包的加速前缀：直连失败时依次套用（GitHub Release 资产同样会被网络重置） */
    private val MIRRORS = listOf(
        "https://ghproxy.net/"
    )

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val sizeBytes: Long,
        val sha256: String,
        val notes: List<String>,
        val pageUrl: String
    )

    data class Result(val ok: Boolean, val info: Info?, val msg: String)

    fun currentCode(ctx: Context): Int = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).let {
            @Suppress("DEPRECATION") it.versionCode
        }
    }.getOrDefault(0)

    fun currentName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "-"
    }.getOrDefault("-")

    /** 拉清单并解析；阻塞调用，请放在 IO 线程。多源全取，取 versionCode 最大者（CDN 缓存可能导致某源滞后） */
    fun check(ctx: Context): Result {
        var lastErr = "网络不可用"
        var okCount = 0
        var best: Info? = null
        for (u in MANIFEST_URLS) {
            try {
                val txt = httpGet(u, 20000)
                val j = JSONObject(txt)
                val vc = j.optInt("versionCode", 0)
                if (vc <= 0) {
                    lastErr = "清单缺少 versionCode"
                    continue
                }
                val notes = ArrayList<String>()
                val arr = j.optJSONArray("notes") ?: JSONArray()
                for (i in 0 until arr.length()) notes.add(arr.optString(i))
                val info = Info(
                    versionCode = vc,
                    versionName = j.optString("versionName", "v$vc"),
                    apkUrl = j.optString("apkUrl", ""),
                    sizeBytes = j.optLong("sizeBytes", 0L),
                    sha256 = j.optString("sha256", "").lowercase(),
                    notes = notes,
                    pageUrl = j.optString("pageUrl", "https://github.com/$OWNER/$REPO/releases")
                )
                okCount++
                SxLog.i(TAG, "check ok src=$u vc=$vc name=${info.versionName} size=${info.sizeBytes}")
                if (best == null || info.versionCode > best!!.versionCode) best = info
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
                SxLog.w(TAG, "check fail src=$u : $lastErr")
            }
        }
        if (okCount == 0) return Result(false, null, lastErr)
        return Result(true, best, "")
    }

    fun isNewer(ctx: Context, info: Info): Boolean = info.versionCode > currentCode(ctx)

    /** 下载到 cacheDir/updates/app.apk，校验大小与 sha256；已存在且校验通过则直接复用 */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "app.apk")
        if (out.exists() && out.length() > 0 && (info.sha256.isEmpty() || sha256(out) == info.sha256)) {
            SxLog.i(TAG, "download reuse cache ${out.length()}")
            onProgress(100)
            return out
        }
        if (out.exists()) out.delete()
        require(info.apkUrl.isNotEmpty()) { "清单缺少 apkUrl" }
        val candidates = ArrayList<String>()
        candidates.add(info.apkUrl)
        for (m in MIRRORS) candidates.add(m + info.apkUrl)
        var lastErr: Exception? = null
        for (u in candidates) {
            try {
                fetchTo(u, out, info.sizeBytes, onProgress)
                lastErr = null
                break
            } catch (e: Exception) {
                lastErr = e
                SxLog.w(TAG, "download fail src=$u : ${e.message ?: e.javaClass.simpleName}")
                if (out.exists()) out.delete()
            }
        }
        if (lastErr != null) throw lastErr
        if (out.length() <= 0) throw IllegalStateException("下载内容为空")
        if (info.sizeBytes > 0 && out.length() != info.sizeBytes) {
            SxLog.w(TAG, "size mismatch got=${out.length()} want=${info.sizeBytes}")
        }
        if (info.sha256.isNotEmpty()) {
            val got = sha256(out)
            if (got != info.sha256) {
                out.delete()
                throw IllegalStateException("校验不通过（sha256 不一致）")
            }
        }
        SxLog.i(TAG, "download ok size=${out.length()} sha256=${info.sha256.ifEmpty { "skip" }}")
        onProgress(100)
        return out
    }

    /** 单次抓取到目标文件，边写边回调进度 */
    private fun fetchTo(url: String, out: File, sizeHint: Long, onProgress: (Int) -> Unit) {
        var conn: HttpURLConnection? = null
        try {
            conn = openFollowing(url, 30000)
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: sizeHint
            conn.inputStream.use { ins ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
    }

    /** 拉起系统安装器；未授予「安装未知应用」时先跳到授权页 */
    fun install(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            SxLog.i(TAG, "install need permission")
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            toast(ctx, "请允许「随行」安装应用，然后回来再点一次更新")
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(i)
        SxLog.i(TAG, "install launch ${apk.absolutePath}")
    }

    fun markChecked(ctx: Context, code: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("lastCheckAt", System.currentTimeMillis())
            .putInt("lastSeenCode", code).apply()
    }

    fun lastCheckAt(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("lastCheckAt", 0L)

    fun lastSeenCode(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("lastSeenCode", 0)

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        val sb = StringBuilder()
        for (b in md.digest()) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun httpGet(url: String, timeoutMs: Int): String {
        val c = openFollowing(url, timeoutMs)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** 手动跟随重定向（Release 资产会 302 到 CDN，跨域时默认不会自动跟随） */
    private fun openFollowing(rawUrl: String, timeoutMs: Int): HttpURLConnection {
        var cur = rawUrl
        var hop = 0
        while (true) {
            val c = (URL(cur).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Suixing-Updater")
                setRequestProperty("Accept", "*/*")
            }
            val code = c.responseCode
            if (code in 300..399 && hop < 5) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrEmpty()) throw IllegalStateException("重定向缺少 Location")
                cur = if (loc.startsWith("http")) loc else URL(URL(cur), loc).toString()
                hop++
                continue
            }
            if (code !in 200..299) {
                c.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            return c
        }
    }
}

/** 更新提示弹窗：版本号 + 更新说明 + 下载进度，确认后直接拉起安装器 */
@Composable
fun SxUpdateDialog(
    info: SxUpdater.Info,
    currentCode: Int,
    onDismiss: () -> Unit,
    onInstalled: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pct by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text("发现新版本 " + info.versionName, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column {
                Text(
                    "当前 " + SxUpdater.currentName(ctx) + "（" + currentCode + "） → " + info.versionName + "（" + info.versionCode + "）",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                info.notes.take(8).forEach { line ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                        Text("· ", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        Text(line, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (info.sizeBytes > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        String.format(java.util.Locale.CHINA, "安装包 %.1f MB", info.sizeBytes / 1048576.0),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (busy) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text("正在下载 $pct%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (failed.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(failed, fontSize = 11.sp, color = SxTokens.statusAccent)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    failed = ""
                    pct = 0
                    scope.launch {
                        try {
                            val apk = withContext(Dispatchers.IO) {
                                SxUpdater.download(ctx, info) { p -> pct = p }
                            }
                            SxUpdater.install(ctx, apk)
                            busy = false
                            onInstalled()
                        } catch (e: Exception) {
                            busy = false
                            failed = "下载失败：" + (e.message ?: e.javaClass.simpleName)
                        }
                    }
                }
            ) { Text(if (busy) "下载中…" else "下载并安装") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("以后再说") } }
    )
}

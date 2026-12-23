package com.example.ytdl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.delay
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** مدير التحميلات: قايمة مهام + قايمة انتظار + تشغيل أكتر من تحميل مع بعض */
object Downloader {

    enum class Status { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    data class TaskUi(
        val id: Long,
        val url: String,
        val title: String,
        val isVideo: Boolean,
        val quality: Int,
        val codec: Int,          // 0 = VP9 ، 1 = AV1 ، 2 = H.264
        val folder: String?,
        val status: Status = Status.QUEUED,
        val percent: Int = 0,
        val eta: String = "",
        val message: String = "في الانتظار",
        val stopping: Boolean = false,
        val totalBytes: Long = 0,
        val speedBps: Long = 0
    )

    data class Summary(
        val running: Int,
        val queued: Int,
        val percent: Int,
        val title: String,
        val totalBytes: Long = 0,
        val downloadedBytes: Long = 0,
        val speedBps: Long = 0
    )

    val videoHeights = listOf(2160, 1440, 1080, 720, 480, 360, 144)

    /** بتتظبط من DownloadService */
    @Volatile
    var serviceActive = false

    private enum class Stop { PAUSE, CANCEL }

    private class Rt {
        @Volatile var stop: Stop? = null
        @Volatile var resume = false
        @Volatile var retries = 0
    }

    private const val MAX_RETRIES = 2

    /** مهام اتوقفت لوحدها لأن الواي فاي فصل (وهترجع لوحدها) */
    private val netPaused = ConcurrentHashMap.newKeySet<Long>()

    /** مهام هنعيد تشغيلها بعد ما نوقفها (لتطبيق حد سرعة جديد مثلًا) */
    private val restartAfterStop = ConcurrentHashMap.newKeySet<Long>()

    private val OUT_EXT = setOf("mp4", "mp3", "m4a", "webm", "mkv", "opus")
    private val DEST_RE = Regex("""\[(?:download|ExtractAudio)\] Destination: (.+)""")
    private val FMT_RE = Regex("""\.f\d+\z""")
    private val SIZE_RE = Regex("""of\s+~?([\d.]+\s*[KMG]i?B)""")
    private val SPEED_RE = Regex("""at\s+([\d.]+\s*[KMG]i?B)/s""")

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _tasks = MutableStateFlow<List<TaskUi>>(emptyList())
    val tasks: StateFlow<List<TaskUi>> = _tasks

    private val runtimes = ConcurrentHashMap<Long, Rt>()
    private val nextId = AtomicLong(1)
    private var sessionDone = 0

    fun init(ctx: Context) {
        app = ctx.applicationContext
        migrateOldPartials()
        val saved = QueueStore.load(app)
        if (saved.isNotEmpty()) {
            nextId.set(saved.maxOf { it.id } + 1)
            // اللي كان شغّال ولسه فيه ملف جزئي على الديسك: نعلّمه resume عشان يكمل من مكانه
            saved.forEach { t ->
                if (hasPartial(t.id)) runtimes.getOrPut(t.id) { Rt() }.resume = true
            }
            _tasks.value = saved
        }
        cleanupOrphanPartials()
        // أي تغيير في القايمة يتحفظ على الديسك (بنقلل الكتابة: لما الحالة أو كل 10% يتغيروا)
        scope.launch {
            tasks
                .map { list ->
                    list.filter {
                        it.status == Status.QUEUED || it.status == Status.PAUSED || it.status == Status.RUNNING
                    }.map { Triple(it.id, it.status, it.percent / 10) }
                }
                .distinctUntilChanged()
                .collect { withContext(Dispatchers.IO) { QueueStore.save(app, tasks.value) } }
        }
        registerNetworkWatcher()
        if (saved.isNotEmpty()) schedule()
    }

    // ==================== ملفات التحميل المؤقتة ====================

    /**
     * مجلد المهمة على الديسك. في noBackupFilesDir مش الكاش:
     * الكاش ممكن النظام يمسحه لو المساحة قلت، وساعتها التحميل الكبير كان بيبدأ من الأول.
     */
    private fun workDir(id: Long) = File(app.noBackupFilesDir, "dl/$id")

    /** هل فيه ملف جزئي نزل فعلًا (يعني ينفع نكمّل من مكانه)؟ */
    private fun hasPartial(id: Long): Boolean =
        workDir(id).listFiles()?.any { it.isFile && it.length() > 0 } == true

    /** نقل الملفات الجزئية اللي كانت بتتحفظ في الكاش في النسخ القديمة */
    private fun migrateOldPartials() {
        try {
            val old = File(app.cacheDir, "dl")
            if (!old.isDirectory) return
            val fresh = File(app.noBackupFilesDir, "dl")
            fresh.mkdirs()
            old.listFiles()?.forEach { src ->
                val dst = File(fresh, src.name)
                if (!dst.exists()) {
                    if (!src.renameTo(dst)) {
                        try {
                            src.copyRecursively(dst, overwrite = true)
                        } catch (_: Exception) {
                        }
                    }
                }
                if (dst.exists()) src.deleteRecursively()
            }
            old.deleteRecursively()
        } catch (_: Exception) {
        }
    }

    /** مسح أي ملفات جزئية ملهاش مهمة مفتوحة في القايمة */
    private fun cleanupOrphanPartials() {
        try {
            val root = File(app.noBackupFilesDir, "dl")
            val keep = _tasks.value.map { it.id.toString() }.toSet()
            root.listFiles()?.forEach { if (it.name !in keep) it.deleteRecursively() }
        } catch (_: Exception) {
        }
    }

    // ==================== الواي فاي فقط ====================

    /** true لو التحميل مسموح دلوقتي (الإعداد مقفول، أو الشبكة مش بباقة) */
    fun networkAllowed(): Boolean {
        if (!AppSettings.wifiOnly(app)) return true
        return try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (_: Exception) {
            true
        }
    }

    private fun registerNetworkWatcher() {
        try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onNetChanged()
                override fun onLost(network: Network) = onNetChanged()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onNetChanged()
            }
            cm.registerDefaultNetworkCallback(cb, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
        }
    }

    fun onNetChanged() {
        if (!::app.isInitialized) return
        if (networkAllowed()) {
            val ids = netPaused.toList()
            netPaused.clear()
            ids.forEach { resume(it) }
            schedule()
        } else {
            // الواي فاي فصل: نوقف اللي شغّال مؤقتًا، وهيكمل لوحده لما يرجع
            _tasks.value.filter { it.status == Status.RUNNING && !it.stopping }.forEach {
                netPaused.add(it.id)
                pause(it.id)
            }
            waitingForWifi()
        }
    }

    private fun waitingForWifi() {
        _tasks.update { list ->
            list.map {
                if (it.status == Status.QUEUED) it.copy(message = "📶 في انتظار الواي فاي") else it
            }
        }
    }

    fun summaryOf(list: List<TaskUi>): Summary {
        val run = list.filter { it.status == Status.RUNNING }
        val pct = if (run.isEmpty()) 0 else run.sumOf { it.percent } / run.size
        return Summary(
            run.size,
            list.count { it.status == Status.QUEUED },
            pct,
            run.firstOrNull()?.title ?: "",
            totalBytes = run.sumOf { it.totalBytes },
            downloadedBytes = run.sumOf { it.totalBytes * it.percent / 100 },
            speedBps = run.sumOf { it.speedBps }
        )
    }

    // ==================== إضافة مهام ====================

    fun enqueue(
        url: String, isVideo: Boolean, quality: Int, codec: Int,
        title: String? = null, folder: String? = null
    ) {
        enqueueAll(listOf(url to (title ?: url)), isVideo, quality, codec, folder)
    }

    fun enqueueAll(
        items: List<Pair<String, String>>,
        isVideo: Boolean, quality: Int, codec: Int, folder: String?
    ) {
        if (items.isEmpty()) return
        val newTasks = items.map { (u, t) ->
            TaskUi(nextId.getAndIncrement(), u, t, isVideo, quality, codec, folder)
        }
        _tasks.update { it + newTasks }
        schedule()
    }

    /** بيشغّل المهام اللي في الانتظار بحدود العدد المسموح (من الإعدادات) */
    fun schedule() {
        if (!networkAllowed()) {
            waitingForWifi()
            return
        }
        val max = AppSettings.maxConcurrent(app)
        var running = _tasks.value.count { it.status == Status.RUNNING }
        for (t in _tasks.value) {
            if (running >= max) break
            if (t.status == Status.QUEUED) {
                startTask(t.id)
                running++
            }
        }
    }

    // ==================== التحكم ====================

    private fun find(id: Long): TaskUi? = _tasks.value.firstOrNull { it.id == id }

    private fun upd(id: Long, f: (TaskUi) -> TaskUi) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    private fun removeTask(id: Long) {
        _tasks.update { list -> list.filter { it.id != id } }
    }

    private fun procId(id: Long) = "ytdl-$id"

    fun pause(id: Long) {
        restartAfterStop.remove(id)
        pauseInternal(id)
    }

    private fun pauseInternal(id: Long) {
        val t = find(id) ?: return
        when (t.status) {
            Status.RUNNING -> {
                val rt = runtimes[id] ?: return
                if (rt.stop != null) return
                rt.stop = Stop.PAUSE
                upd(id) { it.copy(stopping = true, message = "جاري الإيقاف المؤقت...") }
                YoutubeDL.getInstance().destroyProcessById(procId(id))
            }
            Status.QUEUED -> upd(id) { it.copy(status = Status.PAUSED, message = "متوقف مؤقتًا") }
            else -> {}
        }
    }

    fun resume(id: Long) {
        netPaused.remove(id)
        val t = find(id) ?: return
        if (t.status != Status.PAUSED) return
        upd(id) { it.copy(status = Status.QUEUED, message = "في الانتظار") }
        schedule()
    }

    fun cancel(id: Long) {
        val t = find(id) ?: return
        restartAfterStop.remove(id)
        if (t.status == Status.RUNNING) {
            val rt = runtimes[id] ?: return
            rt.stop = Stop.CANCEL
            upd(id) { it.copy(stopping = true, message = "جاري الإلغاء...") }
            YoutubeDL.getInstance().destroyProcessById(procId(id))
        } else {
            removeTask(id)
            runtimes.remove(id)
            workDir(id).deleteRecursively()
            schedule()
        }
    }

    fun remove(id: Long) {
        val t = find(id) ?: return
        if (t.status == Status.DONE || t.status == Status.FAILED) {
            removeTask(id)
            runtimes.remove(id)
            restartAfterStop.remove(id)
            workDir(id).deleteRecursively()
        }
    }

    fun retry(id: Long) {
        val t = find(id) ?: return
        if (t.status != Status.FAILED) return
        // لو فيه جزء نزل قبل كده، نكمّل منه بدل ما نبدأ من الصفر
        val keep = hasPartial(id)
        runtimes.getOrPut(id) { Rt() }.apply {
            resume = keep
            retries = 0
        }
        upd(id) {
            it.copy(
                status = Status.QUEUED,
                percent = if (keep) it.percent else 0,
                eta = "",
                speedBps = 0,
                message = if (keep) "هيكمّل من مكان ما وقف" else "في الانتظار"
            )
        }
        schedule()
    }

    /**
     * حد السرعة بيتقرأ وقت بدء التحميل، فلو المستخدم غيّره واحنا بنحمّل،
     * بنعيد تشغيل التحميلات الشغالة وهيا بتكمّل من مكانها (--continue).
     * بيرجّع عدد التحميلات اللي هتتأثر.
     */
    fun applySpeedLimitNow(): Int {
        val running = _tasks.value.filter { it.status == Status.RUNNING && !it.stopping }
        if (running.isEmpty()) return 0
        running.forEach { t ->
            restartAfterStop.add(t.id)
            pauseInternal(t.id)
        }
        return running.size
    }

    fun pauseAll() {
        _tasks.value.filter { it.status == Status.RUNNING || it.status == Status.QUEUED }
            .forEach { pause(it.id) }
    }

    fun resumeAll() {
        _tasks.value.filter { it.status == Status.PAUSED }.forEach { resume(it.id) }
    }

    fun cancelAll() {
        _tasks.value.filter { it.status != Status.DONE && it.status != Status.FAILED }
            .forEach { cancel(it.id) }
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.status != Status.DONE && it.status != Status.FAILED } }
    }

    // ==================== تنفيذ مهمة ====================

    /** بيحاول يشغّل خدمة التحميل. بيرجّع false لو أندرويد رفض (مثلًا التطبيق في الخلفية). */
    private fun ensureService(): Boolean {
        if (serviceActive) return true
        return try {
            ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
            true
        } catch (_: Exception) {
            false
        }
    }

    /** بيتنادى لما محرك التحميل يخلص تجهيز (أو يفشل) */
    fun onEngineReady() {
        if (!::app.isInitialized) return
        if (App.engineError != null) {
            _tasks.update { list ->
                list.map {
                    if (it.status == Status.QUEUED)
                        it.copy(status = Status.FAILED, message = "فشل: محرك التحميل مش متجهز — وصّل النت وافتح التطبيق تاني")
                    else it
                }
            }
            return
        }
        _tasks.update { list ->
            list.map {
                if (it.status == Status.QUEUED && it.message.startsWith("جاري تجهيز")) it.copy(message = "في الانتظار")
                else it
            }
        }
        schedule()
    }

    private fun startTask(id: Long) {
        // المحرك لسه بيجهز؟ منبدأش، والمهمة تفضل في الانتظار لحد ما يخلص
        if (!App.engineReady && App.engineError == null) {
            upd(id) { it.copy(status = Status.QUEUED, stopping = false, message = "جاري تجهيز محرك التحميل…") }
            return
        }
        if (App.engineError != null) {
            upd(id) {
                it.copy(
                    status = Status.FAILED, stopping = false,
                    message = "فشل: محرك التحميل مش متجهز — وصّل النت وافتح التطبيق تاني"
                )
            }
            Notifier.failed(app, find(id)?.title ?: "", "محرك التحميل مش متجهز")
            schedule()
            return
        }
        val rt = runtimes.getOrPut(id) { Rt() }
        rt.stop = null
        // مينفعش نبدأ تحميل من غير الخدمة: من غيرها أندرويد بيقتل العملية ويسكت التحميل
        if (!ensureService()) {
            upd(id) {
                it.copy(
                    status = Status.QUEUED,
                    stopping = false,
                    speedBps = 0,
                    message = "⏸ مستني — افتح التطبيق عشان يبدأ"
                )
            }
            return
        }
        upd(id) {
            it.copy(
                status = Status.RUNNING,
                stopping = false,
                message = if (rt.resume) "جاري الاستكمال..." else "جاري التحضير..."
            )
        }
        scope.launch { runTask(id, rt) }
    }

    private suspend fun runTask(id: Long, rt: Rt) {
        val t0 = find(id) ?: return
        val dir = workDir(id)
        try {
            if (!rt.resume) dir.deleteRecursively()
            dir.mkdirs()

            try {
                withContext(Dispatchers.IO) { runYtdlp(t0, dir, rt, noEmbed = false) }
            } catch (e: Exception) {
                // لو دمج الغلاف فشل، نجرّب تاني من غيره بدل ما التحميل يفشل
                if (rt.stop == null && !t0.isVideo && AppSettings.embedCover(app)) {
                    upd(id) { it.copy(message = "تعذّر دمج الغلاف، جاري المحاولة بدونه...") }
                    withContext(Dispatchers.IO) { runYtdlp(t0, dir, rt, noEmbed = true) }
                } else {
                    throw e
                }
            }

            if (rt.stop != null) {
                handleStopped(id, rt, dir)
                return
            }
            finishTask(id, t0, dir)
        } catch (e: Exception) {
            if (rt.stop != null) handleStopped(id, rt, dir) else failTask(id, dir, e, rt)
        } finally {
            schedule()
        }
    }

    private fun runYtdlp(t: TaskUi, dir: File, rt: Rt, noEmbed: Boolean) {
        val pid = procId(t.id)
        var lastUiAt = 0L
        var lastTitle = t.title
        var smoothSpeed = 0.0
        YoutubeDL.getInstance().execute(buildRequest(t, dir, noEmbed), pid) { p, eta, line ->
            // لو ضغطنا إيقاف/إلغاء قبل ما العملية تتسجّل، نكرر الإيقاف هنا
            if (rt.stop != null) YoutubeDL.getInstance().destroyProcessById(pid)
            val newTitle = titleFrom(line)
            val sizeB = SIZE_RE.find(line)?.let { sizeToBytes(it.groupValues[1]) }
            val speedB = SPEED_RE.find(line)?.let { sizeToBytes(it.groupValues[1]) }
            // متوسط متحرّك: سرعة yt-dlp بتتغير كل لحظة، فالرقم كان بيرعش 3 ميجا / 2 كيلو / 250 كيلو
            if (speedB != null && speedB > 0) {
                smoothSpeed = if (smoothSpeed <= 0.0) speedB.toDouble() else smoothSpeed * 0.7 + speedB * 0.3
            }
            val now = SystemClock.elapsedRealtime()
            val titleChanged = newTitle != null && newTitle != lastTitle
            // بنحدّث الشاشة ~3 مرات في الثانية بدل كل سطر (كل سطر كان بيرسم القايمة من الأول)
            if (!titleChanged && now - lastUiAt < 350) return@execute
            lastUiAt = now
            if (newTitle != null) lastTitle = newTitle
            val shown = if (speedB != null && speedB > 0) smoothSpeed.toLong() else null
            upd(t.id) { s ->
                s.copy(
                    title = newTitle ?: s.title,
                    percent = if (p >= 0) p.toInt() else s.percent,
                    eta = if (p >= 0) fmtEta(eta) else s.eta,
                    message = if (line.isNotBlank()) line.trim().take(100) else s.message,
                    totalBytes = sizeB ?: s.totalBytes,
                    speedBps = shown ?: s.speedBps
                )
            }
        }
    }

    private fun titleFrom(line: String): String? {
        val m = DEST_RE.find(line) ?: return null
        val name = File(m.groupValues[1].trim()).nameWithoutExtension.replace(FMT_RE, "")
        return name.takeIf { it.isNotBlank() }
    }

    private fun handleStopped(id: Long, rt: Rt, dir: File) {
        val reason = rt.stop
        rt.stop = null
        if (reason == Stop.PAUSE) {
            rt.resume = true
            // كان إيقاف مؤقت عشان نطبّق إعداد جديد؟ نرجّعه للانتظار فورًا (بيكمّل من مكانه)
            if (restartAfterStop.remove(id)) {
                upd(id) {
                    it.copy(status = Status.QUEUED, stopping = false, speedBps = 0, message = "في الانتظار")
                }
                return
            }
            upd(id) {
                it.copy(status = Status.PAUSED, stopping = false, speedBps = 0, message = "متوقف مؤقتًا")
            }
        } else {
            restartAfterStop.remove(id)
            removeTask(id)
            runtimes.remove(id)
            dir.deleteRecursively()
        }
    }

    private fun failTask(id: Long, dir: File, e: Exception, rt: Rt) {
        val raw = e.message.orEmpty()
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.contains("ERROR") }
            ?: raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: "حصل خطأ"
        val title = find(id)?.title ?: ""
        // إعادة محاولة تلقائية (بنحدّث yt-dlp مرة في أول فشل لأن غالبًا يوتيوب غيّر حاجة)
        // يوتيوب طلب تسجيل دخول؟ نعلّم الكوكيز إنها بايظة ونقول للمستخدم يعمل إيه
        val botCheck = Cookies.isBotCheck(raw)
        // حتى آخر عنصر في السلسلة ملاقاش حاجة: الفيديو نفسه مش بيوفر صيغة تنزيل
        val noFormat = Regex("(?i)requested format is not available|no video formats found|no formats found")
            .containsMatchIn(raw)
        if (botCheck) Cookies.markStale(app)
        // yt-dlp رفض محرك JavaScript؟ نجرب تاني من غيره بدل ما التحميل يفشل
        val jsRuntimeError = Regex("(?i)js runtime|javascript runtime|js challenge|jsc|quickjs|deno")
            .containsMatchIn(raw)
        val permanent = botCheck || Regex("(?i)private video|members-only|sign in to confirm your age|copyright|has been removed|unavailable|not available in your country")
            .containsMatchIn(raw)
        // الجزء اللي نزل مش صالح للاستكمال (الرابط اتغيّر أو السيرفر مش بيدعم الاستكمال):
        // ساعتها بس نمسحه ونبدأ من الأول
        if (jsRuntimeError && JsRuntime.disable()) {
            upd(id) { it.copy(status = Status.QUEUED, message = "بنجرب تاني من غير محرك JavaScript…") }
            scope.launch {
                delay(1500)
                schedule()
            }
            return
        }

        val badPartial = Regex("(?i)range not satisfiable|http error 416|unable to resume|content too short")
            .containsMatchIn(raw)
        if (badPartial) {
            dir.deleteRecursively()
            dir.mkdirs()
        }
        // أي فشل تاني (النت قطع، السيرفر قفل الاتصال، التطبيق اتقفل) بنكمّل بعده من نفس المكان
        val keep = !badPartial && hasPartial(id)
        rt.resume = keep
        if (AppSettings.autoRetry(app) && !permanent && rt.retries < MAX_RETRIES) {
            rt.retries++
            val n = rt.retries
            upd(id) {
                it.copy(
                    status = Status.RUNNING, stopping = false, eta = "", speedBps = 0,
                    percent = if (keep) it.percent else 0,
                    message = if (keep) "🔄 الاتصال اتقطع — بنكمّل من مكان ما وقف ($n/$MAX_RETRIES)"
                    else "🔄 فشل، إعادة المحاولة ($n/$MAX_RETRIES)..."
                )
            }
            scope.launch {
                // مفيش تحديث تلقائي للمحرك هنا: كان بيستبدل نسخة شغالة بنسخة مش شغالة على الجهاز
                delay(3000)
                val t = find(id)
                when {
                    t == null -> {}
                    rt.stop != null -> handleStopped(id, rt, dir)
                    else -> {
                        upd(id) { it.copy(status = Status.QUEUED, message = "في الانتظار") }
                        schedule()
                    }
                }
            }
            return
        }
        upd(id) {
            it.copy(
                status = Status.FAILED, stopping = false, eta = "", speedBps = 0,
                message = if (botCheck)
                    "يوتيوب طلب تسجيل دخول (كوكيز) — ظبط الكوكيز من الإعدادات والتحميل هيكمّل من مكانه"
                else if (noFormat)
                    "يوتيوب مش بيوفر صيغة تنزيل للفيديو ده — جرّب جودة تانية أو حدّث المحرك من الإعدادات"
                else "فشل: ${line.take(140)}" +
                    if (keep) "\nدوس «إعادة المحاولة» وهيكمّل من مكان ما وقف" else ""
            )
        }
        // بنسيب الملف الجزئي دايمًا إلا لو الفيديو نفسه مش متاح.
        // طلب تسجيل الدخول (كوكيز) مش سبب نمسح فيه اللي نزل: بنحتفظ بيه وبنكمّل لما الكوكيز تتظبط.
        val dropPartial = badPartial || (permanent && !botCheck)
        if (dropPartial) dir.deleteRecursively()
        Notifier.failed(app, title, line.take(120))
    }

    private suspend fun finishTask(id: Long, t: TaskUi, dir: File) {
        restartAfterStop.remove(id)
        val file = dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in OUT_EXT }
            ?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("مفيش ملف ناتج")

        val wantLyrics = !t.isVideo && AppSettings.lyrics(app)
        if (wantLyrics) upd(id) { it.copy(message = "جاري البحث عن كلمات الأغنية...") }
        val lrcText: String? =
            if (wantLyrics) withContext(Dispatchers.IO) { applyLyrics(dir, file) } else null

        upd(id) { it.copy(message = "جاري الحفظ في Downloads...") }
        val mime = mimeOf(file)
        val size = file.length()
        val uri = withContext(Dispatchers.IO) { saveToDownloads(file, mime, t.folder) }
        if (lrcText != null) {
            withContext(Dispatchers.IO) {
                try {
                    saveLrc(file.nameWithoutExtension, lrcText, t.folder)
                } catch (_: Exception) {
                }
            }
        }
        // الجودة الحقيقية اللي نزلت فعلًا (لو الفيديو نزل بأقل من اللي طلبه، نقول له)
        val probe = if (t.isVideo) withContext(Dispatchers.IO) { probeVideo(file) } else 0 to true
        val realH = probe.first
        val hasAudio = probe.second
        dir.deleteRecursively()

        History.add(app, HistoryItem(file.name, uri.toString(), mime, System.currentTimeMillis(), t.isVideo, size))
        if (Cookies.has(app)) Cookies.markWorking(app)

        val wantH = if (t.isVideo) videoHeights.getOrElse(t.quality) { 0 } else 0
        val qualityNote =
            if (t.isVideo && realH > 0 && wantH > 0 && realH != wantH)
                "  •  نزّلنا ${realH}p لأن ${wantH}p مش متاحة"
            else ""
        val audioNote = if (t.isVideo && !hasAudio) "  •  نزل من غير صوت (مفيش مسار صوتي متاح)" else ""
        val extra = (if (lrcText != null) "  •  🎤 كلمات" else "") + qualityNote + audioNote
        upd(id) {
            it.copy(
                status = Status.DONE, percent = 100, eta = "", title = file.nameWithoutExtension,
                message = "تم ✅  الحجم: ${formatSize(size)}$extra"
            )
        }
        runtimes.remove(id)

        sessionDone++
        val others = _tasks.value.any {
            it.id != id && (it.status == Status.RUNNING || it.status == Status.QUEUED)
        }
        Notifier.done(app, file.name, uri, mime, formatSize(size), alert = !others, total = if (!others) sessionDone else 0)
        if (!others) sessionDone = 0
    }

    /** ارتفاع الفيديو الحقيقي وهل فيه صوت، من الملف نفسه */
    private fun probeVideo(f: File): Pair<Int, Boolean> = try {
        val mmr = android.media.MediaMetadataRetriever()
        try {
            mmr.setDataSource(f.absolutePath)
            val h = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val a = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            h to a
        } finally {
            mmr.release()
        }
    } catch (_: Exception) {
        0 to true
    }

    /** بيجيب الكلمات ويدمجها في MP3، ويرجّع النص عشان يتحفظ كملف .lrc جنب الأغنية */
    private fun applyLyrics(dir: File, audio: File): String? {
        return try {
            val info = dir.listFiles()?.firstOrNull { it.name.endsWith(".info.json") } ?: return null
            val o = JSONObject(info.readText())
            val res = LyricsFetcher.find(
                title = o.str("title") ?: audio.nameWithoutExtension,
                artist = o.str("artist"),
                track = o.str("track"),
                uploader = o.str("uploader") ?: o.str("channel"),
                duration = o.optDouble("duration", Double.NaN)
            ) ?: return null
            if (audio.extension.equals("mp3", ignoreCase = true)) {
                res.plain?.let {
                    try {
                        Id3.writeLyrics(audio, it)
                    } catch (_: Exception) {
                    }
                }
            }
            res.synced ?: res.plain
        } catch (_: Exception) {
            null
        }
    }

    // ==================== بناء أمر yt-dlp ====================

    private fun buildRequest(t: TaskUi, dir: File, noEmbed: Boolean): YoutubeDLRequest {
        val req = YoutubeDLRequest(t.url)
        req.addOption("--no-playlist")
        req.addOption("--continue")
        req.addOption("--no-mtime")
        req.addOption("-o", dir.absolutePath + "/%(title).80s.%(ext)s")

        val limit = AppSettings.speedLimit(app)
        if (limit != null) {
            req.addOption("--limit-rate", limit)
            // yt-dlp بيطبّق الحد على كل جزء لوحده، فاتصال واحد بس عشان الحد يتحترم
            req.addOption("--concurrent-fragments", "1")
        } else {
            // من غير حد: أكتر من اتصال = سرعة أعلى وأثبت
            // (يوتيوب بيخنق الاتصال الواحد، فالسرعة كانت بتقع من 3 ميجا لـ2 كيلو)
            req.addOption("--concurrent-fragments", "4")
        }
        // كوكيز يوتيوب: من غيرها يوتيوب بيطلب "تأكيد إنك مش بوت" على فيديوهات كتير
        Cookies.pathOrNull(app)?.let { req.addOption("--cookies", it) }
        // محرك JavaScript جوه التطبيق (quickjs) لحل تحديات يوتيوب
        JsRuntime.path(app)?.let { req.addOption("--js-runtimes", "quickjs:$it") }

        // لو السرعة فضلت تحت 20 كيلو/ث 3 ثواني، نعتبرها تخنيق ونطلب رابط جديد ونكمّل
        // (20K مش 50K عشان مع 4 اتصالات سرعة كل اتصال بتبقى أقل من الإجمالي)
        req.addOption("--throttled-rate", "20K")

        if (t.isVideo) {
            val h = videoHeights[t.quality]
            // 2K وأعلى متاحة على يوتيوب بـ VP9/AV1 فقط، فنتجاهل اختيار H.264 هنا
            val codec = if (h > 1080 && t.codec == 2) 0 else t.codec
            // سلسلة احتياطية: اختيار الجودة مينفعش يكون هو سبب فشل التحميل
            // 1) نفس المقاس بالظبط  2) نفس المقاس أو أقل بأي ترميز  3) أقرب مقاس موجود  4) أي حاجة متاحة
            // (الترتيب بالظبط اللي اتطلب: "Requested format is not available" مش يتكرر تاني)
            req.addOption(
                "-f",
                "bv*[height=$h]+ba/b[height=$h]" +
                    "/bv*[height<=$h]+ba/b[height<=$h]" +
                    "/bv*+ba/b/bv*"
            )
            when (codec) {
                0 -> {
                    req.addOption("-S", "res:$h,fps,vcodec:vp9")
                    req.addOption("--merge-output-format", "webm/mkv")
                }
                1 -> {
                    req.addOption("-S", "res:$h,fps,vcodec:av01")
                    req.addOption("--merge-output-format", "webm/mkv")
                }
                else -> {
                    req.addOption("-S", "res:$h,fps,vcodec:h264,acodec:aac")
                    req.addOption("--merge-output-format", "mp4/mkv")
                }
            }
        } else {
            req.addOption("-x")
            when (t.quality) {
                // نفس القاعدة: أي حاجة فيها صوت، وبعدها أي حاجة خالص
                0 -> { req.addOption("-f", "ba/b/best"); req.addOption("--audio-format", "mp3"); req.addOption("--audio-quality", "320K") }
                1 -> { req.addOption("-f", "ba/b/best"); req.addOption("--audio-format", "mp3"); req.addOption("--audio-quality", "192K") }
                2 -> { req.addOption("-f", "ba/b/best"); req.addOption("--audio-format", "mp3"); req.addOption("--audio-quality", "128K") }
                else -> { req.addOption("-f", "ba[ext=m4a]/ba/b/best"); req.addOption("--audio-format", "m4a") }
            }
            if (AppSettings.embedMeta(app)) req.addOption("--embed-metadata")
            if (AppSettings.embedCover(app) && !noEmbed) {
                req.addOption("--embed-thumbnail")
                req.addOption("--convert-thumbnails", "jpg")
            }
            if (AppSettings.lyrics(app)) req.addOption("--write-info-json")
        }
        return req
    }

    // ==================== الحفظ ====================

    private fun mimeOf(file: File) = when (file.extension.lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "opus" -> "audio/ogg"
        else -> "application/octet-stream"
    }

    private fun relPath(folder: String?): String {
        val sub = if (folder.isNullOrBlank()) "" else "/$folder"
        return Environment.DIRECTORY_DOWNLOADS + "/YTDL" + sub
    }

    /** بيرجّع فولدر الحفظ اللي اختاره المستخدم (وفولدر فرعي لو في)، أو null لو مفيش */
    private fun customDir(folder: String?): DocumentFile? {
        val tree = AppSettings.saveTree(app) ?: return null
        return try {
            var dir = DocumentFile.fromTreeUri(app, Uri.parse(tree)) ?: return null
            if (!dir.canWrite()) return null
            if (!folder.isNullOrBlank()) {
                dir = dir.findFile(folder)?.takeIf { it.isDirectory } ?: dir.createDirectory(folder) ?: dir
            }
            dir
        } catch (_: Exception) {
            null
        }
    }

    private fun saveToDownloads(file: File, mime: String, folder: String?): Uri {
        customDir(folder)?.let { dir ->
            val doc = dir.createFile(mime, file.name)
                ?: throw IllegalStateException("فشل إنشاء الملف في الفولدر المختار")
            app.contentResolver.openOutputStream(doc.uri)!!.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            return doc.uri
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath(folder))
        }
        val resolver = app.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("فشل إنشاء الملف")
        resolver.openOutputStream(uri)!!.use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
        return uri
    }

    private fun saveLrc(baseName: String, text: String, folder: String?) {
        customDir(folder)?.let { dir ->
            val doc = dir.createFile("application/octet-stream", "$baseName.lrc") ?: return
            app.contentResolver.openOutputStream(doc.uri)!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            return
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$baseName.lrc")
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, relPath(folder))
        }
        val resolver = app.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun fmtEta(sec: Long): String =
        if (sec < 0) "--:--" else "%d:%02d".format(sec / 60, sec % 60)

    /** بيحوّل نص زي "123.4MiB" لبايتات */
    private fun sizeToBytes(text: String): Long? {
        val m = Regex("""([\d.]+)\s*([KMG]i?B|B)""").find(text.trim()) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2]) {
            "KiB" -> 1024.0
            "MiB" -> 1024.0 * 1024
            "GiB" -> 1024.0 * 1024 * 1024
            "KB" -> 1000.0
            "MB" -> 1000.0 * 1000
            "GB" -> 1000.0 * 1000 * 1000
            else -> 1.0
        }
        return (v * mult).toLong()
    }
}

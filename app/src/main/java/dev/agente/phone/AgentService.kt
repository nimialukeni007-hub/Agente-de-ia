package dev.agente.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import java.text.Normalizer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max

/** Um elemento visível no ecrã (botão, campo, texto...), com o centro em pixels reais. */
class UiEl(val kind: String, val label: String, val cx: Int, val cy: Int, val state: String)

/**
 * Os "olhos e mãos" do agente: captura o ecrã, lê os elementos, toca, desliza, escreve e abre apps.
 * Corre como Serviço de Acessibilidade, por isso funciona por cima de qualquer app.
 */
class AgentService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentService? = null

        private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
        private val history = ArrayList<String>()

        fun addListener(l: (String) -> Unit) {
            listeners.addIfAbsent(l)
        }

        fun removeListener(l: (String) -> Unit) {
            listeners.remove(l)
        }

        fun historyText(): String = synchronized(history) { history.joinToString("\n") }

        fun historyList(): List<String> = synchronized(history) { ArrayList(history) }

        fun log(msg: String) {
            synchronized(history) {
                history.add(msg)
                if (history.size > 400) history.removeAt(0)
            }
            listeners.forEach { it(msg) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var worker: Thread? = null
    private var overlay: Button? = null
    private var hud: AgentHud? = null
    private var lastShotAt = 0L

    @Volatile
    var lastEls: List<UiEl> = emptyList()

    @Volatile
    var stopRequested = false

    override fun onServiceConnected() {
        instance = this
        // Inclui também vistas que o Android não marca como "importantes" (mais elementos legíveis)
        val info = serviceInfo
        if (info != null) {
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            serviceInfo = info
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        stopRequested = true
        instance = null
        super.onDestroy()
    }

    fun isRunning(): Boolean = worker?.isAlive == true

    fun stop() {
        stopRequested = true
    }

    fun start(task: String, apiKey: String, model: String) {
        if (isRunning()) {
            log("Já há uma tarefa a correr.")
            return
        }
        stopRequested = false
        showOverlay()
        worker = thread(name = "agent") {
            try {
                PhoneAgent(this@AgentService, apiKey, model).run(task)
            } catch (e: Exception) {
                log("Erro: ${e.message}")
            } finally {
                say("Terminado")
                main.postDelayed({ hideOverlay() }, 1200)
                log("Fim.")
            }
        }
    }

    // ---------- Camada visual e botão PARAR ----------

    private fun showOverlay() {
        main.post {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            if (hud == null) {
                val h = AgentHud(this)
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                )
                try {
                    wm.addView(h, lp)
                    hud = h
                } catch (e: Exception) {
                    log("Aviso: não consegui mostrar o cursor (${e.message})")
                }
            }
            if (overlay == null) {
                val btn = Button(this).apply {
                    text = "PARAR"
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    isAllCaps = false
                    background = GradientDrawable().apply {
                        setColor(0xE6D32F2F.toInt())
                        cornerRadius = 60f
                    }
                    setOnClickListener { stopRequested = true }
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
                try {
                    wm.addView(btn, lp)
                    overlay = btn
                } catch (e: Exception) {
                    log("Aviso: não consegui mostrar o botão PARAR (${e.message})")
                }
            }
        }
    }

    private fun hideOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        hud?.let {
            it.shutdown()
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        hud = null
        overlay?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlay = null
    }

    /** Mostra uma frase curta na etiqueta do topo do ecrã. */
    fun say(text: String) {
        main.post { hud?.setLabel(text) }
    }

    private fun glide(x: Float, y: Float, ms: Long) {
        val latch = CountDownLatch(1)
        main.post {
            val h = hud
            if (h == null) latch.countDown() else h.glideTo(x, y, ms) { latch.countDown() }
        }
        latch.await(ms + 800, TimeUnit.MILLISECONDS)
    }

    // ---------- Ver ----------

    /** Devolve uma captura do ecrã inteiro, ou null se falhar. */
    fun screenshot(): Bitmap? {
        repeat(3) {
            // O Android limita as capturas a cerca de 1 por segundo
            val wait = 1100 - (System.currentTimeMillis() - lastShotAt)
            if (wait > 0) Thread.sleep(wait)
            lastShotAt = System.currentTimeMillis()

            val latch = CountDownLatch(1)
            var bmp: Bitmap? = null
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                        result.hardwareBuffer.close()
                    } catch (_: Exception) {
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) {
                    latch.countDown()
                }
            })
            latch.await(6, TimeUnit.SECONDS)
            if (bmp != null) return bmp
        }
        return null
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString() ?: "?"

    private fun gatherText(n: AccessibilityNodeInfo, sb: StringBuilder, depth: Int) {
        if (depth > 4 || sb.length > 60) return
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = c.text?.toString()?.trim().orEmpty()
            val d = c.contentDescription?.toString()?.trim().orEmpty()
            val s = if (t.isNotEmpty()) t else d
            if (s.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append(" / ")
                sb.append(s)
            }
            gatherText(c, sb, depth + 1)
        }
    }

    /** Lista os elementos visíveis e úteis do ecrã (para o modelo tocar com precisão). */
    fun snapshotUi(maxItems: Int = 70): List<UiEl> {
        val root = rootInActiveWindow
        if (root == null) {
            lastEls = emptyList()
            return lastEls
        }
        val dm = resources.displayMetrics
        val out = ArrayList<UiEl>()
        val r = Rect()

        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || out.size >= maxItems || depth > 40) return
            if (n.isVisibleToUser) {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                var label = if (t.isNotEmpty()) t else d
                if (label.isEmpty() && (n.isClickable || n.isEditable)) {
                    val sb = StringBuilder()
                    gatherText(n, sb, 0)
                    label = sb.toString().trim()
                }
                if (label.isEmpty() && n.isEditable) {
                    label = n.hintText?.toString()?.trim().orEmpty()
                }
                val interactive = n.isClickable || n.isEditable || n.isCheckable || n.isScrollable
                if (interactive || label.isNotEmpty()) {
                    n.getBoundsInScreen(r)
                    val onScreen = r.width() > 1 && r.height() > 1 && r.right > 0 && r.bottom > 0 &&
                        r.left < dm.widthPixels && r.top < dm.heightPixels
                    if (onScreen) {
                        val kind = when {
                            n.isEditable -> "field"
                            n.isCheckable -> "checkbox"
                            n.isClickable -> "button"
                            n.isScrollable -> "scrollable"
                            else -> "text"
                        }
                        val dup = kind == "text" && out.any { it.label == label }
                        if (!dup) {
                            val st = StringBuilder()
                            if (n.isChecked) st.append("checked ")
                            if (n.isFocused) st.append("focused ")
                            if (!n.isEnabled) st.append("disabled ")
                            out.add(
                                UiEl(
                                    kind,
                                    label.take(60).replace("\n", " "),
                                    r.centerX().coerceIn(0, dm.widthPixels),
                                    r.centerY().coerceIn(0, dm.heightPixels),
                                    st.toString().trim()
                                )
                            )
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }

        walk(root, 0)
        lastEls = out
        return out
    }

    fun elementCenter(i: Int): Pair<Float, Float>? {
        val e = lastEls.getOrNull(i) ?: return null
        return Pair(e.cx.toFloat(), e.cy.toFloat())
    }

    fun elementLabel(i: Int): String? = lastEls.getOrNull(i)?.label

    /** Todo o texto visível no ecrã, para o modelo ler conteúdo longo. */
    fun readScreenText(max: Int): String {
        val root = rootInActiveWindow ?: return "(não consegui ler o ecrã)"
        val sb = StringBuilder()

        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || sb.length >= max || depth > 40) return
            if (n.isVisibleToUser) {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                val s = if (t.isNotEmpty()) t else d
                if (s.isNotEmpty()) sb.append(s).append('\n')
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }

        walk(root, 0)
        return if (sb.isEmpty()) "(sem texto legível)" else sb.toString().take(max)
    }

    // ---------- Agir ----------

    private fun gesture(path: Path, durationMs: Long): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, max(1L, durationMs)))
            .build()
        val started = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!started) return false
        latch.await(durationMs / 1000 + 5, TimeUnit.SECONDS)
        return ok
    }

    fun tap(x: Float, y: Float, durationMs: Long = 60): Boolean {
        glide(x, y, 320)
        main.post { hud?.ripple() }
        val p = Path().apply { moveTo(x, y) }
        return gesture(p, durationMs)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        glide(x1, y1, 300)
        // O cursor acompanha o dedo durante o deslize
        main.post { hud?.glideTo(x2, y2, durationMs) { } }
        val p = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return gesture(p, durationMs)
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    private fun findEditable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.isEditable) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findEditable(c)?.let { return it }
        }
        return null
    }

    private fun editableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        return if (focused != null && focused.isEditable) focused else findEditable(root)
    }

    fun typeText(text: String, replace: Boolean): Boolean {
        val node = editableNode() ?: return false
        val current = if (replace || node.isShowingHintText) "" else (node.text?.toString() ?: "")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, current + text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun pressEnter(): Boolean {
        val node = editableNode() ?: return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()

    fun openApp(name: String): String {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val q = norm(name)
        if (q.isEmpty()) return "falhou: nome vazio"

        fun label(r: ResolveInfo): String = norm(r.loadLabel(pm).toString())

        val match = apps.firstOrNull { label(it) == q }
            ?: apps.firstOrNull { label(it).startsWith(q) }
            ?: apps.firstOrNull { label(it).contains(q) }
            ?: apps.firstOrNull { norm(it.activityInfo.packageName).contains(q.replace(" ", "")) }
        if (match == null) {
            val names = apps.map { it.loadLabel(pm).toString() }.distinct().sorted().take(60).joinToString(", ")
            return "App '$name' não encontrada. Apps instaladas: $names"
        }
        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "falhou: não consegui abrir '$name'."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return "ok: abri ${match.loadLabel(pm)}"
    }

    fun openUrl(url: String): String {
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            "ok"
        } catch (e: Exception) {
            "falhou: ${e.message}"
        }
    }
}

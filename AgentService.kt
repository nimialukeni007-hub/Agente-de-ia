package dev.agente.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * Os "olhos e mãos" do agente: tira capturas de ecrã, toca, desliza, escreve e abre apps.
 * Corre como Serviço de Acessibilidade, por isso funciona por cima de qualquer app.
 */
class AgentService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentService? = null

        private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
        private val history = ArrayList<String>()

        fun addListener(l: (String) -> Unit) {
            listeners.add(l)
        }

        fun removeListener(l: (String) -> Unit) {
            listeners.remove(l)
        }

        fun historyText(): String = synchronized(history) { history.joinToString("\n") }

        fun log(msg: String) {
            synchronized(history) {
                history.add(msg)
                if (history.size > 300) history.removeAt(0)
            }
            listeners.forEach { it(msg) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var worker: Thread? = null
    private var overlay: Button? = null

    @Volatile
    var stopRequested = false

    override fun onServiceConnected() {
        instance = this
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
                log("❌ Erro: ${e.message}")
            } finally {
                hideOverlay()
                log("— fim —")
            }
        }
    }

    // ---------- Botão PARAR flutuante (não precisa de permissão extra) ----------

    private fun showOverlay() {
        main.post {
            if (overlay != null) return@post
            val btn = Button(this).apply {
                text = "■ PARAR"
                setTextColor(Color.WHITE)
                setBackgroundColor(0xDDD32F2F.toInt())
                textSize = 12f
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
                (getSystemService(WINDOW_SERVICE) as WindowManager).addView(btn, lp)
                overlay = btn
            } catch (e: Exception) {
                log("Aviso: não consegui mostrar o botão PARAR (${e.message})")
            }
        }
    }

    private fun hideOverlay() {
        main.post {
            overlay?.let {
                try {
                    (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
                } catch (_: Exception) {
                }
            }
            overlay = null
        }
    }

    // ---------- Ver ----------

    /** Devolve uma captura do ecrã inteiro, ou null se falhar. */
    fun screenshot(): Bitmap? {
        repeat(2) { attempt ->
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
            if (attempt == 0) Thread.sleep(1100) // o Android limita 1 captura por segundo
        }
        return null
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
        val p = Path().apply { moveTo(x, y) }
        return gesture(p, durationMs)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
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

    fun openApp(name: String): String {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val q = name.trim().lowercase()
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: return "App '$name' não encontrada. Tenta voltar ao ecrã inicial e procurar o ícone."
        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "Não consegui abrir '$name'."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return "Abri ${match.loadLabel(pm)}."
    }
}

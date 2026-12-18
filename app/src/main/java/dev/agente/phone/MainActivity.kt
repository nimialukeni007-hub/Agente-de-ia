package dev.agente.phone

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val bg = 0xFF0F0F12.toInt()
    private val card = 0xFF1A1A1F.toInt()
    private val stroke = 0xFF2C2C34.toInt()
    private val ink = 0xFFECECF1.toInt()
    private val muted = 0xFF8E8E99.toInt()
    private val accent = 0xFFE8743B.toInt()
    private val green = 0xFF4CAF7A.toInt()
    private val red = 0xFFEF5350.toInt()
    private val blue = 0xFF7AA2F7.toInt()
    private val yellow = 0xFFE0AF68.toInt()

    private var dp = 1f
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView

    private val listener: (String) -> Unit = { line ->
        runOnUiThread { appendLine(line) }
    }

    private fun colorFor(l: String): Int = when {
        l.startsWith("Tarefa:") -> accent
        l.startsWith("Ação") -> blue
        l.startsWith("Erro") || l.startsWith("Aviso") -> red
        l.startsWith("Concluído") -> green
        l.startsWith("Parado") || l.startsWith("Fim") -> yellow
        else -> ink
    }

    private fun appendLine(line: String) {
        val s = SpannableString(line + "\n")
        s.setSpan(ForegroundColorSpan(colorFor(line)), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        logView.append(s)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun box(fill: Int, strokeColor: Int = 0, radius: Float = 14f): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius * dp
            if (strokeColor != 0) setStroke(maxOf(1, (1 * dp).toInt()), strokeColor)
        }

    private fun lp(top: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams =
        if (weight > 0f) {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
                .apply { topMargin = (top * dp).toInt() }
        } else {
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (top * dp).toInt() }
        }

    private fun field(hintText: String, value: String, secret: Boolean = false, lines: Int = 1): EditText {
        val pad = (14 * dp).toInt()
        return EditText(this).apply {
            hint = hintText
            setHintTextColor(muted)
            setTextColor(ink)
            setText(value)
            textSize = 15f
            background = box(card, stroke, 12f)
            setPadding(pad, pad, pad, pad)
            if (lines == 1) {
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or
                    (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
            } else {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = lines
                maxLines = 10
                gravity = Gravity.TOP or Gravity.START
            }
            textCursorDrawable = GradientDrawable().apply {
                setColor(Color.WHITE)
                setSize((2 * dp).toInt(), (22 * dp).toInt())
            }
        }
    }

    private fun button(label: String, primary: Boolean, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else ink)
            background = box(if (primary) accent else card, if (primary) 0 else stroke, 14f)
            stateListAnimator = null
            minHeight = (48 * dp).toInt()
            setOnClickListener { action() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }

        // Cabeçalho
        val title = TextView(this).apply {
            text = "Agente"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(muted)
        }
        val sub = TextView(this).apply {
            text = "Dá uma tarefa e eu trabalho no teu telemóvel."
            textSize = 13f
            setTextColor(muted)
        }

        val apiKey = field(
            "Chave da API (xai-... Grok, gsk_... Groq, sk-ant-... Claude)",
            prefs.getString("key", "") ?: "", secret = true
        )
        val model = field("Modelo (vazio = automático)", prefs.getString("model", "") ?: "")
        val task = field("O que queres que eu faça? Podes escrever um pedido longo.", prefs.getString("task", "") ?: "", lines = 5)

        val btnA11y = button("Ativar o serviço de acessibilidade", false) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val btnStart = button("Iniciar tarefa", true) {
            val svc = AgentService.instance
            if (svc == null) {
                Toast.makeText(this, "Ativa primeiro o serviço de acessibilidade.", Toast.LENGTH_LONG).show()
            } else {
                val k = apiKey.text.toString().trim()
                val t = task.text.toString().trim()
                if (k.isEmpty() || t.isEmpty()) {
                    Toast.makeText(this, "Preenche a chave da API e a tarefa.", Toast.LENGTH_SHORT).show()
                } else {
                    val m = model.text.toString().trim()
                    prefs.edit().putString("key", k).putString("model", m).putString("task", t).apply()
                    svc.start(t, k, m)
                    moveTaskToBack(true) // sai do caminho para o agente ver o ecrã
                }
            }
        }
        val btnStop = button("Parar", false) { AgentService.instance?.stop() }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnStart, lp(0, 2f))
            addView(btnStop, lp(0, 1f).apply { leftMargin = (10 * dp).toInt() })
        }

        val logLabel = TextView(this).apply {
            text = "Registo"
            textSize = 13f
            setTextColor(muted)
        }
        logView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(ink)
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        scroll = ScrollView(this).apply {
            background = box(card, stroke, 12f)
            addView(logView)
        }

        root.addView(title)
        root.addView(status, lp(2))
        root.addView(sub, lp(2))
        root.addView(btnA11y, lp(14))
        root.addView(apiKey, lp(10))
        root.addView(model, lp(8))
        root.addView(task, lp(8))
        root.addView(buttons, lp(12))
        root.addView(logLabel, lp(14))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = (6 * dp).toInt() })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val on = AgentService.instance != null
        status.text = if (on) "Acessibilidade ativa" else "Acessibilidade desligada"
        status.setTextColor(if (on) green else red)
        logView.text = ""
        AgentService.historyList().forEach { appendLine(it) }
        AgentService.addListener(listener)
    }

    override fun onPause() {
        AgentService.removeListener(listener)
        super.onPause()
    }
}

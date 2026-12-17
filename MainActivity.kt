package dev.agente.phone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView

    private val listener: (String) -> Unit = { line ->
        runOnUiThread {
            logView.append(line + "\n")
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            fitsSystemWindows = true
        }

        fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine()
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val apiKey = field("Chave da API (xai-... Grok, gsk_... Groq, sk-ant-... Claude)", prefs.getString("key", "") ?: "", secret = true)
        val model = field("Modelo (vazio = automático)", prefs.getString("model", "") ?: "")
        val task = EditText(this).apply {
            hint = "O que queres que eu faça no telemóvel?"
            setText(prefs.getString("task", "") ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }

        status = TextView(this).apply { textSize = 14f }

        val btnA11y = Button(this).apply {
            text = "1. Ativar o serviço de acessibilidade"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val btnStart = Button(this).apply {
            text = "2. Iniciar tarefa"
            setOnClickListener {
                val svc = AgentService.instance
                if (svc == null) {
                    Toast.makeText(this@MainActivity, "Ativa primeiro o serviço de acessibilidade.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val k = apiKey.text.toString().trim()
                val t = task.text.toString().trim()
                if (k.isEmpty() || t.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Preenche a chave da API e a tarefa.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val m = model.text.toString().trim()
                prefs.edit().putString("key", k).putString("model", m).putString("task", t).apply()
                svc.start(t, k, m)
                moveTaskToBack(true) // sai do caminho para o agente ver o ecrã
            }
        }
        val btnStop = Button(this).apply {
            text = "Parar"
            setOnClickListener { AgentService.instance?.stop() }
        }

        logView = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
            text = AgentService.historyText() + "\n"
        }
        scroll = ScrollView(this).apply { addView(logView) }

        root.addView(status)
        root.addView(btnA11y)
        root.addView(apiKey)
        root.addView(model)
        root.addView(task)
        root.addView(btnStart)
        root.addView(btnStop)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        status.text = if (AgentService.instance != null) "✅ Acessibilidade ativa" else "⚠ Acessibilidade desligada"
        AgentService.addListener(listener)
    }

    override fun onPause() {
        AgentService.removeListener(listener)
        super.onPause()
    }
}

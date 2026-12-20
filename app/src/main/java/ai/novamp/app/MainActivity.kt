package ai.novamp.app

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * First Android UI shell.
 *
 * This screen intentionally reports unavailable capabilities honestly. It does
 * not start a model, open a network listener, or claim that inference works.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
            setBackgroundColor(0xFFF5F7FB.toInt())
        }

        val title = TextView(this).apply {
            text = "Novamp AI"
            textSize = 30f
            setTextColor(0xFF17243A.toInt())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        page.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "Private, local-first AI for your device"
            textSize = 15f
            setTextColor(0xFF53627A.toInt())
            setPadding(0, dp(8), 0, dp(28))
        }
        page.addView(subtitle, matchWrap())

        page.addView(sectionTitle("System status"), matchWrap())
        page.addView(statusCard(), matchWrap())

        val agentsTitle = sectionTitle("Six-agent team")
        agentsTitle.setPadding(0, dp(24), 0, dp(8))
        page.addView(agentsTitle, matchWrap())
        AgentCatalog.all.forEach { agent ->
            page.addView(infoText("• ${agent.displayName} — ${agent.responsibility}"))
        }

        val nextTitle = sectionTitle("What is being built")
        nextTitle.setPadding(0, dp(28), 0, dp(8))
        page.addView(nextTitle, matchWrap())
        page.addView(infoText("• Local inference runtime and model management"))
        page.addView(infoText("• Private document library with page citations"))
        page.addView(infoText("• On-demand specialist routing and single-model handoff"))
        page.addView(infoText("• Low-memory scheduling and device-aware controls"))

        val privacy = TextView(this).apply {
            text = "Privacy baseline: this app requests no network permission and does not upload your data."
            textSize = 13f
            setTextColor(0xFF53627A.toInt())
            setPadding(0, dp(28), 0, 0)
        }
        page.addView(privacy, matchWrap())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }
        setContentView(scroll)
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 18f
        setTextColor(0xFF17243A.toInt())
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun statusCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
        setPadding(dp(18), dp(18), dp(18), dp(18))
        setBackgroundColor(0xFFFFFFFF.toInt())

        addView(TextView(context).apply {
            text = "Foundation build"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF17243A.toInt())
        }, matchWrap())

        addView(TextView(context).apply {
            text = "Six-agent catalog and initial task router are present. Model inference and specialist engines are not connected yet."
            textSize = 14f
            setTextColor(0xFF53627A.toInt())
            setPadding(0, dp(8), 0, dp(14))
        }, matchWrap())

        addView(statusLine("App interface", "Available"))
        addView(statusLine("Local model", "Not connected"))
        addView(statusLine("Agent catalog", "Available"))
        addView(statusLine("Task router", "Bootstrap rules only"))
        addView(statusLine("Model inference", "Not connected"))
        addView(statusLine("OCR / documents / voice", "Not connected"))
    }

    private fun statusLine(label: String, value: String) = TextView(this).apply {
        text = "$label  ·  $value"
        textSize = 14f
        setTextColor(0xFF34445C.toInt())
        setPadding(0, dp(5), 0, dp(5))
    }

    private fun infoText(value: String) = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(0xFF34445C.toInt())
        setPadding(0, dp(5), 0, dp(5))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

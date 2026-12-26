package com.baro.ars2fa

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 발신 ARS 인증 화면 (Flutter `LoginARS` 위젯).
 *
 * [ARS 인증] 버튼 → 서버에서 인증 번호를 받아 **바로 발신**(번호는 화면에 표시하지 않음) →
 * 대기 화면(안내 문구, 남은 시간) → 결과를 [Listener]로 돌려줍니다.
 * 어느 레이아웃에나 넣을 수 있고 Java에서도 쓸 수 있습니다. [bind]로 컨트롤러를 연결하세요.
 */
class LoginArsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onAuthStart() {}
        fun onAuthComplete(result: ArsResult) {}
        fun onAuthFailure(result: ArsResult) {}

        /** 실패 화면의 [닫기]. [closeEnabled]가 true일 때만 보인다. */
        fun onClose(result: ArsResult?) {}
    }

    var listener: Listener? = null

    /** 실패 화면에 [닫기] 버튼을 보일지. */
    var closeEnabled: Boolean = false
        set(v) {
            field = v
            render()
        }

    var controller: ArsAuthController? = null
        private set
    private var viewScope: CoroutineScope? = null

    private val symbol = text(56f, bold = true).apply { gravity = Gravity.CENTER }
    private val title = text(22f, bold = true)
    private val body = text(16f).apply { setLineSpacing(0f, 1.4f) }
    private val notice = text(14f).apply { setTextColor(ERROR) }
    private val countdown = text(17f, bold = true).apply { gravity = Gravity.CENTER }
    private val progress = ProgressBar(context)
    private val primary = Button(context).apply { textSize = 18f; minHeight = dp(56) }
    private val secondary = Button(context, null, android.R.attr.borderlessButtonStyle)

    init {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        fun add(v: View, top: Int = 0, weight: Float = 0f) = column.addView(
            v,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, if (weight > 0) 0 else LayoutParams.WRAP_CONTENT, weight)
                .apply { topMargin = dp(top) },
        )
        add(symbol)
        add(title)
        add(body, top = 16)
        add(notice, top = 12)
        add(countdown, top = 24)
        add(progress, top = 12)
        add(View(context), weight = 1f) // Spacer
        add(primary)
        add(secondary, top = 8)
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        primary.setOnClickListener { start() }
        secondary.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.phase == ArsAuthPhase.WAITING_CALL || c.phase == ArsAuthPhase.STARTING) c.cancelAsync()
            else listener?.onClose(c.state.value.result)
        }
        render()
    }

    /** 컨트롤러를 연결한다. 화면이 붙어 있는 동안 상태를 따라 그린다. */
    fun bind(c: ArsAuthController) {
        controller = c
        if (isAttachedToWindow) observe()
        render()
    }

    /** [ARS 인증] 버튼과 같은 동작. */
    fun start() {
        val c = controller ?: return
        listener?.onAuthStart()
        c.start { r -> if (r.success) listener?.onAuthComplete(r) else listener?.onAuthFailure(r) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observe()
    }

    override fun onDetachedFromWindow() {
        viewScope?.cancel()
        viewScope = null
        super.onDetachedFromWindow()
    }

    private fun observe() {
        val c = controller ?: return
        viewScope?.cancel()
        viewScope = MainScope().also { s ->
            s.launch { c.state.collect { render() } }
            s.launch { // 남은 시간 표시
                while (isActive) {
                    delay(250)
                    if (c.phase == ArsAuthPhase.WAITING_CALL) render()
                }
            }
        }
    }

    private fun render() {
        val c = controller
        val screen = ArsScreen.of(c?.state?.value ?: ArsAuthState(), c?.remainingMillis(), closeEnabled)
        symbol.show(screen.success?.let { if (it) "✓" else "!" })
        symbol.setTextColor(if (screen.success == true) SUCCESS else ERROR)
        title.show(screen.title.takeIf { it.isNotEmpty() })
        title.gravity = if (screen.success != null) Gravity.CENTER else Gravity.START
        body.show(screen.lines.filter { it.isNotEmpty() }.joinToString("\n").takeIf { it.isNotEmpty() })
        body.gravity = title.gravity
        notice.show(screen.notice)
        countdown.show(screen.countdown)
        progress.visibility = if (screen.showProgress) View.VISIBLE else View.GONE
        primary.show(screen.primary)
        secondary.show(screen.secondary)
    }

    private fun TextView.show(v: String?) {
        text = v ?: ""
        visibility = if (v == null) View.GONE else View.VISIBLE
    }

    private fun text(sp: Float, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        val ERROR = Color.parseColor("#B3261E")
        val SUCCESS = Color.parseColor("#2E7D32")
    }
}
